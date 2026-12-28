package com.facetrack.attendance;

import java.math.BigDecimal;

import org.springframework.stereotype.Service;

import com.facetrack.people.Student;
import com.facetrack.recognition.RecognitionModel;
import com.facetrack.recognition.RecognitionResponse;

/**
 * Pure decision logic: turns Python's candidate evidence into an attendance decision.
 * No I/O, so every rule is unit-testable. Only one path returns MARKED.
 */
@Service
public class AttendancePolicyService {

    /** Facts the service gathered about the candidate, so this class stays pure. */
    public record Context(RecognitionModel activeModel, Student candidate, boolean candidateConsented,
                          boolean candidateEnrolled, Long requesterStudentId) {}

    public record Verdict(Decision decision, String reasonCode, Long candidateStudentId) {
        static Verdict of(Decision d, String reason) { return new Verdict(d, reason, null); }
    }

    public Verdict evaluate(RecognitionResponse r, Context ctx) {
        switch (r.status()) {
            case NO_FACE, MULTIPLE_FACES -> { return Verdict.of(Decision.RETRY_CAPTURE, r.status().name()); }
            case POOR_QUALITY, INVALID_IMAGE -> {
                return Verdict.of(Decision.RETRY_CAPTURE, r.reasonCode() == null ? r.status().name() : r.status() + ":" + r.reasonCode());
            }
            case NO_CANDIDATE -> { return Verdict.of(Decision.MANUAL_REVIEW_REQUIRED, "NO_CANDIDATE"); }
            case MATCH_CANDIDATE -> { return evaluateMatch(r, ctx); }
            default -> { return Verdict.of(Decision.MANUAL_REVIEW_REQUIRED, "UNSUPPORTED_STATUS"); }
        }
    }

    private Verdict evaluateMatch(RecognitionResponse r, Context ctx) {
        RecognitionModel model = ctx.activeModel();
        if (model == null) return Verdict.of(Decision.MANUAL_REVIEW_REQUIRED, "NO_ACTIVE_MODEL");
        // A threshold only means something for the model it was calibrated on.
        if (!model.getModelVersion().equals(r.modelVersion())) return Verdict.of(Decision.MANUAL_REVIEW_REQUIRED, "MODEL_VERSION_MISMATCH");

        Student candidate = ctx.candidate();
        Long candidateId = candidate == null ? null : candidate.getId();
        // LBPH distance: lower is closer. Accept only distance <= threshold.
        if (BigDecimal.valueOf(r.distance()).compareTo(model.getDistanceThreshold()) > 0)
            return new Verdict(Decision.MANUAL_REVIEW_REQUIRED, "LOW_CONFIDENCE", candidateId);
        if (candidate == null) return Verdict.of(Decision.MANUAL_REVIEW_REQUIRED, "UNKNOWN_CANDIDATE");
        if (!candidate.isActive()) return new Verdict(Decision.MANUAL_REVIEW_REQUIRED, "CANDIDATE_INACTIVE", candidateId);
        // The model can still know a face whose consent was withdrawn, so consent is checked on every match.
        if (!ctx.candidateConsented()) return new Verdict(Decision.MANUAL_REVIEW_REQUIRED, "NO_CONSENT", candidateId);
        if (!ctx.candidateEnrolled()) return new Verdict(Decision.MANUAL_REVIEW_REQUIRED, "NOT_ENROLLED", candidateId);
        // Self check-in: the face must be the logged-in student's own.
        if (ctx.requesterStudentId() != null && !ctx.requesterStudentId().equals(candidateId))
            return new Verdict(Decision.MANUAL_REVIEW_REQUIRED, "IDENTITY_MISMATCH", candidateId);
        return new Verdict(Decision.MARKED, null, candidateId);
    }
}
