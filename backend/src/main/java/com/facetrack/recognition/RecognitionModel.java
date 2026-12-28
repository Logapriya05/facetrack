package com.facetrack.recognition;

import java.math.BigDecimal;
import java.time.Instant;

import jakarta.persistence.*;

/** A deployed model version and the distance threshold the policy applies to its output. */
@Entity
@Table(name = "recognition_models")
public class RecognitionModel {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "model_version", nullable = false, unique = true)
    private String modelVersion;

    @Column(name = "artifact_reference", nullable = false)
    private String artifactReference;

    @Column(name = "distance_threshold", nullable = false)
    private BigDecimal distanceThreshold;

    @Column(name = "threshold_version", nullable = false)
    private String thresholdVersion;

    @Column(name = "deployed_at", nullable = false)
    private Instant deployedAt;

    @Column(nullable = false)
    private boolean active;

    protected RecognitionModel() {}

    public RecognitionModel(String modelVersion, String artifactReference, BigDecimal distanceThreshold,
                            String thresholdVersion, Instant deployedAt) {
        this.modelVersion = modelVersion;
        this.artifactReference = artifactReference;
        this.distanceThreshold = distanceThreshold;
        this.thresholdVersion = thresholdVersion;
        this.deployedAt = deployedAt;
    }

    public Long getId() { return id; }
    public String getModelVersion() { return modelVersion; }
    public String getArtifactReference() { return artifactReference; }
    public BigDecimal getDistanceThreshold() { return distanceThreshold; }
    public String getThresholdVersion() { return thresholdVersion; }
    public Instant getDeployedAt() { return deployedAt; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
}
