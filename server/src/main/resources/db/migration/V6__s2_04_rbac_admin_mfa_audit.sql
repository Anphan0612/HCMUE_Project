-- =========================================================================
-- Flyway Migration V6: S2-04 RBAC, Admin MFA/TOTP, Recovery Codes & Audit Logs
-- =========================================================================

-- 1. Session-bound MFA assurance timestamp (NULL for students and MFA-pending admins)
ALTER TABLE auth_sessions
    ADD COLUMN IF NOT EXISTS mfa_verified_at TIMESTAMP WITH TIME ZONE;

-- 2. Dedicated Admin Credentials (completely separate from student OTP login)
CREATE TABLE IF NOT EXISTS admin_credentials (
    user_id BIGINT PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    password_hash VARCHAR(100) NOT NULL,
    failed_login_attempts INT NOT NULL DEFAULT 0,
    login_locked_until TIMESTAMP WITH TIME ZONE,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT clock_timestamp()
);

-- 3. Admin TOTP MFA Secrets (AES-256-GCM ciphertext, replay & lockout tracking)
CREATE TABLE IF NOT EXISTS admin_mfa_secrets (
    user_id BIGINT PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    secret_ciphertext TEXT NOT NULL,
    enrolled_at TIMESTAMP WITH TIME ZONE,
    last_used_time_step BIGINT,
    failed_attempts INT NOT NULL DEFAULT 0,
    locked_until TIMESTAMP WITH TIME ZONE,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT clock_timestamp()
);

-- 4. Single-Use Admin Recovery Codes (server-keyed HMAC-SHA256 hashes only)
CREATE TABLE IF NOT EXISTS admin_recovery_codes (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    code_hash VARCHAR(64) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT clock_timestamp(),
    used_at TIMESTAMP WITH TIME ZONE,
    CONSTRAINT uk_admin_recovery_user_hash UNIQUE (user_id, code_hash)
);

CREATE INDEX IF NOT EXISTS idx_admin_recovery_codes_user_unused
    ON admin_recovery_codes (user_id)
    WHERE used_at IS NULL;

-- 5. Append-Only Security & Account-Lock Audit Trail
CREATE TABLE IF NOT EXISTS audit_logs (
    id BIGSERIAL PRIMARY KEY,
    action VARCHAR(64) NOT NULL,
    actor_user_id BIGINT REFERENCES users(id) ON DELETE SET NULL,
    target_user_id BIGINT REFERENCES users(id) ON DELETE SET NULL,
    reason VARCHAR(500),
    client_ip VARCHAR(64),
    metadata_json TEXT,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT clock_timestamp()
);

CREATE INDEX IF NOT EXISTS idx_audit_logs_created_at
    ON audit_logs (created_at DESC, id DESC);

CREATE INDEX IF NOT EXISTS idx_audit_logs_target_user
    ON audit_logs (target_user_id, created_at DESC);
