-- Consent and bookkeeping for face samples captured through the dashboard.
-- The face images themselves live only in the recognition service's dataset folder, never in this database.
CREATE TABLE face_enrollments (
    id                  BIGSERIAL PRIMARY KEY,
    student_id          BIGINT      NOT NULL UNIQUE REFERENCES students (id),
    status              VARCHAR(20) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'DELETED')),
    consent_recorded_at TIMESTAMPTZ NOT NULL,
    consent_recorded_by BIGINT      NOT NULL REFERENCES users (id),
    sample_count        INT         NOT NULL DEFAULT 0 CHECK (sample_count >= 0),
    last_sample_at      TIMESTAMPTZ,
    deleted_at          TIMESTAMPTZ
);
