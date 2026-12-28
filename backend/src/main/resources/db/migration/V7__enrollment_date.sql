-- Sessions that ended before a student joined the class must not count as absences.
-- Empty means "from the start of the class". Existing rows take the date of their first enrollment from the audit trail.
ALTER TABLE enrollments ADD COLUMN enrolled_at TIMESTAMPTZ;
UPDATE enrollments e SET enrolled_at =
    (SELECT min(a.created_at) FROM audit_events a
     WHERE a.entity_type = 'enrollment' AND a.entity_id = e.id AND a.action = 'ENROLLMENT_ACTIVATED');
