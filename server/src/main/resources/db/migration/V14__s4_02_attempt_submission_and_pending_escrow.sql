-- =========================================================================
-- Flyway Migration V14: S4-02 Attempt Submission, Pending Escrow & Guidance
-- Additive only (V1-V13 remain untouched).
-- =========================================================================

-- 1. Extend immutable ledger constraints for attempt submission (JP posting)
ALTER TABLE ledger_journals
    DROP CONSTRAINT IF EXISTS chk_ledger_journals_event_type;

ALTER TABLE ledger_journals
    ADD CONSTRAINT chk_ledger_journals_event_type CHECK (
        event_type IN (
            'TEST_CREDIT',
            'HOLD_BUDGET',
            'RELEASE_HOLD',
            'ATTEMPT_RESERVE',
            'ATTEMPT_RELEASE',
            'ATTEMPT_SUBMIT',
            'REWARD',
            'WITHDRAWAL_REQUEST',
            'COMPENSATING_REVERSAL'
        )
    );

ALTER TABLE ledger_entries
    DROP CONSTRAINT IF EXISTS chk_ledger_entries_account;

ALTER TABLE ledger_entries
    ADD CONSTRAINT chk_ledger_entries_account CHECK (
        account_code IN (
            'mock_cash_source',
            'creator_available',
            'survey_free',
            'attempt_reserved',
            'student_pending',
            'deferred_fee',
            'student_available',
            'student_withdrawing',
            'platform_revenue'
        )
    );

-- 2. Extend submissions with nullable attempt-backed columns for S4-02..S4-05
ALTER TABLE submissions
    ADD COLUMN IF NOT EXISTS participation_id BIGINT REFERENCES participations(id) ON DELETE RESTRICT,
    ADD COLUMN IF NOT EXISTS attempt_id BIGINT REFERENCES attempts(id) ON DELETE RESTRICT,
    ADD COLUMN IF NOT EXISTS attempt_ref VARCHAR(32),
    ADD COLUMN IF NOT EXISTS submit_idempotency_key VARCHAR(128),
    ADD COLUMN IF NOT EXISTS submit_request_fingerprint VARCHAR(64),
    ADD COLUMN IF NOT EXISTS submit_journal_id BIGINT REFERENCES ledger_journals(id) ON DELETE RESTRICT,
    ADD COLUMN IF NOT EXISTS too_fast_flag BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS auto_approve_due_at TIMESTAMP WITH TIME ZONE,
    ADD COLUMN IF NOT EXISTS reserved_price_vnd BIGINT,
    ADD COLUMN IF NOT EXISTS reserved_reward_vnd BIGINT,
    ADD COLUMN IF NOT EXISTS reserved_fee_vnd BIGINT;

ALTER TABLE submissions
    DROP CONSTRAINT IF EXISTS chk_submissions_status;

ALTER TABLE submissions
    ADD CONSTRAINT chk_submissions_status CHECK (
        status IN (
            'PENDING',
            'MANUAL_REVIEW',
            'APPROVED',
            'REJECTED',
            'AUTO_APPROVED',
            'DISPUTED',
            'REJECTED_FINAL'
        )
    );

ALTER TABLE submissions
    DROP CONSTRAINT IF EXISTS chk_submissions_reserved_amounts;

ALTER TABLE submissions
    ADD CONSTRAINT chk_submissions_reserved_amounts CHECK (
        reserved_price_vnd IS NULL
        OR (
            reserved_price_vnd > 0
            AND reserved_reward_vnd >= 0
            AND reserved_fee_vnd >= 0
            AND reserved_price_vnd = reserved_reward_vnd + reserved_fee_vnd
        )
    );

CREATE UNIQUE INDEX IF NOT EXISTS uk_submissions_participation
    ON submissions (participation_id)
    WHERE participation_id IS NOT NULL;

CREATE UNIQUE INDEX IF NOT EXISTS uk_submissions_attempt
    ON submissions (attempt_id)
    WHERE attempt_id IS NOT NULL;

CREATE UNIQUE INDEX IF NOT EXISTS uk_submissions_student_attempt_idem
    ON submissions (student_id, attempt_id, submit_idempotency_key)
    WHERE submit_idempotency_key IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_submissions_survey_status
    ON submissions (survey_id, status);

CREATE INDEX IF NOT EXISTS idx_submissions_auto_approve_due
    ON submissions (auto_approve_due_at)
    WHERE status = 'PENDING' AND auto_approve_due_at IS NOT NULL;
