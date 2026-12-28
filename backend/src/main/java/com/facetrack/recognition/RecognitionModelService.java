package com.facetrack.recognition;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.facetrack.admin.AdminDtos.CreateModelRequest;
import com.facetrack.admin.AdminDtos.ModelResponse;
import com.facetrack.audit.AuditService;
import com.facetrack.auth.AuthUser;
import com.facetrack.common.ApiException;

@Service
public class RecognitionModelService {
    private final RecognitionModelRepository repo;
    private final AuditService audit;
    private final Clock clock;

    public RecognitionModelService(RecognitionModelRepository repo, AuditService audit, Clock clock) {
        this.repo = repo;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public Optional<RecognitionModel> active() {
        return repo.findByActiveTrue();
    }

    @Transactional(readOnly = true)
    public List<ModelResponse> list() {
        return repo.findAll(Sort.by(Sort.Direction.DESC, "deployedAt")).stream().map(RecognitionModelService::toResponse).toList();
    }

    @Transactional
    public ModelResponse create(CreateModelRequest req, AuthUser actor) {
        if (repo.existsByModelVersion(req.modelVersion()))
            throw ApiException.conflict("MODEL_VERSION_TAKEN", "Model version already registered");
        RecognitionModel m = repo.save(new RecognitionModel(req.modelVersion(), req.artifactReference(),
                req.distanceThreshold(), req.thresholdVersion(), clock.instant()));
        audit.record(actor.userId(), "RECOGNITION_MODEL_REGISTERED", "recognition_model", m.getId(),
                Map.of("modelVersion", m.getModelVersion(), "threshold", m.getDistanceThreshold()));
        return toResponse(m);
    }

    /** Deactivate-then-activate in one transaction; a partial unique index guarantees one active model. */
    @Transactional
    public ModelResponse activate(Long id, AuthUser actor) {
        RecognitionModel target = repo.findById(id).orElseThrow(() -> ApiException.notFound("Recognition model"));
        repo.deactivateAll();
        target = repo.findById(id).orElseThrow();
        target.setActive(true);
        repo.flush();
        audit.record(actor.userId(), "RECOGNITION_MODEL_ACTIVATED", "recognition_model", id,
                Map.of("modelVersion", target.getModelVersion()));
        return toResponse(target);
    }

    /**
     * Registers a freshly retrained model and makes it active. The distance threshold is carried over
     * from the previously active model (it still needs held-out calibration; see known-limitations).
     */
    @Transactional
    public ModelResponse registerRetrained(String modelVersion, int identities, int samples, AuthUser actor) {
        return switchTo(modelVersion, "dashboard retrain: " + identities + " students, " + samples + " samples", "RECOGNITION_MODEL_RETRAINED",
                Map.of("modelVersion", modelVersion, "identities", identities, "samples", samples), actor);
    }

    /** Repair after an interrupted retrain: expect the model that the recognition service is already using. */
    @Transactional
    public ModelResponse registerRunning(String modelVersion, AuthUser actor) {
        return switchTo(modelVersion, "in use by the recognition service", "RECOGNITION_MODEL_SYNCED", Map.of("modelVersion", modelVersion), actor);
    }

    private ModelResponse switchTo(String modelVersion, String artifact, String auditAction, Map<String, ?> auditDetails, AuthUser actor) {
        RecognitionModel previous = repo.findByActiveTrue().orElse(null);
        java.math.BigDecimal threshold = previous != null ? previous.getDistanceThreshold() : new java.math.BigDecimal("45.000"); // interim limit, docs/evaluation.md
        String thresholdVersion = previous != null ? previous.getThresholdVersion() : "interim-45-20261222";
        RecognitionModel m = repo.findByModelVersion(modelVersion).orElseGet(() -> repo.save(new RecognitionModel(modelVersion,
                artifact, threshold, thresholdVersion, clock.instant())));
        repo.deactivateAll();
        m = repo.findById(m.getId()).orElseThrow();
        m.setActive(true);
        repo.flush();
        audit.record(actor.userId(), auditAction, "recognition_model", m.getId(), auditDetails);
        return toResponse(m);
    }

    static ModelResponse toResponse(RecognitionModel m) {
        return new ModelResponse(m.getId(), m.getModelVersion(), m.getArtifactReference(), m.getDistanceThreshold(),
                m.getThresholdVersion(), m.getDeployedAt(), m.isActive());
    }
}
