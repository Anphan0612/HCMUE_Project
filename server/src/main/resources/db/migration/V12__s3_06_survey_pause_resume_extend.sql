-- =========================================================================
-- Flyway Migration V12: S3-06 Survey Pause, Resume & Deadline Extension
-- =========================================================================

ALTER TABLE surveys
    ADD COLUMN IF NOT EXISTS paused_at TIMESTAMP WITH TIME ZONE,
    ADD COLUMN IF NOT EXISTS resumed_at TIMESTAMP WITH TIME ZONE,
    ADD COLUMN IF NOT EXISTS deadline_extended_at TIMESTAMP WITH TIME ZONE,
    ADD COLUMN IF NOT EXISTS deadline_extension_count INT NOT NULL DEFAULT 0;

ALTER TABLE surveys
    ADD CONSTRAINT chk_surveys_deadline_extension_count CHECK (deadline_extension_count >= 0);
