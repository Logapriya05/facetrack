package com.facetrack.admin;

import java.math.BigDecimal;
import java.time.Instant;

import com.facetrack.academics.EnrollmentStatus;
import com.facetrack.common.RecordStatus;

import jakarta.validation.constraints.*;

public final class AdminDtos {
    private AdminDtos() {}

    public record CreateStudentRequest(
            @NotBlank @Pattern(regexp = "[A-Za-z0-9-]{1,50}", message = "letters, digits or '-' only") String studentCode,
            @NotBlank @Size(max = 150) String displayName,
            @NotBlank @Email String email,
            @NotBlank @Size(min = 8, max = 72) String initialPassword) {}

    public record CreateFacultyRequest(
            @NotBlank @Size(max = 150) String displayName,
            @NotBlank @Email String email,
            @NotBlank @Size(min = 8, max = 72) String initialPassword) {}

    public record PasswordResetRequest(@NotBlank @Size(min = 8, max = 72) String newPassword) {}

    public record StatusChangeRequest(@NotNull RecordStatus status) {}

    /** faceSamples/faceDataStatus are bookkeeping only; no biometric data ever leaves the recognition service. */
    public record StudentResponse(Long id, String studentCode, String displayName, String email, RecordStatus status,
                                  int faceSamples, String faceDataStatus, boolean faceDataReviewNeeded) {}

    public record FacultyResponse(Long id, String displayName, String email, RecordStatus status) {}

    public record CreateCourseRequest(@NotBlank @Size(max = 30) String code, @NotBlank @Size(max = 200) String title) {}

    public record CourseResponse(Long id, String code, String title) {}

    public record CreateSectionRequest(@NotNull Long courseId, @NotBlank @Size(max = 30) String sectionName,
                                       @NotBlank @Size(max = 30) String academicTerm) {}

    public record SectionResponse(Long id, Long courseId, String courseCode, String courseTitle,
                                  String sectionName, String academicTerm, long activeEnrollments) {}

    public record CreateEnrollmentRequest(@NotNull Long studentId, @NotNull Long classSectionId) {}

    public record EnrollmentStatusRequest(@NotNull EnrollmentStatus status) {}

    public record EnrollmentResponse(Long id, Long studentId, String studentCode, String studentName,
                                     Long classSectionId, EnrollmentStatus status) {}

    public record CreateAssignmentRequest(@NotNull Long facultyId, @NotNull Long classSectionId) {}

    public record AssignmentResponse(Long id, Long facultyId, String facultyName, Long classSectionId) {}

    public record CreateModelRequest(
            @NotBlank @Size(max = 50) String modelVersion,
            @NotBlank @Size(max = 255) String artifactReference,
            @NotNull @DecimalMin(value = "0.001") @DecimalMax("1000") BigDecimal distanceThreshold,
            @NotBlank @Size(max = 50) String thresholdVersion) {}

    public record ModelResponse(Long id, String modelVersion, String artifactReference, BigDecimal distanceThreshold,
                                String thresholdVersion, Instant deployedAt, boolean active) {}

    public record AuditEventResponse(Long id, Long actorId, String action, String entityType, Long entityId,
                                     Instant createdAt, String metadata) {}
}
