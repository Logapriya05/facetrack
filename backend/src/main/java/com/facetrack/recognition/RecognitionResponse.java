package com.facetrack.recognition;

/** Mirror of the Python service's v1 contract (recognition-service/app/contract.py). */
public record RecognitionResponse(
        String contractVersion,
        String requestId,
        Status status,
        String candidateStudentId,
        Double distance,
        String modelVersion,
        String quality,
        String reasonCode,
        Integer faceCount,
        Integer processingMs) {

    public enum Status { MATCH_CANDIDATE, NO_CANDIDATE, NO_FACE, MULTIPLE_FACES, POOR_QUALITY, INVALID_IMAGE }
}
