package com.facetrack.recognition;

/** The recognition service could not give a usable answer (down, timeout, 5xx, bad schema). */
public class RecognitionUnavailableException extends RuntimeException {
    public enum Kind { UNAVAILABLE, TIMEOUT, INVALID_RESPONSE, MODEL_UNAVAILABLE }

    private final Kind kind;

    public RecognitionUnavailableException(Kind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
    }

    public Kind getKind() { return kind; }
}
