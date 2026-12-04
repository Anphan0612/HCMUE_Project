-- =========================================================================
-- Flyway Migration V2: S1-05 OTP Hardening (purpose, nonce, invalidation,
-- atomic consumption timestamps, and lookup index)
-- =========================================================================

ALTER TABLE otps
    ADD COLUMN IF NOT EXISTS purpose VARCHAR(32) NOT NULL DEFAULT 'LOGIN',
    ADD COLUMN IF NOT EXISTS challenge_nonce VARCHAR(64) NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS invalidated_at TIMESTAMP WITH TIME ZONE,
    ADD COLUMN IF NOT EXISTS consumed_at TIMESTAMP WITH TIME ZONE;

CREATE INDEX IF NOT EXISTS idx_otps_email_purpose_created
    ON otps (email, purpose, created_at DESC);
