-- Faculty can clear a review entry that needs no attendance mark. The attempt itself stays as evidence.
ALTER TABLE recognition_results ADD COLUMN dismissed_at TIMESTAMPTZ;
