-- =========================================================================
-- Flyway Migration V16: S4-03 Submission Review, Rejection Reserve & History
-- Additive only (V1-V15 remain untouched).
-- =========================================================================

-- 1. Extend immutable ledger constraints for JA (approve) and JR (reject) postings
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
            'SUBMISSION_APPROVE',
            'SUBMISSION_REJECT',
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
            'rejection_reserve',
            'student_available',
            'student_withdrawing',
            'platform_revenue'
        )
    );

-- 2. Extend submissions with nullable review audit & appeal metadata
ALTER TABLE submissions
    ADD COLUMN IF NOT EXISTS reviewed_by BIGINT REFERENCES users(id) ON DELETE RESTRICT,
    ADD COLUMN IF NOT EXISTS reviewer_role VARCHAR(16),
    ADD COLUMN IF NOT EXISTS rejection_reason_code VARCHAR(40),
    ADD COLUMN IF NOT EXISTS review_note TEXT,
    ADD COLUMN IF NOT EXISTS review_idempotency_key VARCHAR(128),
    ADD COLUMN IF NOT EXISTS review_request_fingerprint VARCHAR(64),
    ADD COLUMN IF NOT EXISTS decision_journal_id BIGINT REFERENCES ledger_journals(id) ON DELETE RESTRICT,
    ADD COLUMN IF NOT EXISTS rejection_notice_at TIMESTAMP WITH TIME ZONE,
    ADD COLUMN IF NOT EXISTS appeal_deadline_at TIMESTAMP WITH TIME ZONE;

ALTER TABLE submissions
    DROP CONSTRAINT IF EXISTS chk_submissions_reviewer_role;

ALTER TABLE submissions
    ADD CONSTRAINT chk_submissions_reviewer_role CHECK (
        reviewer_role IS NULL OR reviewer_role IN ('CREATOR', 'ADMIN', 'SYSTEM')
    );

ALTER TABLE submissions
    DROP CONSTRAINT IF EXISTS chk_submissions_rejection_reason_code;

ALTER TABLE submissions
    ADD CONSTRAINT chk_submissions_rejection_reason_code CHECK (
        rejection_reason_code IS NULL OR rejection_reason_code IN (
            'MISSING_EXTERNAL_RESPONSE',
            'FAILED_ATTENTION_CHECK',
            'DUPLICATE_OR_LOW_EFFORT',
            'SUSPECTED_FRAUD',
            'OTHER'
        )
    );

ALTER TABLE submissions
    DROP CONSTRAINT IF EXISTS chk_submissions_rejected_requires_reason_and_deadline;

ALTER TABLE submissions
    ADD CONSTRAINT chk_submissions_rejected_requires_reason_and_deadline CHECK (
        status <> 'REJECTED'
        OR (
            rejection_reason IS NOT NULL
            AND char_length(trim(rejection_reason)) >= 10
            AND rejection_reason_code IS NOT NULL
            AND rejection_notice_at IS NOT NULL
            AND appeal_deadline_at IS NOT NULL
            AND appeal_deadline_at > rejection_notice_at
        )
    );

ALTER TABLE submissions
    DROP CONSTRAINT IF EXISTS chk_submissions_approved_requires_reviewed_at;

ALTER TABLE submissions
    ADD CONSTRAINT chk_submissions_approved_requires_reviewed_at CHECK (
        status NOT IN ('APPROVED', 'AUTO_APPROVED') OR reviewed_at IS NOT NULL
    );

-- 3. Idempotency & lookup indexes
CREATE UNIQUE INDEX IF NOT EXISTS uk_submissions_review_actor_idem
    ON submissions (reviewed_by, review_idempotency_key)
    WHERE reviewed_by IS NOT NULL AND review_idempotency_key IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_submissions_student_submitted
    ON submissions (student_id, submitted_at DESC, id DESC);

CREATE INDEX IF NOT EXISTS idx_submissions_manual_review
    ON submissions (status, submitted_at ASC)
    WHERE status = 'MANUAL_REVIEW';
