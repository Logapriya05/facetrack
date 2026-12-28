-- Tokens issued before this moment stop working. Empty: the password was never changed.
ALTER TABLE users ADD COLUMN password_changed_at TIMESTAMPTZ;
