package com.facetrack.enrollment;

import java.time.Clock;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.facetrack.audit.AuditService;
import com.facetrack.auth.AuthUser;
import com.facetrack.common.ApiException;
import com.facetrack.enrollment.EnrollmentDtos.*;
import com.facetrack.people.Student;
import com.facetrack.people.StudentRepository;
import com.facetrack.recognition.RecognitionClient;
import com.facetrack.recognition.RecognitionModel;
import com.facetrack.recognition.RecognitionModelService;
import com.facetrack.recognition.RecognitionProperties;
import com.facetrack.recognition.RecognitionUnavailableException;

/**
 * Admin-run face enrollment: record consent, capture samples, delete samples, retrain the model.
 * Calls to the recognition service run outside database transactions (same rule as recognition checks).
 */
@Service
public class FaceEnrollmentService {
    public static final int MIN_SAMPLES = 5; // must match MIN_SAMPLES_PER_STUDENT in the recognition service
    private static final Set<String> ALLOWED_TYPES = Set.of(MediaType.IMAGE_JPEG_VALUE, MediaType.IMAGE_PNG_VALUE);

    private final FaceEnrollmentRepository enrollments;
    private final StudentRepository students;
    private final RecognitionClient client;
    private final RecognitionProperties props;
    private final RecognitionModelService models;
    private final AuditService audit;
    private final TransactionTemplate tx;
    private final Clock clock;

    public FaceEnrollmentService(FaceEnrollmentRepository enrollments, StudentRepository students, RecognitionClient client,
                                 RecognitionProperties props, RecognitionModelService models, AuditService audit,
                                 TransactionTemplate tx, Clock clock) {
        this.enrollments = enrollments;
        this.students = students;
        this.client = client;
        this.props = props;
        this.models = models;
        this.audit = audit;
        this.tx = tx;
        this.clock = clock;
    }

    public EnrollmentStatusResponse status(Long studentId) {
        Student s = student(studentId);
        return toResponse(s, enrollments.findByStudentId(studentId).orElse(null));
    }

    public EnrollmentStatusResponse recordConsent(Long studentId, AuthUser actor) {
        Student s = student(studentId);
        if (!s.isActive()) throw ApiException.conflict("STUDENT_INACTIVE", "Inactive students cannot be enrolled");
        return tx.execute(st -> {
            FaceEnrollment e = enrollments.findByStudentId(studentId).orElseGet(() -> new FaceEnrollment(studentId));
            e.recordConsent(actor.userId(), clock.instant());
            enrollments.save(e);
            audit.record(actor.userId(), "FACE_CONSENT_RECORDED", "student", studentId, Map.of("studentCode", s.getStudentCode()));
            return toResponse(s, e);
        });
    }

    public SampleResult addSample(Long studentId, byte[] image, String contentType, AuthUser actor) {
        Student s = student(studentId);
        if (!s.isActive()) throw ApiException.conflict("STUDENT_INACTIVE", "Inactive students cannot be enrolled");
        FaceEnrollment e = enrollments.findByStudentId(studentId).filter(FaceEnrollment::hasConsent)
                .orElseThrow(() -> ApiException.conflict("CONSENT_REQUIRED", "Record the student's consent before capturing face samples"));
        if (image == null || image.length == 0 || image.length > props.maxImageBytes())
            throw ApiException.badRequest("INVALID_IMAGE", "Image is empty or too large");
        if (contentType == null || !ALLOWED_TYPES.contains(contentType.toLowerCase(Locale.ROOT)))
            throw ApiException.badRequest("INVALID_IMAGE", "Only JPEG or PNG images are accepted");

        RecognitionClient.SampleResponse r;
        try {
            r = client.addSample(s.getStudentCode(), s.getDisplayName(), image, MediaType.parseMediaType(contentType));
        } catch (RecognitionUnavailableException ex) {
            throw new ApiException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE, "RECOGNITION_UNAVAILABLE",
                    "The recognition service is not reachable; try again later");
        }
        boolean accepted = "ACCEPTED".equals(r.status());
        tx.executeWithoutResult(st -> {
            FaceEnrollment fresh = enrollments.findById(e.getId()).orElseThrow();
            fresh.recordSample(r.sampleCount(), accepted ? clock.instant() : fresh.getLastSampleAt());
        });
        String message = accepted ? "Sample saved (" + r.sampleCount() + " stored)"
                : "Sample not saved: " + r.status() + (r.reasonCode() == null ? "" : " (" + r.reasonCode() + ")")
                  + ". Make sure exactly one face is clearly visible";
        return new SampleResult(accepted, r.status(), r.reasonCode(), r.sampleCount(), message);
    }

    /**
     * Deletes stored samples and withdraws consent. Check-ins refuse this face from that moment on. If the model was
     * trained on it, the model is rebuilt without it, or removed when nobody else can be trained.
     */
    public DeletionResult delete(Long studentId, AuthUser actor) {
        Student s = student(studentId);
        RecognitionClient.DeleteResponse deleted;
        try {
            deleted = client.deleteSamples(s.getStudentCode());
        } catch (RecognitionUnavailableException ex) {
            throw new ApiException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE, "RECOGNITION_UNAVAILABLE",
                    "The recognition service is not reachable; nothing was deleted");
        }
        tx.executeWithoutResult(st -> {
            FaceEnrollment e = enrollments.findByStudentId(studentId).orElse(null);
            if (e != null) e.markDeleted(clock.instant());
            audit.record(actor.userId(), "FACE_SAMPLES_DELETED", "student", studentId,
                    Map.of("studentCode", s.getStudentCode(), "deletedSamples", deleted.deletedSamples()));
        });
        return new DeletionResult(FaceEnrollment.Status.DELETED.name(), 0,
                Boolean.TRUE.equals(deleted.stillInModel()) ? forget(actor) : ModelUpdate.NOT_IN_MODEL);
    }

    /** The samples are already gone, so a failure here is reported, not thrown. */
    private ModelUpdate forget(AuthUser actor) {
        try {
            train(actor, true);
            return ModelUpdate.RETRAINED;
        } catch (ApiException e) {
            return "NOT_ENOUGH_DATA".equals(e.getCode()) ? ModelUpdate.MODEL_REMOVED : ModelUpdate.RETRAIN_NEEDED;
        }
    }

    public TrainingResult train(AuthUser actor) {
        return train(actor, false);
    }

    private TrainingResult train(AuthUser actor, boolean unloadIfEmpty) {
        RecognitionClient.TrainingResponse r;
        try {
            r = client.train(enrollments.findTrainableStudentCodes(), unloadIfEmpty);
        } catch (RecognitionUnavailableException ex) {
            throw new ApiException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE, "RECOGNITION_UNAVAILABLE",
                    "Training did not finish in time or the recognition service failed. Reload this page to see which model is in use");
        }
        models.registerRetrained(r.modelVersion(), r.identities(), r.samples(), actor);
        return new TrainingResult(r.modelVersion(), r.identities(), r.samples(),
                r.skippedStudentCodes() == null ? java.util.List.of() : r.skippedStudentCodes(), true);
    }

    public ModelInUse modelInUse() {
        String expected = models.active().map(RecognitionModel::getModelVersion).orElse(null);
        String running;
        try {
            RecognitionClient.HealthResponse h = client.health();
            running = h.modelLoaded() ? h.modelVersion() : null;
        } catch (RecognitionUnavailableException ex) {
            running = null;
        }
        return new ModelInUse(expected, running, running != null && running.equals(expected));
    }

    /** Python may finish a retrain after Java stopped waiting. This makes Java expect the model that is really in use. */
    public ModelInUse useRunningModel(AuthUser actor) {
        ModelInUse now = modelInUse();
        if (now.runningVersion() == null)
            throw ApiException.conflict("NO_RUNNING_MODEL", "The recognition service is not reachable or has no model");
        if (!now.inSync()) models.registerRunning(now.runningVersion(), actor);
        return new ModelInUse(now.runningVersion(), now.runningVersion(), true);
    }

    private Student student(Long id) {
        return students.findById(id).orElseThrow(() -> ApiException.notFound("Student"));
    }

    private static EnrollmentStatusResponse toResponse(Student s, FaceEnrollment e) {
        return new EnrollmentStatusResponse(s.getId(), s.getStudentCode(), s.getDisplayName(),
                e == null ? "NOT_STARTED" : e.getStatus().name(), e == null ? null : e.getConsentRecordedAt(),
                e == null ? 0 : e.getSampleCount(), MIN_SAMPLES, e == null ? null : e.getLastSampleAt());
    }
}
