package com.facetrack.attendance;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.facetrack.audit.AuditService;
import com.facetrack.common.ApiException;
import com.facetrack.recognition.RecognitionModel;

/**
 * Transactional write side of attendance. Kept separate from AttendanceService so the HTTP
 * call to Python happens OUTSIDE any database transaction, and so @Transactional is applied
 * through the Spring proxy (no self-invocation).
 */
@Component
public class AttendanceRecorder {
    // ON CONFLICT DO NOTHING + RETURNING: the unique constraint, not a prior SELECT, decides the winner,
    // so concurrent duplicate submissions produce exactly one row and no exception.
    private static final String INSERT_IF_ABSENT = """
            INSERT INTO attendance_records (session_id, student_id, status, method, recognition_result_id, marked_by, marked_at)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT ON CONSTRAINT ux_attendance_session_student DO NOTHING
            RETURNING id
            """;

    private final JdbcTemplate jdbc;
    private final RecognitionResultRepository results;
    private final AttendanceRecordRepository records;
    private final AttendanceCorrectionRepository corrections;
    private final AuditService audit;
    private final Clock clock;

    public AttendanceRecorder(JdbcTemplate jdbc, RecognitionResultRepository results, AttendanceRecordRepository records,
                              AttendanceCorrectionRepository corrections, AuditService audit, Clock clock) {
        this.jdbc = jdbc;
        this.results = results;
        this.records = records;
        this.corrections = corrections;
        this.audit = audit;
        this.clock = clock;
    }

    public record Outcome(Decision decision, Long recognitionResultId, Long attendanceRecordId) {}

    static ApiException tooManyAttempts() {
        return new ApiException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_CHECK_INS",
                "Too many check-in attempts for this session. Ask faculty to mark you manually");
    }

    /** Persist the attempt and, if the policy said MARKED, the attendance row. attemptLimit is null for the class kiosk. */
    @Transactional
    public Outcome recordRecognition(Long sessionId, Long requesterUserId, String resultStatus, AttendancePolicyService.Verdict verdict,
                                     Double distance, RecognitionModel model, String modelVersion, Integer attemptLimit) {
        if (attemptLimit != null) {
            // One attempt at a time per student and session, so parallel requests cannot pass the limit together
            jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> { }, "check-in:" + sessionId + ":" + requesterUserId);
            if (results.countBySessionIdAndRequestedBy(sessionId, requesterUserId) >= attemptLimit) throw tooManyAttempts();
        }
        Instant now = clock.instant();
        RecognitionResult result = results.save(new RecognitionResult(sessionId, requesterUserId, verdict.candidateStudentId(),
                resultStatus, verdict.decision(), verdict.reasonCode(),
                distance == null ? null : BigDecimal.valueOf(distance),
                model == null ? null : model.getDistanceThreshold(),
                model == null ? null : model.getThresholdVersion(), modelVersion, now));

        if (verdict.decision() != Decision.MARKED) {
            audit.record(requesterUserId, "RECOGNITION_NOT_ACCEPTED", "recognition_result", result.getId(),
                    Map.of("decision", verdict.decision().name(), "reason", String.valueOf(verdict.reasonCode())));
            return new Outcome(verdict.decision(), result.getId(), null);
        }

        Optional<Long> inserted = insertIfAbsent(sessionId, verdict.candidateStudentId(), AttendanceStatus.PRESENT,
                AttendanceMethod.RECOGNITION, result.getId(), requesterUserId, now);
        if (inserted.isEmpty()) {
            result.setDecision(Decision.ALREADY_RECORDED);
            return new Outcome(Decision.ALREADY_RECORDED, result.getId(), null);
        }
        audit.record(requesterUserId, "ATTENDANCE_MARKED", "attendance_record", inserted.get(),
                Map.of("method", "RECOGNITION", "sessionId", sessionId, "recognitionResultId", result.getId()));
        return new Outcome(Decision.MARKED, result.getId(), inserted.get());
    }

    /** Manual faculty fallback: create, no-op, or audited correction. */
    @Transactional
    public Outcome recordManual(Long sessionId, Long studentId, AttendanceStatus status, String reason,
                                Long recognitionResultId, Long actorUserId) {
        Instant now = clock.instant();
        Optional<Long> inserted = insertIfAbsent(sessionId, studentId, status, AttendanceMethod.MANUAL, recognitionResultId, actorUserId, now);
        if (inserted.isPresent()) {
            audit.record(actorUserId, "MANUAL_ATTENDANCE", "attendance_record", inserted.get(),
                    Map.of("sessionId", sessionId, "studentId", studentId, "status", status.name(), "reason", reason));
            return new Outcome(Decision.MARKED, recognitionResultId, inserted.get());
        }
        // Row exists: lock it so two concurrent corrections are serialized.
        AttendanceRecord existing = records.lockBySessionAndStudent(sessionId, studentId).orElseThrow();
        if (existing.getStatus() == status) return new Outcome(Decision.ALREADY_RECORDED, recognitionResultId, existing.getId());
        AttendanceStatus previous = existing.getStatus();
        existing.setStatus(status);
        corrections.save(new AttendanceCorrection(existing.getId(), actorUserId, previous, status, reason, now));
        audit.record(actorUserId, "ATTENDANCE_CORRECTED", "attendance_record", existing.getId(),
                Map.of("from", previous.name(), "to", status.name(), "reason", reason));
        return new Outcome(Decision.CORRECTED, recognitionResultId, existing.getId());
    }

    /** Clears a review entry without marking anyone. Doing it twice changes nothing. */
    @Transactional
    public void dismissReview(Long sessionId, Long recognitionResultId, Long actorUserId) {
        RecognitionResult result = results.findById(recognitionResultId)
                .filter(r -> r.getSessionId().equals(sessionId) && r.getDecision() == Decision.MANUAL_REVIEW_REQUIRED)
                .orElseThrow(() -> ApiException.notFound("Review entry"));
        if (result.getDismissedAt() != null) return;
        result.dismiss(clock.instant());
        audit.record(actorUserId, "REVIEW_DISMISSED", "recognition_result", result.getId(), Map.of("sessionId", sessionId));
    }

    private Optional<Long> insertIfAbsent(Long sessionId, Long studentId, AttendanceStatus status, AttendanceMethod method,
                                          Long recognitionResultId, Long markedBy, Instant now) {
        List<Long> ids = jdbc.queryForList(INSERT_IF_ABSENT, Long.class, sessionId, studentId, status.name(), method.name(),
                recognitionResultId, markedBy, Timestamp.from(now));
        return ids.stream().findFirst();
    }
}
