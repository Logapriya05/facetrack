-- "From the start of the class" was stored as an empty joined_at. For a student still in the class both columns were then
-- empty, and Hibernate loads such a row as nothing, so the student's absences were missing from every report.
-- 1970-01-01 now means "from the start of the class".
UPDATE enrollment_periods SET joined_at = TIMESTAMPTZ '1970-01-01 00:00:00Z' WHERE joined_at IS NULL;
ALTER TABLE enrollment_periods ALTER COLUMN joined_at SET NOT NULL;
