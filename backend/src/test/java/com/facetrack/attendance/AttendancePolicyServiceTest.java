package com.facetrack.attendance;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.facetrack.common.RecordStatus;
import com.facetrack.people.Student;
import com.facetrack.recognition.RecognitionModel;
import com.facetrack.recognition.RecognitionResponse;
import com.facetrack.recognition.RecognitionResponse.Status;

class AttendancePolicyServiceTest {
    private final AttendancePolicyService policy = new AttendancePolicyService();
    private final RecognitionModel model = new RecognitionModel("lbph-v1", "ref", new BigDecimal("60"), "t1", Instant.EPOCH);
    private final Student alice = student(1L, "1001");

    private static Student student(long id, String code) {
        Student s = new Student(10L + id, code, "S" + code);
        ReflectionTestUtils.setField(s, "id", id);
        return s;
    }

    private static RecognitionResponse resp(Status status, String code, Double distance, String version, String reason) {
        return new RecognitionResponse("1", "r", status, code, distance, version, "ACCEPTABLE", reason, 1, 5);
    }

    private AttendancePolicyService.Verdict match(double distance, AttendancePolicyService.Context ctx) {
        return policy.evaluate(resp(Status.MATCH_CANDIDATE, "1001", distance, "lbph-v1", null), ctx);
    }

    @Test
    void marksWhenAllChecksPass() {
        var v = match(42.0, new AttendancePolicyService.Context(model, alice, true, true, null));
        assertThat(v.decision()).isEqualTo(Decision.MARKED);
        assertThat(v.candidateStudentId()).isEqualTo(1L);
    }

    @Test
    void thresholdIsInclusiveAndHigherDistanceNeedsReview() {
        var ctx = new AttendancePolicyService.Context(model, alice, true, true, null);
        assertThat(match(60.0, ctx).decision()).isEqualTo(Decision.MARKED);
        var v = match(60.01, ctx);
        assertThat(v.decision()).isEqualTo(Decision.MANUAL_REVIEW_REQUIRED);
        assertThat(v.reasonCode()).isEqualTo("LOW_CONFIDENCE");
    }

    @Test
    void unknownInactiveNotEnrolledAndMismatchNeedReview() {
        assertThat(match(10, new AttendancePolicyService.Context(model, null, false, false, null)).reasonCode()).isEqualTo("UNKNOWN_CANDIDATE");
        Student inactive = student(2L, "1002");
        inactive.setStatus(RecordStatus.INACTIVE);
        assertThat(match(10, new AttendancePolicyService.Context(model, inactive, true, true, null)).reasonCode()).isEqualTo("CANDIDATE_INACTIVE");
        assertThat(match(10, new AttendancePolicyService.Context(model, alice, true, false, null)).reasonCode()).isEqualTo("NOT_ENROLLED");
        var withdrawn = match(10, new AttendancePolicyService.Context(model, alice, false, true, null));
        assertThat(withdrawn.decision()).isEqualTo(Decision.MANUAL_REVIEW_REQUIRED);
        assertThat(withdrawn.reasonCode()).isEqualTo("NO_CONSENT");
        var mismatch = match(10, new AttendancePolicyService.Context(model, alice, true, true, 99L));
        assertThat(mismatch.decision()).isEqualTo(Decision.MANUAL_REVIEW_REQUIRED);
        assertThat(mismatch.reasonCode()).isEqualTo("IDENTITY_MISMATCH");
    }

    @Test
    void modelVersionMismatchAndMissingModelNeedReview() {
        var ctx = new AttendancePolicyService.Context(model, alice, true, true, null);
        assertThat(policy.evaluate(resp(Status.MATCH_CANDIDATE, "1001", 10.0, "lbph-OTHER", null), ctx).reasonCode())
                .isEqualTo("MODEL_VERSION_MISMATCH");
        assertThat(match(10, new AttendancePolicyService.Context(null, alice, true, true, null)).reasonCode()).isEqualTo("NO_ACTIVE_MODEL");
    }

    @Test
    void captureProblemsAskForRetryAndNeverMark() {
        var ctx = new AttendancePolicyService.Context(model, alice, true, true, null);
        assertThat(policy.evaluate(resp(Status.NO_FACE, null, null, "lbph-v1", null), ctx).decision()).isEqualTo(Decision.RETRY_CAPTURE);
        assertThat(policy.evaluate(resp(Status.MULTIPLE_FACES, null, null, "lbph-v1", null), ctx).reasonCode()).isEqualTo("MULTIPLE_FACES");
        assertThat(policy.evaluate(resp(Status.POOR_QUALITY, null, null, "lbph-v1", "TOO_BLURRY"), ctx).reasonCode()).isEqualTo("POOR_QUALITY:TOO_BLURRY");
        assertThat(policy.evaluate(resp(Status.NO_CANDIDATE, null, 30.0, "lbph-v1", "LABEL_NOT_MAPPED"), ctx).decision())
                .isEqualTo(Decision.MANUAL_REVIEW_REQUIRED);
    }
}
