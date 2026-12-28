package com.facetrack.enrollment;

import java.time.Instant;
import java.util.List;

import jakarta.validation.constraints.AssertTrue;

public final class EnrollmentDtos {
    private EnrollmentDtos() {}

    /** The admin confirms the student gave informed consent to face capture. */
    public record ConsentRequest(@AssertTrue(message = "consent must be confirmed") boolean consentConfirmed) {}

    public record EnrollmentStatusResponse(Long studentId, String studentCode, String studentName, String status,
                                           Instant consentRecordedAt, int sampleCount, int minimumSamples,
                                           Instant lastSampleAt) {}

    /** What deleting face data did to the model. RETRAIN_NEEDED: the model still holds this face, though check-ins refuse it. */
    public enum ModelUpdate { NOT_IN_MODEL, RETRAINED, MODEL_REMOVED, RETRAIN_NEEDED }

    public record DeletionResult(String status, int sampleCount, ModelUpdate modelUpdate) {}

    public record SampleResult(boolean accepted, String status, String reasonCode, int sampleCount, String message) {}

    /** Check-ins go to manual review while expectedVersion and runningVersion differ. runningVersion is null if unknown. */
    public record ModelInUse(String expectedVersion, String runningVersion, boolean inSync) {}

    public record TrainingResult(String modelVersion, int identities, int samples, List<String> skippedStudentCodes,
                                 boolean activated) {}
}
