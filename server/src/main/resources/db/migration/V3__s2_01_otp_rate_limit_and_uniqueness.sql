-- =========================================================================
-- Flyway Migration V3: S2-01 OTP Rate-Limit Events & Active Challenge Uniqueness
-- =========================================================================

-- 1. Defensively invalidate any older duplicate active challenges so adding
--    the partial unique index is safe on existing dev/staging databases.
WITH ranked AS (
    SELECT id,
           ROW_NUMBER() OVER (
               PARTITION BY email, purpose
               ORDER BY created_at DESC, id DESC
           ) AS rn
    FROM otps
    WHERE verified = false AND invalidated_at IS NULL
)
UPDATE otps
SET invalidated_at = clock_timestamp()
WHERE id IN (SELECT id FROM ranked WHERE rn > 1);

-- 2. Enforce at most one active (unverified, non-invalidated) OTP per (email, purpose)
CREATE UNIQUE INDEX IF NOT EXISTS uq_otps_active_email_purpose
    ON otps (email, purpose)
    WHERE verified = false AND invalidated_at IS NULL;

-- 3. Persistent sliding-window rate-limit events table (PostgreSQL-backed)
CREATE TABLE IF NOT EXISTS otp_rate_limit_events (
    id BIGSERIAL PRIMARY KEY,
    bucket_type VARCHAR(32) NOT NULL,
    bucket_key VARCHAR(255) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT clock_timestamp()
);

CREATE INDEX IF NOT EXISTS idx_otp_rate_limit_lookup
    ON otp_rate_limit_events (bucket_type, bucket_key, created_at DESC);
