-- =========================================================================
-- Flyway Migration V13: S4-01 Participations, Attempts & TTL Slot Reservation
-- Additive only (V1-V12 remain untouched).
-- =========================================================================

-- 1. Extend immutable ledger constraints for attempt budget reservation & release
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
            'student_available',
            'student_pending',
            'student_withdrawing',
            'platform_revenue'
        )
    );

-- 2. Canonical participation record per (survey, student)
CREATE TABLE IF NOT EXISTS participations (
    id BIGSERIAL PRIMARY KEY,
    survey_id BIGINT NOT NULL REFERENCES surveys(id) ON DELETE RESTRICT,
    student_id BIGINT NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    code_attempts_used INT NOT NULL DEFAULT 0 CHECK (code_attempts_used >= 0),
    failed_code_attempts INT NOT NULL DEFAULT 0 CHECK (failed_code_attempts >= 0),
    allowed_code_attempts INT NOT NULL DEFAULT 5 CHECK (allowed_code_attempts >= 1),
    code_locked BOOLEAN NOT NULL DEFAULT FALSE,
    code_locked_at TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT clock_timestamp(),
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT clock_timestamp(),
    CONSTRAINT uk_participations_survey_student UNIQUE (survey_id, student_id)
);

CREATE INDEX IF NOT EXISTS idx_participations_student
    ON participations (student_id, updated_at DESC);

-- 3. Individual survey attempts with server-issued TTL and ledger references
CREATE TABLE IF NOT EXISTS attempts (
    id BIGSERIAL PRIMARY KEY,
    participation_id BIGINT NOT NULL REFERENCES participations(id) ON DELETE RESTRICT,
    survey_id BIGINT NOT NULL REFERENCES surveys(id) ON DELETE RESTRICT,
    student_id BIGINT NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    sequence INT NOT NULL CHECK (sequence >= 1),
    attempt_ref VARCHAR(32) NOT NULL UNIQUE,
    state VARCHAR(24) NOT NULL CHECK (
        state IN (
            'ATT_STARTED',
            'ATT_EXPIRED',
            'ATT_ABANDONED',
            'ATT_CODE_LOCKED',
            'ATT_CANCELLED',
            'ATT_SUBMITTED'
        )
    ),
    started_at TIMESTAMP WITH TIME ZONE NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL CHECK (expires_at > started_at),
    min_duration_seconds INT NOT NULL CHECK (min_duration_seconds >= 0),
    reserved_price_vnd BIGINT NOT NULL CHECK (reserved_price_vnd > 0),
    reserved_reward_vnd BIGINT NOT NULL CHECK (reserved_reward_vnd >= 0),
    reserved_fee_vnd BIGINT NOT NULL CHECK (
        reserved_fee_vnd >= 0
        AND reserved_price_vnd = reserved_reward_vnd + reserved_fee_vnd
    ),
    start_idempotency_key VARCHAR(128),
    start_journal_id BIGINT REFERENCES ledger_journals(id) ON DELETE RESTRICT,
    release_journal_id BIGINT REFERENCES ledger_journals(id) ON DELETE RESTRICT,
    ended_at TIMESTAMP WITH TIME ZONE,
    end_reason VARCHAR(64),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT clock_timestamp(),
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT clock_timestamp(),
    CONSTRAINT uk_attempts_participation_seq UNIQUE (participation_id, sequence)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_attempts_one_started_per_participation
    ON attempts (participation_id)
    WHERE state = 'ATT_STARTED';

CREATE UNIQUE INDEX IF NOT EXISTS uk_attempts_student_start_idem
    ON attempts (student_id, survey_id, start_idempotency_key)
    WHERE start_idempotency_key IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_attempts_survey_state
    ON attempts (survey_id, state);

CREATE INDEX IF NOT EXISTS idx_attempts_student_started_at
    ON attempts (student_id, started_at DESC);

CREATE INDEX IF NOT EXISTS idx_attempts_expiring
    ON attempts (expires_at)
    WHERE state = 'ATT_STARTED';
