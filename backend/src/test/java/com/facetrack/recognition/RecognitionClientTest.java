package com.facetrack.recognition;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.WebClient;

import com.facetrack.recognition.RecognitionUnavailableException.Kind;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;

class RecognitionClientTest {
    private MockWebServer server;
    private RecognitionClient client;
    private static final byte[] IMG = {(byte) 0x89, 'P', 'N', 'G'};

    @BeforeEach
    void setUp() throws IOException {
        server = new MockWebServer();
        server.start();
        client = new RecognitionClient(WebClient.builder(), new RecognitionProperties(
                server.url("/").toString(), "secret-token", Duration.ofMillis(500), Duration.ofMillis(500), 2_000_000, Duration.ofSeconds(5), false, 10));
    }

    @AfterEach
    void tearDown() throws IOException { server.shutdown(); }

    private void respond(int code, String body) {
        server.enqueue(new MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body));
    }

    @Test
    void parsesValidResponseAndSendsServiceToken() throws InterruptedException {
        respond(200, """
                {"contractVersion":"1","status":"MATCH_CANDIDATE","candidateStudentId":"1001","distance":41.2,
                 "modelVersion":"lbph-baseline","quality":"ACCEPTABLE","reasonCode":null,"faceCount":1}""");
        RecognitionResponse r = client.recognize(IMG, MediaType.IMAGE_PNG);
        assertThat(r.status()).isEqualTo(RecognitionResponse.Status.MATCH_CANDIDATE);
        assertThat(r.distance()).isEqualTo(41.2);
        RecordedRequest req = server.takeRequest(1, TimeUnit.SECONDS);
        assertThat(req.getPath()).isEqualTo("/internal/v1/recognitions");
        assertThat(req.getHeader("X-Internal-Token")).isEqualTo("secret-token");
        assertThat(req.getHeader("X-Request-Id")).isNotBlank();
    }

    @Test
    void rejectsWrongContractVersion() {
        respond(200, "{\"contractVersion\":\"2\",\"status\":\"NO_FACE\"}");
        assertKind(Kind.INVALID_RESPONSE);
    }

    @Test
    void rejectsMatchWithoutDistance() {
        respond(200, "{\"contractVersion\":\"1\",\"status\":\"MATCH_CANDIDATE\",\"candidateStudentId\":\"1\",\"modelVersion\":\"v\"}");
        assertKind(Kind.INVALID_RESPONSE);
    }

    @Test
    void rejectsUnknownStatusAndGarbage() {
        respond(200, "{\"contractVersion\":\"1\",\"status\":\"DEFINITELY_ALICE\"}");
        assertKind(Kind.INVALID_RESPONSE);
        respond(200, "not json");
        assertKind(Kind.INVALID_RESPONSE);
    }

    @Test
    void mapsModelUnavailableAndServerErrors() {
        respond(503, "{\"error\":\"MODEL_UNAVAILABLE\"}");
        assertKind(Kind.MODEL_UNAVAILABLE);
        respond(504, "{\"error\":\"OVERLOADED\"}");
        assertKind(Kind.TIMEOUT);
        respond(500, "{}");
        assertKind(Kind.UNAVAILABLE);
        respond(401, "{}");
        assertKind(Kind.UNAVAILABLE);
    }

    @Test
    void timesOutOnSlowService() {
        server.enqueue(new MockResponse().setHeadersDelay(3, TimeUnit.SECONDS).setBody("{}"));
        assertKind(Kind.TIMEOUT);
    }

    @Test
    void unreachableServiceIsUnavailable() throws IOException {
        server.shutdown();
        assertThatThrownBy(() -> client.recognize(IMG, MediaType.IMAGE_PNG))
                .isInstanceOf(RecognitionUnavailableException.class);
    }

    private void assertKind(Kind kind) {
        assertThatThrownBy(() -> client.recognize(IMG, MediaType.IMAGE_PNG))
                .isInstanceOfSatisfying(RecognitionUnavailableException.class, e -> assertThat(e.getKind()).isEqualTo(kind));
    }
}
