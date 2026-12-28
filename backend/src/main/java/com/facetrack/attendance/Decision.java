package com.facetrack.attendance;

/** What the backend decided for a recognition attempt or manual submission. */
public enum Decision {
    /** Attendance row created. */
    MARKED,
    /** A row already existed for (session, student); nothing changed. Idempotent success. */
    ALREADY_RECORDED,
    /** Manual change of an existing row's status (audited correction). */
    CORRECTED,
    /** Capture problem (no face, several faces, poor quality, bad file): try again or use manual fallback. */
    RETRY_CAPTURE,
    /** Identity is uncertain or not acceptable: faculty must verify manually. Never auto-marked. */
    MANUAL_REVIEW_REQUIRED
}
