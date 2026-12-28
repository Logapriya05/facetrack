-- FaceTrack core schema. Biometric artifacts (images, LBPH model) are NOT stored here.

CREATE TABLE users (
    id            BIGSERIAL PRIMARY KEY,
    email         VARCHAR(255) NOT NULL UNIQUE,
    password_hash VARCHAR(100) NOT NULL,
    role          VARCHAR(20)  NOT NULL CHECK (role IN ('STUDENT', 'FACULTY', 'ADMIN')),
    status        VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'INACTIVE')),
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE TABLE students (
    id           BIGSERIAL PRIMARY KEY,
    user_id      BIGINT       NOT NULL UNIQUE REFERENCES users (id),
    -- student_code is the ID the recognition model labels map to (dataset folder "<code>_<name>")
    student_code VARCHAR(50)  NOT NULL UNIQUE,
    display_name VARCHAR(150) NOT NULL,
    status       VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'INACTIVE'))
);

CREATE TABLE faculty (
    id           BIGSERIAL PRIMARY KEY,
    user_id      BIGINT       NOT NULL UNIQUE REFERENCES users (id),
    display_name VARCHAR(150) NOT NULL,
    status       VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'INACTIVE'))
);

CREATE TABLE courses (
    id    BIGSERIAL PRIMARY KEY,
    code  VARCHAR(30)  NOT NULL UNIQUE,
    title VARCHAR(200) NOT NULL
);

CREATE TABLE class_sections (
    id            BIGSERIAL PRIMARY KEY,
    course_id     BIGINT      NOT NULL REFERENCES courses (id),
    section_name  VARCHAR(30) NOT NULL,
    academic_term VARCHAR(30) NOT NULL,
    UNIQUE (course_id, section_name, academic_term)
);

CREATE TABLE enrollments (
    id               BIGSERIAL PRIMARY KEY,
    student_id       BIGINT      NOT NULL REFERENCES students (id),
    class_section_id BIGINT      NOT NULL REFERENCES class_sections (id),
    status           VARCHAR(20) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'DROPPED')),
    UNIQUE (student_id, class_section_id)
);

CREATE TABLE faculty_assignments (
    id               BIGSERIAL PRIMARY KEY,
    faculty_id       BIGINT NOT NULL REFERENCES faculty (id),
    class_section_id BIGINT NOT NULL REFERENCES class_sections (id),
    UNIQUE (faculty_id, class_section_id)
);

CREATE TABLE recognition_models (
    id                 BIGSERIAL PRIMARY KEY,
    model_version      VARCHAR(50)   NOT NULL UNIQUE,
    -- opaque label only (e.g. "trainer/trainer.yml@2026-12-21"); never a path served by the API
    artifact_reference VARCHAR(255)  NOT NULL,
    distance_threshold NUMERIC(8, 3) NOT NULL CHECK (distance_threshold > 0),
    threshold_version  VARCHAR(50)   NOT NULL,
    deployed_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    active             BOOLEAN       NOT NULL DEFAULT FALSE
);
-- At most one active model.
CREATE UNIQUE INDEX ux_recognition_models_one_active ON recognition_models (active) WHERE active;

CREATE TABLE attendance_sessions (
    id               BIGSERIAL PRIMARY KEY,
    class_section_id BIGINT      NOT NULL REFERENCES class_sections (id),
    faculty_id       BIGINT      NOT NULL REFERENCES faculty (id),
    title            VARCHAR(150),
    starts_at        TIMESTAMPTZ NOT NULL,
    ends_at          TIMESTAMPTZ NOT NULL,
    status           VARCHAR(20) NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'CLOSED')),
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    closed_at        TIMESTAMPTZ,
    CHECK (ends_at > starts_at)
);
CREATE INDEX ix_attendance_sessions_section ON attendance_sessions (class_section_id, starts_at);

CREATE TABLE recognition_results (
    id                   BIGSERIAL PRIMARY KEY,
    session_id           BIGINT      NOT NULL REFERENCES attendance_sessions (id),
    requested_by         BIGINT      NOT NULL REFERENCES users (id),
    candidate_student_id BIGINT REFERENCES students (id),
    result_status        VARCHAR(30) NOT NULL,
    decision             VARCHAR(30) NOT NULL,
    reason_code          VARCHAR(40),
    distance_value       NUMERIC(10, 3),
    threshold_value      NUMERIC(8, 3),
    threshold_version    VARCHAR(50),
    model_version        VARCHAR(50),
    created_at           TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_recognition_results_session ON recognition_results (session_id);

CREATE TABLE attendance_records (
    id                    BIGSERIAL PRIMARY KEY,
    session_id            BIGINT      NOT NULL REFERENCES attendance_sessions (id),
    student_id            BIGINT      NOT NULL REFERENCES students (id),
    status                VARCHAR(20) NOT NULL CHECK (status IN ('PRESENT', 'ABSENT')),
    marked_at             TIMESTAMPTZ NOT NULL DEFAULT now(),
    method                VARCHAR(20) NOT NULL CHECK (method IN ('RECOGNITION', 'MANUAL')),
    recognition_result_id BIGINT REFERENCES recognition_results (id),
    marked_by             BIGINT      NOT NULL REFERENCES users (id),
    -- The real duplicate guard: concurrent submissions cannot create two rows.
    CONSTRAINT ux_attendance_session_student UNIQUE (session_id, student_id)
);
CREATE INDEX ix_attendance_records_student ON attendance_records (student_id);

CREATE TABLE attendance_corrections (
    id                   BIGSERIAL PRIMARY KEY,
    attendance_record_id BIGINT       NOT NULL REFERENCES attendance_records (id),
    actor_id             BIGINT       NOT NULL REFERENCES users (id),
    previous_status      VARCHAR(20)  NOT NULL,
    new_status           VARCHAR(20)  NOT NULL,
    reason               VARCHAR(500) NOT NULL,
    created_at           TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE TABLE audit_events (
    id          BIGSERIAL PRIMARY KEY,
    actor_id    BIGINT REFERENCES users (id),
    action      VARCHAR(60) NOT NULL,
    entity_type VARCHAR(60) NOT NULL,
    entity_id   BIGINT,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    -- small JSON object; never images, embeddings or distances tied to raw images
    metadata    TEXT
);
CREATE INDEX ix_audit_events_created ON audit_events (created_at DESC);

-- Baseline model row. 60 is the cut-off already used in recognizer.py; it has NOT been
-- calibrated on held-out data (see docs/known-limitations.md). Admins can add/activate others.
INSERT INTO recognition_models (model_version, artifact_reference, distance_threshold, threshold_version, active)
VALUES ('lbph-baseline', 'trainer/trainer.yml (legacy academic model)', 60.000, 'legacy-recognizer-py', TRUE);
