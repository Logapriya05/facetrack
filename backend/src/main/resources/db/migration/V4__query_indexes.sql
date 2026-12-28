-- Lookups that start from the second column of a unique constraint, or from a plain foreign key, had no index.
CREATE INDEX ix_enrollments_section ON enrollments (class_section_id, status);
CREATE INDEX ix_faculty_assignments_section ON faculty_assignments (class_section_id);
CREATE INDEX ix_attendance_sessions_faculty ON attendance_sessions (faculty_id);
CREATE INDEX ix_attendance_corrections_record ON attendance_corrections (attendance_record_id);
CREATE INDEX ix_audit_events_entity ON audit_events (entity_type, entity_id);
