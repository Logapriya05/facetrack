package com.facetrack.attendance;

import java.util.function.Supplier;

import org.springframework.stereotype.Component;

import com.facetrack.recognition.RecognitionResponse;
import com.facetrack.recognition.RecognitionUnavailableException;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

/** Totals only, readable by admins at /actuator/metrics. Tags never hold a student, session, class or distance. */
@Component
public class AttendanceMetrics {
    private final MeterRegistry registry;

    public AttendanceMetrics(MeterRegistry registry) { this.registry = registry; }

    /** Times one call to Python. outcome = the status it returned, or TIMEOUT, UNAVAILABLE, ... when it failed. */
    RecognitionResponse timeRecognition(Supplier<RecognitionResponse> call) {
        Timer.Sample sample = Timer.start(registry);
        String outcome = "ERROR";
        try {
            RecognitionResponse r = call.get();
            outcome = r.status().name();
            return r;
        } catch (RecognitionUnavailableException e) {
            outcome = e.getKind().name();
            throw e;
        } finally {
            sample.stop(registry.timer("facetrack.recognition.latency", "outcome", outcome));
        }
    }

    void decision(Decision decision, String reasonCode) {
        registry.counter("facetrack.recognition.decisions", "decision", decision.name(),
                "reason", reasonCode == null ? "NONE" : reasonCode).increment();
    }

    void duplicate(AttendanceMethod method) {
        registry.counter("facetrack.attendance.duplicates", "method", method.name()).increment();
    }
}
