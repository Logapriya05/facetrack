package com.facetrack.attendance;

import java.math.BigDecimal;
import java.time.Instant;

import jakarta.persistence.*;

/** One recognition attempt and the policy decision taken on it. No image data is stored. */
@Entity
@Table(name = "recognition_results")
public class RecognitionResult {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "session_id", nullable = false)
    private Long sessionId;

    @Column(name = "requested_by", nullable = false)
    private Long requestedBy;

    @Column(name = "candidate_student_id")
    private Long candidateStudentId;

    @Column(name = "result_status", nullable = false)
    private String resultStatus;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Decision decision;

    @Column(name = "reason_code")
    private String reasonCode;

    @Column(name = "distance_value")
    private BigDecimal distanceValue;

    @Column(name = "threshold_value")
    private BigDecimal thresholdValue;

    @Column(name = "threshold_version")
    private String thresholdVersion;

    @Column(name = "model_version")
    private String modelVersion;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "dismissed_at")
    private Instant dismissedAt;

    protected RecognitionResult() {}

    public RecognitionResult(Long sessionId, Long requestedBy, Long candidateStudentId, String resultStatus,
                             Decision decision, String reasonCode, BigDecimal distanceValue, BigDecimal thresholdValue,
                             String thresholdVersion, String modelVersion, Instant createdAt) {
        this.sessionId = sessionId;
        this.requestedBy = requestedBy;
        this.candidateStudentId = candidateStudentId;
        this.resultStatus = resultStatus;
        this.decision = decision;
        this.reasonCode = reasonCode;
        this.distanceValue = distanceValue;
        this.thresholdValue = thresholdValue;
        this.thresholdVersion = thresholdVersion;
        this.modelVersion = modelVersion;
        this.createdAt = createdAt;
    }

    public Long getId() { return id; }
    public Long getSessionId() { return sessionId; }
    public Long getRequestedBy() { return requestedBy; }
    public Long getCandidateStudentId() { return candidateStudentId; }
    public String getResultStatus() { return resultStatus; }
    public Decision getDecision() { return decision; }
    public void setDecision(Decision decision) { this.decision = decision; }
    public String getReasonCode() { return reasonCode; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getDismissedAt() { return dismissedAt; }
    public void dismiss(Instant now) { this.dismissedAt = now; }
}
