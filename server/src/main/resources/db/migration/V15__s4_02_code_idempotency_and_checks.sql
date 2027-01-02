-- =========================================================================
-- Flyway Migration V15: S4-02 Wrong-Code Idempotency & Integrity Checks
-- Additive only (V1-V14 remain untouched).
-- =========================================================================

-- 1. Persist wrong-code and code-lock outcomes per (student, attempt, idempotency_key)
--    so network/5xx retries never burn extra completion-code tries (M-02).
CREATE TABLE IF NOT EXISTS attempt_code_idempotency (
    id BIGSERIAL PRIMARY KEY,
    student_id BIGINT NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    attempt_id BIGINT NOT NULL REFERENCES attempts(id) ON DELETE RESTRICT,
    idempotency_key VARCHAR(128) NOT NULL,
    request_fingerprint VARCHAR(64) NOT NULL,
    outcome VARCHAR(24) NOT NULL CHECK (outcome IN ('WRONG_CODE', 'CODE_LOCKED')),
    attempts_used INT NOT NULL CHECK (attempts_used >= 1),
    attempts_remaining INT NOT NULL CHECK (attempts_remaining >= 0),
    allowed_attempts INT NOT NULL CHECK (allowed_attempts >= 1),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT clock_timestamp(),
    CONSTRAINT uk_attempt_code_idem UNIQUE (student_id, attempt_id, idempotency_key)
);

CREATE INDEX IF NOT EXISTS idx_attempt_code_idem_attempt
    ON attempt_code_idempotency (attempt_id, created_at DESC);

-- 2. Tighten submissions CHECK constraints against partial NULLs and MANUAL_REVIEW auto-approve (m-03)
ALTER TABLE submissions
    DROP CONSTRAINT IF EXISTS chk_submissions_reserved_amounts;

ALTER TABLE submissions
    ADD CONSTRAINT chk_submissions_reserved_amounts CHECK (
        (reserved_price_vnd IS NULL AND reserved_reward_vnd IS NULL AND reserved_fee_vnd IS NULL)
        OR (
            reserved_price_vnd IS NOT NULL
            AND reserved_reward_vnd IS NOT NULL
            AND reserved_fee_vnd IS NOT NULL
            AND reserved_price_vnd > 0
            AND reserved_reward_vnd >= 0
            AND reserved_fee_vnd >= 0
            AND reserved_price_vnd = reserved_reward_vnd + reserved_fee_vnd
        )
    );

ALTER TABLE submissions
    DROP CONSTRAINT IF EXISTS chk_submissions_manual_review_no_auto_approve;

ALTER TABLE submissions
    ADD CONSTRAINT chk_submissions_manual_review_no_auto_approve CHECK (
        NOT (status = 'MANUAL_REVIEW' AND auto_approve_due_at IS NOT NULL)
    );
