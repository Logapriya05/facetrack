package com.facetrack.enrollment;

import java.time.Instant;

import jakarta.persistence.*;

/** Consent + bookkeeping for a student's face samples. The samples themselves are not stored here. */
@Entity
@Table(name = "face_enrollments")
public class FaceEnrollment {
    public enum Status { ACTIVE, DELETED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "student_id", nullable = false, unique = true)
    private Long studentId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.ACTIVE;

    @Column(name = "consent_recorded_at", nullable = false)
    private Instant consentRecordedAt;

    @Column(name = "consent_recorded_by", nullable = false)
    private Long consentRecordedBy;

    @Column(name = "sample_count", nullable = false)
    private int sampleCount;

    @Column(name = "last_sample_at")
    private Instant lastSampleAt;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    protected FaceEnrollment() {}

    public FaceEnrollment(Long studentId) {
        this.studentId = studentId;
    }

    public void recordConsent(Long actorUserId, Instant now) {
        this.status = Status.ACTIVE;
        this.consentRecordedBy = actorUserId;
        this.consentRecordedAt = now;
        this.deletedAt = null;
    }

    public void recordSample(int newCount, Instant now) {
        this.sampleCount = newCount;
        this.lastSampleAt = now;
    }

    public void markDeleted(Instant now) {
        this.status = Status.DELETED;
        this.sampleCount = 0;
        this.deletedAt = now;
    }

    public boolean hasConsent() { return status == Status.ACTIVE; }
    public Long getId() { return id; }
    public Long getStudentId() { return studentId; }
    public Status getStatus() { return status; }
    public Instant getConsentRecordedAt() { return consentRecordedAt; }
    public int getSampleCount() { return sampleCount; }
    public Instant getLastSampleAt() { return lastSampleAt; }
    public Instant getDeletedAt() { return deletedAt; }
}
