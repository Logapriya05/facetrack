package com.facetrack.recognition;

import java.time.Duration;
import java.util.concurrent.TimeoutException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import org.springframework.web.reactive.function.client.WebClientResponseException;

import io.netty.channel.ChannelOption;
import io.netty.handler.timeout.ReadTimeoutException;
import reactor.netty.http.client.HttpClient;

import com.facetrack.common.RequestIdFilter;
import com.facetrack.recognition.RecognitionUnavailableException.Kind;

/**
 * Narrow client for POST /internal/v1/recognitions. Connect + response timeouts are set,
 * the response is schema-checked, and every failure maps to RecognitionUnavailableException
 * so the caller can fall back safely instead of marking attendance.
 */
@Component
public class RecognitionClient {
    private static final Logger log = LoggerFactory.getLogger(RecognitionClient.class);
    static final String EXPECTED_CONTRACT = "1";

    private final WebClient webClient;
    private final RecognitionProperties props;

    public RecognitionClient(WebClient.Builder builder, RecognitionProperties props) {
        this.props = props;
        HttpClient http = HttpClient.create()
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, (int) props.connectTimeout().toMillis())
                .responseTimeout(props.readTimeout());
        this.webClient = builder
                .baseUrl(props.baseUrl())
                .clientConnector(new ReactorClientHttpConnector(http))
                .defaultHeader("X-Internal-Token", props.serviceToken())
                // Runs on the calling thread (every call blocks), so the current request's id is available.
                .filter((request, next) -> next.exchange(ClientRequest.from(request)
                        .header(RequestIdFilter.HEADER, RequestIdFilter.current()).build()))
                .build();
    }

    public RecognitionResponse recognize(byte[] image, MediaType contentType) {
        MultipartBodyBuilder body = new MultipartBodyBuilder();
        body.part("image", new ByteArrayResource(image) {
            @Override public String getFilename() { return "capture"; } // no client filename forwarded
        }).contentType(contentType);

        RecognitionResponse response;
        try {
            response = webClient.post()
                    .uri("/internal/v1/recognitions")
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(BodyInserters.fromMultipartData(body.build()))
                    .retrieve()
                    .bodyToMono(RecognitionResponse.class)
                    // hard upper bound in addition to the Netty response timeout
                    .block(props.readTimeout().plus(Duration.ofSeconds(1)));
        } catch (WebClientResponseException e) {
            Kind kind = switch (e.getStatusCode().value()) {
                case 503 -> Kind.MODEL_UNAVAILABLE;
                case 504 -> Kind.TIMEOUT; // too many photos were waiting
                default -> Kind.UNAVAILABLE;
            };
            log.warn("Recognition service returned HTTP {}", e.getStatusCode().value());
            throw new RecognitionUnavailableException(kind, "Recognition service error " + e.getStatusCode().value(), e);
        } catch (WebClientRequestException e) {
            Kind kind = isTimeout(e) ? Kind.TIMEOUT : Kind.UNAVAILABLE;
            log.warn("Recognition service unreachable: {}", kind);
            throw new RecognitionUnavailableException(kind, "Recognition service unreachable", e);
        } catch (IllegalStateException e) { // block() timed out
            throw new RecognitionUnavailableException(Kind.TIMEOUT, "Recognition service timed out", e);
        } catch (RuntimeException e) {
            if (isTimeout(e)) throw new RecognitionUnavailableException(Kind.TIMEOUT, "Recognition service timed out", e);
            // e.g. JSON decoding failure
            throw new RecognitionUnavailableException(Kind.INVALID_RESPONSE, "Unreadable recognition response", e);
        }
        validate(response);
        return response;
    }

    // ------------------------------------------------------------------ enrollment

    public record SampleResponse(String contractVersion, String studentCode, String status, String reasonCode, Integer sampleCount) {}
    public record DeleteResponse(String contractVersion, String studentCode, Integer deletedSamples, Boolean stillInModel) {}
    public record TrainingResponse(String contractVersion, String modelVersion, Integer identities, Integer samples,
                                   java.util.List<String> skippedStudentCodes) {}

    public record HealthResponse(String contractVersion, Boolean modelLoaded, String modelVersion) {}

    /** Which model the recognition service is using right now. */
    public HealthResponse health() {
        HealthResponse r = exchange(() -> webClient.get().uri("/internal/v1/health").retrieve().bodyToMono(HealthResponse.class)
                .block(props.readTimeout().plus(Duration.ofSeconds(1))));
        if (r == null || r.modelLoaded() == null || r.modelVersion() == null || !EXPECTED_CONTRACT.equals(r.contractVersion()))
            throw invalid("bad health response");
        return r;
    }

    /** Sends one face frame to be stored as an enrollment sample for the student. */
    public SampleResponse addSample(String studentCode, String displayName, byte[] image, MediaType contentType) {
        MultipartBodyBuilder body = new MultipartBodyBuilder();
        body.part("image", new ByteArrayResource(image) {
            @Override public String getFilename() { return "sample"; }
        }).contentType(contentType);
        body.part("display_name", displayName);
        SampleResponse r = exchange(() -> webClient.post()
                .uri("/internal/v1/enrollments/{code}/samples", studentCode)
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(BodyInserters.fromMultipartData(body.build()))
                .retrieve().bodyToMono(SampleResponse.class)
                .block(props.readTimeout().plus(Duration.ofSeconds(1))));
        if (r == null || r.status() == null || r.sampleCount() == null || !EXPECTED_CONTRACT.equals(r.contractVersion()))
            throw invalid("bad enrollment response");
        return r;
    }

    public DeleteResponse deleteSamples(String studentCode) {
        DeleteResponse r = exchange(() -> webClient.delete()
                .uri("/internal/v1/enrollments/{code}", studentCode)
                .retrieve().bodyToMono(DeleteResponse.class)
                .block(props.readTimeout().plus(Duration.ofSeconds(1))));
        if (r == null || r.deletedSamples() == null) throw invalid("bad delete response");
        return r;
    }

    /**
     * Retrains LBPH from the stored samples of these students. Python answers 409 when there is not enough data;
     * with unloadIfEmpty it then also removes the current model.
     */
    public TrainingResponse train(java.util.List<String> studentCodes, boolean unloadIfEmpty) {
        TrainingResponse r = exchange(() -> webClient.post()
                .uri("/internal/v1/model/training")
                .httpRequest(req -> ((reactor.netty.http.client.HttpClientRequest) req.getNativeRequest())
                        .responseTimeout(props.trainingTimeout()))
                .bodyValue(java.util.Map.of("studentCodes", studentCodes, "unloadIfEmpty", unloadIfEmpty))
                .retrieve().bodyToMono(TrainingResponse.class)
                .block(props.trainingTimeout().plus(Duration.ofSeconds(5))));
        if (r == null || r.modelVersion() == null || r.modelVersion().isBlank() || !EXPECTED_CONTRACT.equals(r.contractVersion()))
            throw invalid("bad training response");
        return r;
    }

    /** Same failure mapping as recognize(); a 409 from Python is passed on as a business conflict. */
    private <T> T exchange(java.util.function.Supplier<T> call) {
        try {
            return call.get();
        } catch (WebClientResponseException e) {
            if (e.getStatusCode().value() == 409 && e.getResponseBodyAsString().contains("TRAINING_IN_PROGRESS"))
                throw com.facetrack.common.ApiException.conflict("TRAINING_IN_PROGRESS",
                        "The model is being retrained. Try again when it has finished");
            if (e.getStatusCode().value() == 409)
                throw com.facetrack.common.ApiException.conflict("NOT_ENOUGH_DATA",
                        "Not enough face samples to train. Each student needs at least 5 accepted samples.");
            log.warn("Recognition service returned HTTP {}", e.getStatusCode().value());
            throw new RecognitionUnavailableException(Kind.UNAVAILABLE, "Recognition service error " + e.getStatusCode().value(), e);
        } catch (WebClientRequestException e) {
            throw new RecognitionUnavailableException(isTimeout(e) ? Kind.TIMEOUT : Kind.UNAVAILABLE, "Recognition service unreachable", e);
        } catch (IllegalStateException e) {
            throw new RecognitionUnavailableException(Kind.TIMEOUT, "Recognition service timed out", e);
        } catch (RecognitionUnavailableException | com.facetrack.common.ApiException e) {
            throw e;
        } catch (RuntimeException e) {
            if (isTimeout(e)) throw new RecognitionUnavailableException(Kind.TIMEOUT, "Recognition service timed out", e);
            throw new RecognitionUnavailableException(Kind.INVALID_RESPONSE, "Unreadable recognition response", e);
        }
    }

    private static boolean isTimeout(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof ReadTimeoutException || t instanceof TimeoutException
                    || t instanceof io.netty.channel.ConnectTimeoutException) return true;
        }
        return false;
    }

    /** Never trust the other side blindly: check version and required fields per status. */
    static void validate(RecognitionResponse r) {
        if (r == null || r.status() == null || !EXPECTED_CONTRACT.equals(r.contractVersion()))
            throw invalid("missing status or unsupported contract version");
        if (r.status() == RecognitionResponse.Status.MATCH_CANDIDATE) {
            if (r.candidateStudentId() == null || r.candidateStudentId().isBlank())
                throw invalid("MATCH_CANDIDATE without candidateStudentId");
            if (r.distance() == null || r.distance().isNaN() || r.distance() < 0)
                throw invalid("MATCH_CANDIDATE without a valid distance");
            if (r.modelVersion() == null || r.modelVersion().isBlank())
                throw invalid("MATCH_CANDIDATE without modelVersion");
        }
    }

    private static RecognitionUnavailableException invalid(String why) {
        return new RecognitionUnavailableException(Kind.INVALID_RESPONSE, "Invalid recognition response: " + why, null);
    }
}
