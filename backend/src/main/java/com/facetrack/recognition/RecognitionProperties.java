package com.facetrack.recognition;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

@Validated
@ConfigurationProperties(prefix = "facetrack.recognition")
public record RecognitionProperties(
        @NotBlank String baseUrl,
        @NotBlank String serviceToken,
        @NotNull Duration connectTimeout,
        @NotNull Duration readTimeout,
        long maxImageBytes,
        /** Retraining reads every sample; it can take much longer than a recognition. */
        @DefaultValue("PT2M") Duration trainingTimeout,
        /** Students may send a saved photo instead of a camera frame. Only for demos: a photo of a friend is easy to find. */
        @DefaultValue("false") boolean studentPhotoUpload,
        /** Stored check-in attempts per student and session, so one student cannot flood the review queue. */
        @DefaultValue("10") @Min(1) int maxAttemptsPerSession) {
}
