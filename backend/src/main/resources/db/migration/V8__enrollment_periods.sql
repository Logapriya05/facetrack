-- A student can leave a class and come back. Each stay is one row, so reports count only the sessions of those stays.
-- joined_at empty: from the start of the class. left_at empty: still in the class.
CREATE TABLE enrollment_periods (
    enrollment_id BIGINT NOT NULL REFERENCES enrollments (id),
    joined_at     TIMESTAMPTZ,
    left_at       TIMESTAMPTZ,
    CHECK (left_at IS NULL OR joined_at IS NULL OR left_at >= joined_at)
);
CREATE INDEX ix_enrollment_periods_enrollment ON enrollment_periods (enrollment_id);
CREATE UNIQUE INDEX ux_enrollment_periods_open ON enrollment_periods (enrollment_id) WHERE left_at IS NULL;

-- Existing enrollments become one stay. The leaving date comes from the audit trail; without one, today is used.
INSERT INTO enrollment_periods (enrollment_id, joined_at, left_at)
SELECT e.id, e.enrolled_at,
       CASE WHEN e.status = 'DROPPED' THEN GREATEST(e.enrolled_at, COALESCE(
           (SELECT max(a.created_at) FROM audit_events a WHERE a.entity_type = 'enrollment' AND a.entity_id = e.id
              AND a.action = 'ENROLLMENT_STATUS_CHANGED' AND a.metadata::text LIKE '%DROPPED%'), now())) END
FROM enrollments e;
ALTER TABLE enrollments DROP COLUMN enrolled_at;
