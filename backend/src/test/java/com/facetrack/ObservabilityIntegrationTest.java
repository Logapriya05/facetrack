package com.facetrack;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockMultipartFile;

import com.fasterxml.jackson.databind.JsonNode;

import io.micrometer.core.instrument.MeterRegistry;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.RecordedRequest;

/** Request ids, metrics and the API description. */
@ExtendWith(OutputCaptureExtension.class)
class ObservabilityIntegrationTest extends IntegrationTestBase {

    @Autowired MeterRegistry registry;

    @Test
    void requestIdReachesTheResponseTheLogsAndTheRecognitionService(CapturedOutput output) throws Exception {
        Fixture f = fixture();
        long session = openSession(f);
        while (recognition.takeRequest(10, TimeUnit.MILLISECONDS) != null) { /* drop requests of other tests */ }

        recognition.enqueue(new MockResponse().setResponseCode(503));
        mvc.perform(multipart("/api/v1/attendance-sessions/" + session + "/recognition-check")
                        .file(new MockMultipartFile("image", "x.png", "image/png", PNG)).param("source", "camera")
                        .header("Authorization", "Bearer " + f.aliceToken()).header("X-Request-Id", "trace-42"))
                .andExpect(status().isOk()).andExpect(header().string("X-Request-Id", "trace-42"));

        RecordedRequest sent = recognition.takeRequest(1, TimeUnit.SECONDS);
        assertThat(sent.getHeaders().values("X-Request-Id")).containsExactly("trace-42");
        assertThat(output.getOut().lines().filter(l -> l.contains("trace-42")))
                .anyMatch(l -> l.contains("Recognition service returned HTTP 503"))
                .anyMatch(l -> l.contains("/api/v1/attendance-sessions/{sessionId}/recognition-check"));
    }

    @Test
    void requestIdIsCreatedWhenMissingOrUnsafe() throws Exception {
        mvc.perform(get("/api/v1/attendance-sessions")).andExpect(status().isUnauthorized())
                .andExpect(header().string("X-Request-Id", org.hamcrest.Matchers.matchesPattern("[0-9a-f-]{36}")));
        mvc.perform(get("/api/v1/attendance-sessions").header("X-Request-Id", "x\nfake log line"))
                .andExpect(header().string("X-Request-Id", org.hamcrest.Matchers.matchesPattern("[0-9a-f-]{36}")));
    }

    @Test
    void metricsCountOutcomesAndOnlyAdminsCanReadThem() throws Exception {
        Fixture f = fixture();
        long session = openSession(f);
        double lowBefore = total("facetrack.recognition.decisions", "reason", "LOW_CONFIDENCE");
        double failBefore = registry.timer("facetrack.recognition.latency", "outcome", "MODEL_UNAVAILABLE").count();
        double manualDupBefore = total("facetrack.attendance.duplicates", "method", "MANUAL");
        double selfDupBefore = total("facetrack.attendance.duplicates", "method", "RECOGNITION");

        pythonReturns("MATCH_CANDIDATE", "1001", 75.0);
        recognitionCheck(session, f.aliceToken()).andExpect(jsonPath("$.reasonCode").value("LOW_CONFIDENCE"));
        recognition.enqueue(new MockResponse().setResponseCode(503));
        recognitionCheck(session, f.aliceToken());
        Map<String, Object> mark = Map.of("studentId", f.aliceId(), "status", "PRESENT", "reason", "Seen in class");
        postJson("/api/v1/attendance-sessions/" + session + "/manual-attendance", f.facultyToken(), mark);
        postJson("/api/v1/attendance-sessions/" + session + "/manual-attendance", f.facultyToken(), mark);
        recognitionCheck(session, f.aliceToken()).andExpect(jsonPath("$.decision").value("ALREADY_RECORDED"));

        assertThat(total("facetrack.recognition.decisions", "reason", "LOW_CONFIDENCE")).isEqualTo(lowBefore + 1);
        assertThat(registry.timer("facetrack.recognition.latency", "outcome", "MODEL_UNAVAILABLE").count()).isEqualTo((long) failBefore + 1);
        assertThat(total("facetrack.attendance.duplicates", "method", "MANUAL")).isEqualTo(manualDupBefore + 1);
        assertThat(total("facetrack.attendance.duplicates", "method", "RECOGNITION")).isEqualTo(selfDupBefore + 1);

        getAs("/actuator/metrics/facetrack.recognition.latency", adminToken).andExpect(status().isOk());
        getAs("/actuator/metrics/facetrack.recognition.latency", f.facultyToken()).andExpect(status().isForbidden());
        getAs("/actuator/metrics", null).andExpect(status().isUnauthorized());
        getAs("/actuator/env", adminToken).andExpect(status().is4xxClientError());
    }

    @Test
    void apiDescriptionCoversPublicRoutesOnly() throws Exception {
        JsonNode doc = body(getAs("/v3/api-docs", null).andExpect(status().isOk()));
        JsonNode paths = doc.get("paths");
        assertThat(paths.has("/api/v1/attendance-sessions/{sessionId}/recognition-check")).isTrue();
        assertThat(paths.fieldNames()).toIterable().allMatch(p -> p.startsWith("/api/v1/"));
        assertThat(doc.at("/components/securitySchemes/bearer/scheme").asText()).isEqualTo("bearer");
        assertThat(paths.findValuesAsText("name")).doesNotContain("auth", "authentication");
    }

    @Test
    void adminSignInIsAudited() {
        assertThat(count("select count(*) from audit_events where action = 'ADMIN_SIGNED_IN'")).isEqualTo(1);
    }

    private double total(String meter, String tag, String value) {
        return registry.find(meter).tag(tag, value).counters().stream().mapToDouble(c -> c.count()).sum();
    }
}
