package com.facetrack.enrollment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;

import com.facetrack.IntegrationTestBase;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.RecordedRequest;

class FaceEnrollmentIntegrationTest extends IntegrationTestBase {

    private ResultActions upload(long studentId, String token) throws Exception {
        return mvc.perform(multipart("/api/v1/admin/students/" + studentId + "/face-enrollment/samples")
                .file(new MockMultipartFile("image", "x.png", "image/png", PNG))
                .header("Authorization", "Bearer " + token));
    }

    private void python(int code, String body) {
        recognition.enqueue(new MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body));
    }

    private RecordedRequest lastPythonRequest() throws InterruptedException {
        RecordedRequest r, last = null;
        while ((r = recognition.takeRequest(50, TimeUnit.MILLISECONDS)) != null) last = r;
        return last;
    }

    @Test
    void consentSamplesTrainAndRecognise() throws Exception {
        Fixture f = fixture();
        lastPythonRequest(); // drain anything from other tests

        jdbc.update("DELETE FROM face_enrollments WHERE student_id = ?", f.aliceId());
        // no consent yet -> refused, Python not called
        upload(f.aliceId(), adminToken).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CONSENT_REQUIRED"));
        postJson("/api/v1/admin/students/" + f.aliceId() + "/face-enrollment/consent", adminToken, Map.of("consentConfirmed", false))
                .andExpect(status().isBadRequest());
        postJson("/api/v1/admin/students/" + f.aliceId() + "/face-enrollment/consent", adminToken, Map.of("consentConfirmed", true))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACTIVE"));

        python(200, "{\"contractVersion\":\"1\",\"studentCode\":\"1001\",\"status\":\"ACCEPTED\",\"reasonCode\":null,\"sampleCount\":1}");
        upload(f.aliceId(), adminToken).andExpect(status().isOk()).andExpect(jsonPath("$.accepted").value(true))
                .andExpect(jsonPath("$.sampleCount").value(1));
        RecordedRequest sent = lastPythonRequest();
        assertThat(sent.getPath()).isEqualTo("/internal/v1/enrollments/1001/samples");
        assertThat(sent.getHeader("X-Internal-Token")).isEqualTo("test-token");

        python(200, "{\"contractVersion\":\"1\",\"studentCode\":\"1001\",\"status\":\"MULTIPLE_FACES\",\"reasonCode\":null,\"sampleCount\":1}");
        upload(f.aliceId(), adminToken).andExpect(jsonPath("$.accepted").value(false)).andExpect(jsonPath("$.status").value("MULTIPLE_FACES"));
        getAs("/api/v1/admin/students/" + f.aliceId() + "/face-enrollment", adminToken).andExpect(jsonPath("$.sampleCount").value(1));

        // retrain -> new model registered and active, threshold carried over
        python(200, "{\"contractVersion\":\"1\",\"modelVersion\":\"lbph-20261221-190000\",\"identities\":1,\"samples\":5,\"skippedStudentCodes\":[\"1002\"]}");
        postJson("/api/v1/admin/recognition-models/train", adminToken, Map.of()).andExpect(status().isOk())
                .andExpect(jsonPath("$.modelVersion").value("lbph-20261221-190000"))
                .andExpect(jsonPath("$.skippedStudentCodes[0]").value("1002"));
        assertThat(jdbc.queryForObject("select model_version from recognition_models where active", String.class)).isEqualTo("lbph-20261221-190000");
        assertThat(jdbc.queryForObject("select distance_threshold from recognition_models where active", Double.class)).isEqualTo(60.0);
        // Python is told exactly who may be trained: active students with consent
        var asked = json.readTree(lastPythonRequest().getBody().readUtf8());
        assertThat(asked.get("studentCodes")).extracting(com.fasterxml.jackson.databind.JsonNode::asText).containsExactly("1001", "1002", "2001");
        assertThat(asked.get("unloadIfEmpty").asBoolean()).isFalse();

        // the new model's answer is accepted (no MODEL_VERSION_MISMATCH) and marks the student present
        long session = openSession(f);
        recognition.enqueue(new MockResponse().setHeader("Content-Type", "application/json").setBody("""
                {"contractVersion":"1","status":"MATCH_CANDIDATE","candidateStudentId":"1001","distance":30,
                 "modelVersion":"lbph-20261221-190000","quality":"ACCEPTABLE","faceCount":1}"""));
        recognitionCheck(session, f.aliceToken()).andExpect(jsonPath("$.decision").value("MARKED"));
        assertThat(count("select count(*) from audit_events where action in ('FACE_CONSENT_RECORDED','RECOGNITION_MODEL_RETRAINED')")).isEqualTo(2);
    }

    @Test
    void trainingWithoutEnoughDataIsAConflictAndModelUnchanged() throws Exception {
        python(409, "{\"contractVersion\":\"1\",\"error\":\"NOT_ENOUGH_DATA\",\"detail\":\"x\"}");
        postJson("/api/v1/admin/recognition-models/train", adminToken, Map.of())
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("NOT_ENOUGH_DATA"));
        assertThat(jdbc.queryForObject("select model_version from recognition_models where active", String.class)).isEqualTo("lbph-baseline");
        lastPythonRequest();
    }

    @Test
    void lateRetrainCanBeRepairedFromTheModelsPage() throws Exception {
        String inUse = "/api/v1/admin/recognition-models/in-use";
        python(200, health("lbph-baseline"));
        getAs(inUse, adminToken).andExpect(jsonPath("$.inSync").value(true));

        // Python finished a retrain that Java gave up on
        python(200, health("lbph-late"));
        getAs(inUse, adminToken).andExpect(jsonPath("$.inSync").value(false))
                .andExpect(jsonPath("$.expectedVersion").value("lbph-baseline")).andExpect(jsonPath("$.runningVersion").value("lbph-late"));
        python(200, health("lbph-late"));
        postJson(inUse + "/accept", adminToken, Map.of()).andExpect(status().isOk()).andExpect(jsonPath("$.inSync").value(true));
        assertThat(jdbc.queryForObject("select model_version from recognition_models where active", String.class)).isEqualTo("lbph-late");
        assertThat(jdbc.queryForObject("select distance_threshold from recognition_models where active", Double.class)).isEqualTo(60.0);
        assertThat(count("select count(*) from audit_events where action = 'RECOGNITION_MODEL_SYNCED'")).isEqualTo(1);

        python(503, "{}");
        postJson(inUse + "/accept", adminToken, Map.of()).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("NO_RUNNING_MODEL"));
        lastPythonRequest();
    }

    private static String health(String version) {
        return "{\"contractVersion\":\"1\",\"modelLoaded\":true,\"modelVersion\":\"" + version + "\"}";
    }

    @Test
    void deleteRemovesSamplesAndIsAudited() throws Exception {
        Fixture f = fixture();
        postJson("/api/v1/admin/students/" + f.bobId() + "/face-enrollment/consent", adminToken, Map.of("consentConfirmed", true));
        python(200, "{\"contractVersion\":\"1\",\"studentCode\":\"1002\",\"deletedSamples\":7}");
        mvc.perform(delete("/api/v1/admin/students/" + f.bobId() + "/face-enrollment").header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DELETED")).andExpect(jsonPath("$.sampleCount").value(0));
        assertThat(count("select count(*) from audit_events where action = 'FACE_SAMPLES_DELETED'")).isEqualTo(1);
        // consent withdrawn: further capture refused
        upload(f.bobId(), adminToken).andExpect(jsonPath("$.code").value("CONSENT_REQUIRED"));
        lastPythonRequest();
    }

    private ResultActions deleteFaceData(long studentId) throws Exception {
        return mvc.perform(delete("/api/v1/admin/students/" + studentId + "/face-enrollment").header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk());
    }

    private static final String STILL_IN_MODEL = "{\"contractVersion\":\"1\",\"studentCode\":\"1001\",\"deletedSamples\":7,\"stillInModel\":true}";

    @Test
    void deletedFaceIsNeverMarkedEvenIfTheModelStillKnowsIt() throws Exception {
        Fixture f = fixture();
        long session = openSession(f);
        python(200, STILL_IN_MODEL);
        python(500, "{}"); // the retrain fails, so the old model stays in use
        deleteFaceData(f.aliceId()).andExpect(jsonPath("$.modelUpdate").value("RETRAIN_NEEDED"));

        for (String token : new String[] {f.aliceToken(), f.facultyToken()}) { // own phone and class kiosk
            pythonReturns("MATCH_CANDIDATE", "1001", 10.0);
            recognitionCheck(session, token).andExpect(jsonPath("$.decision").value("MANUAL_REVIEW_REQUIRED"))
                    .andExpect(jsonPath("$.reasonCode").value("NO_CONSENT"));
        }
        assertThat(count("select count(*) from attendance_records")).isZero();
        lastPythonRequest();
    }

    @Test
    void deletingFaceDataRebuildsOrRemovesTheModel() throws Exception {
        Fixture f = fixture();
        lastPythonRequest();
        python(200, STILL_IN_MODEL);
        python(200, "{\"contractVersion\":\"1\",\"modelVersion\":\"lbph-without-alice\",\"identities\":1,\"samples\":5,\"skippedStudentCodes\":[]}");
        deleteFaceData(f.aliceId()).andExpect(jsonPath("$.modelUpdate").value("RETRAINED"));
        assertThat(jdbc.queryForObject("select model_version from recognition_models where active", String.class)).isEqualTo("lbph-without-alice");
        var asked = json.readTree(lastPythonRequest().getBody().readUtf8());
        assertThat(asked.get("studentCodes")).extracting(com.fasterxml.jackson.databind.JsonNode::asText).containsExactly("1002", "2001");
        assertThat(asked.get("unloadIfEmpty").asBoolean()).isTrue();

        python(200, STILL_IN_MODEL.replace("1001", "1002"));
        python(409, "{\"contractVersion\":\"1\",\"error\":\"NOT_ENOUGH_DATA\",\"detail\":\"x\"}");
        deleteFaceData(f.bobId()).andExpect(jsonPath("$.modelUpdate").value("MODEL_REMOVED"));
        lastPythonRequest();
    }

    @Test
    void capturingDuringTrainingIsAClearConflict() throws Exception {
        Fixture f = fixture();
        python(409, "{\"contractVersion\":\"1\",\"error\":\"TRAINING_IN_PROGRESS\",\"detail\":\"x\"}");
        upload(f.aliceId(), adminToken).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("TRAINING_IN_PROGRESS"));
        lastPythonRequest();
    }

    @Test
    void inactiveStudentWithFaceDataIsFlaggedForDeletion() throws Exception {
        Fixture f = fixture();
        postJson("/api/v1/admin/students/" + f.aliceId() + "/face-enrollment/consent", adminToken, Map.of("consentConfirmed", true));
        python(200, "{\"contractVersion\":\"1\",\"studentCode\":\"1001\",\"status\":\"ACCEPTED\",\"reasonCode\":null,\"sampleCount\":6}");
        upload(f.aliceId(), adminToken).andExpect(jsonPath("$.accepted").value(true));
        getAs("/api/v1/admin/students", adminToken)
                .andExpect(jsonPath("$[?(@.studentCode=='1001')].faceSamples").value(6))
                .andExpect(jsonPath("$[?(@.studentCode=='1001')].faceDataReviewNeeded").value(false));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .patch("/api/v1/admin/students/" + f.aliceId() + "/status")
                        .contentType("application/json").content("{\"status\":\"INACTIVE\"}")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.faceDataReviewNeeded").value(true));
        lastPythonRequest();
    }

    @Test
    void onlyAdminsCanEnroll() throws Exception {
        Fixture f = fixture();
        postJson("/api/v1/admin/students/" + f.aliceId() + "/face-enrollment/consent", f.aliceToken(), Map.of("consentConfirmed", true))
                .andExpect(status().isForbidden());
        upload(f.aliceId(), f.facultyToken()).andExpect(status().isForbidden());
        postJson("/api/v1/admin/recognition-models/train", f.facultyToken(), Map.of()).andExpect(status().isForbidden());
    }
}
