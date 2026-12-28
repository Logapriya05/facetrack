package com.facetrack.attendance;

import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.facetrack.academics.ClassSectionRepository;
import com.facetrack.academics.Enrollment;
import com.facetrack.academics.EnrollmentRepository;
import com.facetrack.attendance.AttendanceDtos.*;
import com.facetrack.attendance.AttendancePolicyService.Verdict;
import com.facetrack.auth.AuthUser;
import com.facetrack.auth.Role;
import com.facetrack.common.ApiException;
import com.facetrack.enrollment.FaceEnrollment;
import com.facetrack.enrollment.FaceEnrollmentRepository;
import com.facetrack.people.Student;
import com.facetrack.people.StudentRepository;
import com.facetrack.recognition.*;
import com.facetrack.session.AccessGuard;
import com.facetrack.session.AttendanceSession;
import com.facetrack.session.SessionService;

/**
 * Orchestrates the recognition-check and manual-attendance workflows.
 * Order matters: authorize -> session window -> (call Python, no DB transaction open) -> policy -> transactional write.
 */
@Service
public class AttendanceService {
    private static final Set<String> ALLOWED_TYPES = Set.of(MediaType.IMAGE_JPEG_VALUE, MediaType.IMAGE_PNG_VALUE);

    private final SessionService sessions;
    private final AccessGuard guard;
    private final StudentRepository students;
    private final EnrollmentRepository enrollments;
    private final FaceEnrollmentRepository faceEnrollments;
    private final ClassSectionRepository sections;
    private final AttendanceRecordRepository records;
    private final RecognitionResultRepository results;
    private final RecognitionModelService models;
    private final RecognitionClient recognitionClient;
    private final RecognitionProperties recognitionProps;
    private final AttendancePolicyService policy;
    private final AttendanceRecorder recorder;
    private final AttendanceMetrics metrics;
    private final Clock clock;

    public AttendanceService(SessionService sessions, AccessGuard guard, StudentRepository students,
                             EnrollmentRepository enrollments, FaceEnrollmentRepository faceEnrollments, ClassSectionRepository sections,
                             AttendanceRecordRepository records, RecognitionResultRepository results,
                             RecognitionModelService models, RecognitionClient recognitionClient,
                             RecognitionProperties recognitionProps, AttendancePolicyService policy,
                             AttendanceRecorder recorder, AttendanceMetrics metrics, Clock clock) {
        this.sessions = sessions;
        this.guard = guard;
        this.students = students;
        this.enrollments = enrollments;
        this.faceEnrollments = faceEnrollments;
        this.sections = sections;
        this.records = records;
        this.results = results;
        this.models = models;
        this.recognitionClient = recognitionClient;
        this.recognitionProps = recognitionProps;
        this.policy = policy;
        this.recorder = recorder;
        this.metrics = metrics;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ recognition check

    public AttendanceDecisionResponse recognitionCheck(Long sessionId, byte[] image, String contentType, boolean fromCamera, AuthUser user) {
        AttendanceSession session = sessions.load(sessionId);

        // 1. Who may submit: the enrolled student themself (self check-in) or assigned faculty (class kiosk).
        Long requesterStudentId = null;
        if (user.is(Role.STUDENT)) {
            Student self = guard.activeStudent(user);
            if (!guard.isActivelyEnrolled(self.getId(), session.getClassSectionId()))
                throw ApiException.forbidden("You are not enrolled in this class");
            requesterStudentId = self.getId();
            // The website reports where the photo came from, so this stops casual cheating, not someone who forges requests
            if (!fromCamera && !recognitionProps.studentPhotoUpload())
                throw new ApiException(HttpStatus.FORBIDDEN, "PHOTO_UPLOAD_DISABLED", "Use the camera to check in, or ask faculty to mark you manually");
        } else if (user.is(Role.FACULTY)) {
            guard.requireAssignedFaculty(user, session.getClassSectionId());
        } else {
            throw ApiException.forbidden("Only students or assigned faculty can submit recognition checks");
        }

        // 2. Session must be open and inside its window. Closed sessions are rejected before any biometric work.
        if (!session.acceptsAttendanceAt(clock.instant()))
            throw ApiException.conflict("SESSION_NOT_ACCEPTING", "This session is closed or outside its attendance window");

        // 3. Self check-in that is already recorded: idempotent answer, no need to process a face.
        if (requesterStudentId != null && records.existsBySessionIdAndStudentId(sessionId, requesterStudentId)) {
            Student self = students.findById(requesterStudentId).orElseThrow();
            metrics.duplicate(AttendanceMethod.RECOGNITION);
            return new AttendanceDecisionResponse(Decision.ALREADY_RECORDED, null, "Your attendance is already recorded",
                    null, null, self.getStudentCode(), self.getDisplayName());
        }

        // Checked again when the attempt is stored; here it saves the recognition work
        Integer attemptLimit = requesterStudentId == null ? null : recognitionProps.maxAttemptsPerSession();
        if (attemptLimit != null && results.countBySessionIdAndRequestedBy(sessionId, user.userId()) >= attemptLimit)
            throw AttendanceRecorder.tooManyAttempts();

        // 4. Cheap input checks before forwarding (Python re-validates).
        validateImage(image, contentType);

        RecognitionModel activeModel = models.active().orElse(null);
        Verdict verdict;
        RecognitionResponse response = null;
        String resultStatus;
        try {
            response = metrics.timeRecognition(() -> recognitionClient.recognize(image, MediaType.parseMediaType(contentType)));
            resultStatus = response.status().name();
            verdict = policy.evaluate(response, buildContext(response, activeModel, session, requesterStudentId));
        } catch (RecognitionUnavailableException e) {
            // Safe fallback: never mark; tell the caller to use manual attendance.
            resultStatus = "SERVICE_" + e.getKind().name();
            verdict = new Verdict(Decision.MANUAL_REVIEW_REQUIRED, "RECOGNITION_" + e.getKind().name(), null);
        }

        AttendanceRecorder.Outcome outcome = recorder.recordRecognition(sessionId, user.userId(), resultStatus, verdict,
                response == null ? null : response.distance(), activeModel, response == null ? null : response.modelVersion(), attemptLimit);
        metrics.decision(outcome.decision(), verdict.reasonCode());
        if (outcome.decision() == Decision.ALREADY_RECORDED) metrics.duplicate(AttendanceMethod.RECOGNITION);
        return toResponse(outcome, verdict, requesterStudentId);
    }

    private AttendancePolicyService.Context buildContext(RecognitionResponse r, RecognitionModel model,
                                                         AttendanceSession session, Long requesterStudentId) {
        Student candidate = null;
        boolean consented = false;
        boolean enrolled = false;
        if (r.status() == RecognitionResponse.Status.MATCH_CANDIDATE) {
            candidate = students.findByStudentCode(r.candidateStudentId()).orElse(null);
            consented = candidate != null && faceEnrollments.findByStudentId(candidate.getId()).filter(FaceEnrollment::hasConsent).isPresent();
            enrolled = candidate != null && guard.isActivelyEnrolled(candidate.getId(), session.getClassSectionId());
        }
        return new AttendancePolicyService.Context(model, candidate, consented, enrolled, requesterStudentId);
    }

    private void validateImage(byte[] image, String contentType) {
        if (image == null || image.length == 0) throw ApiException.badRequest("INVALID_IMAGE", "Image is empty");
        if (image.length > recognitionProps.maxImageBytes()) throw ApiException.badRequest("INVALID_IMAGE", "Image is too large");
        if (contentType == null || !ALLOWED_TYPES.contains(contentType.toLowerCase(Locale.ROOT)))
            throw ApiException.badRequest("INVALID_IMAGE", "Only JPEG or PNG images are accepted");
    }

    private AttendanceDecisionResponse toResponse(AttendanceRecorder.Outcome outcome, Verdict verdict, Long requesterStudentId) {
        // Reveal the matched identity only when attendance was recorded for it, or to faculty.
        // A student never learns whose face the model thought it saw.
        String code = null, name = null;
        boolean reveal = verdict.candidateStudentId() != null
                && (requesterStudentId == null || outcome.decision() == Decision.MARKED || outcome.decision() == Decision.ALREADY_RECORDED);
        if (reveal) {
            Student s = students.findById(verdict.candidateStudentId()).orElseThrow();
            code = s.getStudentCode();
            name = s.getDisplayName();
        }
        return new AttendanceDecisionResponse(outcome.decision(), verdict.reasonCode(), message(outcome.decision(), verdict.reasonCode()),
                outcome.recognitionResultId(), outcome.attendanceRecordId(), code, name);
    }

    static String message(Decision d, String reason) {
        return switch (d) {
            case MARKED -> "Attendance recorded";
            case ALREADY_RECORDED -> "Attendance was already recorded for this student";
            case CORRECTED -> "Attendance corrected";
            case RETRY_CAPTURE -> "Image could not be used (" + reason + "). Try again, or ask faculty to mark you manually";
            case MANUAL_REVIEW_REQUIRED -> "Identity could not be confirmed (" + reason + "). Faculty must verify manually";
        };
    }

    // ------------------------------------------------------------------ manual fallback

    public AttendanceDecisionResponse manual(Long sessionId, ManualAttendanceRequest req, AuthUser user) {
        AttendanceSession session = sessions.load(sessionId);
        guard.requireAssignedFaculty(user, session.getClassSectionId());
        Student student = students.findById(req.studentId()).orElseThrow(() -> ApiException.notFound("Student"));
        if (!guard.isActivelyEnrolled(student.getId(), session.getClassSectionId()) && !guard.wasEnrolledAt(student.getId(), session.getClassSectionId(), session.finishedAt()))
            throw ApiException.conflict("NOT_ENROLLED", "Student is not enrolled in this class");
        if (session.getStartsAt().isAfter(clock.instant()))
            throw ApiException.conflict("SESSION_NOT_STARTED", "Attendance cannot be recorded before the session starts");
        if (req.recognitionResultId() != null) {
            RecognitionResult rr = results.findById(req.recognitionResultId()).orElseThrow(() -> ApiException.notFound("Recognition result"));
            if (!rr.getSessionId().equals(sessionId))
                throw ApiException.badRequest("RESULT_SESSION_MISMATCH", "Recognition result belongs to another session");
        }
        AttendanceRecorder.Outcome o = recorder.recordManual(sessionId, student.getId(), req.status(), req.reason().trim(),
                req.recognitionResultId(), user.userId());
        if (o.decision() == Decision.ALREADY_RECORDED) metrics.duplicate(AttendanceMethod.MANUAL);
        return new AttendanceDecisionResponse(o.decision(), null, message(o.decision(), null), o.recognitionResultId(),
                o.attendanceRecordId(), student.getStudentCode(), student.getDisplayName());
    }

    public void dismissReview(Long sessionId, Long recognitionResultId, AuthUser user) {
        guard.requireAssignedFaculty(user, sessions.load(sessionId).getClassSectionId());
        recorder.dismissReview(sessionId, recognitionResultId, user.userId());
    }

    // ------------------------------------------------------------------ session roster

    @Transactional(readOnly = true)
    public SessionRecordsResponse sessionRecords(Long sessionId, AuthUser user) {
        AttendanceSession session = sessions.load(sessionId);
        guard.requireClassReader(user, session.getClassSectionId());
        Instant now = clock.instant();

        List<Enrollment> enrolled = enrollments.findByClassSectionIdOrderById(session.getClassSectionId());
        Map<Long, AttendanceRecord> recordByStudent = records.findBySessionId(sessionId).stream()
                .collect(Collectors.toMap(AttendanceRecord::getStudentId, Function.identity()));
        Set<Long> rosterIds = new HashSet<>(recordByStudent.keySet());
        // Everyone who was in the class when this session ended, also if they left the class later
        enrolled.stream().filter(e -> e.memberAt(session.finishedAt())).forEach(e -> rosterIds.add(e.getStudentId()));
        Set<Long> studentIds = new HashSet<>(rosterIds);
        List<RecognitionResult> pending = results.findBySessionIdAndDecisionAndDismissedAtIsNullOrderByCreatedAtDesc(sessionId, Decision.MANUAL_REVIEW_REQUIRED);
        pending.stream().map(RecognitionResult::getCandidateStudentId).filter(Objects::nonNull).forEach(studentIds::add);
        Map<Long, Student> byId = students.findAllById(studentIds).stream().collect(Collectors.toMap(Student::getId, Function.identity()));

        List<RosterRow> roster = rosterIds.stream()
                .map(byId::get)
                .sorted(Comparator.comparing(Student::getStudentCode))
                .map(s -> {
                    AttendanceRecord r = recordByStudent.get(s.getId());
                    String status = r != null ? r.getStatus().name()
                            : session.acceptsAttendanceAt(now) || session.getStartsAt().isAfter(now) ? "NOT_MARKED" : "ABSENT";
                    return new RosterRow(s.getId(), s.getStudentCode(), s.getDisplayName(), status,
                            r == null ? null : r.getMethod(), r == null ? null : r.getMarkedAt());
                }).toList();

        // Who submitted each attempt. Faculty using the class kiosk are not in this map.
        Map<Long, Student> signedIn = students.findByUserIdIn(pending.stream().map(RecognitionResult::getRequestedBy).collect(Collectors.toSet()))
                .stream().collect(Collectors.toMap(Student::getUserId, Function.identity()));

        // Review queue: an attempt is about the signed-in student, or for the kiosk about the suggested one. It leaves the
        // queue once that student is marked. The model's suggestion alone must not settle someone else's failed check-in.
        List<ReviewItem> queue = pending.stream()
                .filter(rr -> {
                    Student self = signedIn.get(rr.getRequestedBy());
                    return !recordByStudent.containsKey(self != null ? self.getId() : rr.getCandidateStudentId());
                })
                .map(rr -> {
                    Student self = signedIn.get(rr.getRequestedBy());
                    Student c = rr.getCandidateStudentId() == null ? null : byId.get(rr.getCandidateStudentId());
                    return new ReviewItem(rr.getId(), rr.getCreatedAt(), rr.getResultStatus(), rr.getReasonCode(),
                            self == null ? null : self.getId(), self == null ? null : self.getStudentCode(), self == null ? null : self.getDisplayName(),
                            c == null ? null : c.getId(), c == null ? null : c.getStudentCode(), c == null ? null : c.getDisplayName());
                }).toList();

        long present = roster.stream().filter(r -> r.status().equals("PRESENT")).count();
        long absent = roster.stream().filter(r -> r.status().equals("ABSENT")).count();
        return new SessionRecordsResponse(sessions.get(sessionId, user), roster, queue, present, absent, roster.size() - present - absent);
    }
}
