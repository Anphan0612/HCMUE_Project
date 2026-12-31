-- =========================================================================
-- Flyway Migration V8: S3-02 Immutable Double-Entry Ledger & Wallet Holds
-- =========================================================================

-- 1. Isolate wallet book code (SIMULATED vs REAL) and enforce non-negative balances
ALTER TABLE wallets
    ADD COLUMN IF NOT EXISTS book_code VARCHAR(16) NOT NULL DEFAULT 'SIMULATED';

ALTER TABLE wallets
    ADD CONSTRAINT chk_wallets_book_code CHECK (book_code IN ('SIMULATED', 'REAL')),
    ADD CONSTRAINT chk_wallets_non_negative CHECK (
        available_balance >= 0
        AND pending_balance >= 0
        AND total_earned >= 0
    );

-- 2. Immutable Double-Entry Journal Header
CREATE TABLE IF NOT EXISTS ledger_journals (
    id BIGSERIAL PRIMARY KEY,
    book_code VARCHAR(16) NOT NULL DEFAULT 'SIMULATED',
    currency_code VARCHAR(3) NOT NULL DEFAULT 'VND',
    event_type VARCHAR(48) NOT NULL,
    reference_code VARCHAR(100) NOT NULL UNIQUE,
    idempotency_key VARCHAR(128),
    request_fingerprint VARCHAR(64),
    reverses_journal_id BIGINT REFERENCES ledger_journals(id) ON DELETE RESTRICT,
    actor_user_id BIGINT REFERENCES users(id) ON DELETE RESTRICT,
    description VARCHAR(500),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT clock_timestamp(),
    CONSTRAINT chk_ledger_journals_book CHECK (book_code IN ('SIMULATED', 'REAL')),
    CONSTRAINT chk_ledger_journals_currency CHECK (currency_code = 'VND'),
    CONSTRAINT chk_ledger_journals_event_type CHECK (
        event_type IN (
            'TEST_CREDIT',
            'HOLD_BUDGET',
            'RELEASE_HOLD',
            'REWARD',
            'WITHDRAWAL_REQUEST',
            'COMPENSATING_REVERSAL'
        )
    ),
    CONSTRAINT chk_ledger_journals_reversal_link CHECK (
        (event_type = 'COMPENSATING_REVERSAL' AND reverses_journal_id IS NOT NULL)
        OR (event_type <> 'COMPENSATING_REVERSAL' AND reverses_journal_id IS NULL)
    ),
    CONSTRAINT chk_ledger_journals_no_self_reversal CHECK (
        reverses_journal_id IS NULL OR reverses_journal_id <> id
    )
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_ledger_journals_book_idempotency
    ON ledger_journals (book_code, idempotency_key)
    WHERE idempotency_key IS NOT NULL;

CREATE UNIQUE INDEX IF NOT EXISTS uk_ledger_journals_single_reversal
    ON ledger_journals (reverses_journal_id)
    WHERE reverses_journal_id IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_ledger_journals_created_at
    ON ledger_journals (created_at DESC, id DESC);

CREATE INDEX IF NOT EXISTS idx_ledger_journals_event_type
    ON ledger_journals (event_type, created_at DESC);

-- 3. Immutable Double-Entry Journal Lines (positive integer VND only)
CREATE TABLE IF NOT EXISTS ledger_entries (
    id BIGSERIAL PRIMARY KEY,
    journal_id BIGINT NOT NULL REFERENCES ledger_journals(id) ON DELETE RESTRICT,
    wallet_id BIGINT REFERENCES wallets(id) ON DELETE RESTRICT,
    account_code VARCHAR(64) NOT NULL,
    direction VARCHAR(8) NOT NULL,
    amount_vnd BIGINT NOT NULL,
    balance_after_vnd BIGINT,
    survey_id BIGINT REFERENCES surveys(id) ON DELETE RESTRICT,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT clock_timestamp(),
    CONSTRAINT chk_ledger_entries_account CHECK (
        account_code IN (
            'mock_cash_source',
            'creator_available',
            'survey_free',
            'student_available',
            'student_pending',
            'student_withdrawing',
            'platform_revenue'
        )
    ),
    CONSTRAINT chk_ledger_entries_direction CHECK (direction IN ('DEBIT', 'CREDIT')),
    CONSTRAINT chk_ledger_entries_amount_positive CHECK (amount_vnd > 0),
    CONSTRAINT chk_ledger_entries_balance_after CHECK (balance_after_vnd IS NULL OR balance_after_vnd >= 0)
);

CREATE INDEX IF NOT EXISTS idx_ledger_entries_journal
    ON ledger_entries (journal_id);

CREATE INDEX IF NOT EXISTS idx_ledger_entries_wallet
    ON ledger_entries (wallet_id, created_at DESC, id DESC);

-- 4. Survey Budget Holds (tracks held VND per survey/journal for S3-04+)
CREATE TABLE IF NOT EXISTS wallet_holds (
    id BIGSERIAL PRIMARY KEY,
    book_code VARCHAR(16) NOT NULL DEFAULT 'SIMULATED',
    wallet_id BIGINT NOT NULL REFERENCES wallets(id) ON DELETE RESTRICT,
    survey_id BIGINT REFERENCES surveys(id) ON DELETE RESTRICT,
    journal_id BIGINT NOT NULL UNIQUE REFERENCES ledger_journals(id) ON DELETE RESTRICT,
    release_journal_id BIGINT REFERENCES ledger_journals(id) ON DELETE RESTRICT,
    reference_code VARCHAR(100) NOT NULL UNIQUE,
    idempotency_key VARCHAR(128),
    amount_vnd BIGINT NOT NULL,
    remaining_vnd BIGINT NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT clock_timestamp(),
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT clock_timestamp(),
    CONSTRAINT chk_wallet_holds_book CHECK (book_code IN ('SIMULATED', 'REAL')),
    CONSTRAINT chk_wallet_holds_amounts CHECK (amount_vnd > 0 AND remaining_vnd >= 0 AND remaining_vnd <= amount_vnd),
    CONSTRAINT chk_wallet_holds_status CHECK (status IN ('ACTIVE', 'RELEASED', 'SETTLED'))
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_wallet_holds_book_idempotency
    ON wallet_holds (book_code, idempotency_key)
    WHERE idempotency_key IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_wallet_holds_wallet_status
    ON wallet_holds (wallet_id, status, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_wallet_holds_survey
    ON wallet_holds (survey_id);

-- 5. Unconditional DB-level immutability triggers on ledger tables & transactions
CREATE OR REPLACE FUNCTION prevent_ledger_mutation()
RETURNS TRIGGER AS $$
BEGIN
    RAISE EXCEPTION 'LEDGER_IMMUTABLE: % records cannot be updated or deleted; post a compensating journal entry instead', TG_TABLE_NAME
        USING ERRCODE = '55000';
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_ledger_journals_immutable ON ledger_journals;
CREATE TRIGGER trg_ledger_journals_immutable
    BEFORE UPDATE OR DELETE ON ledger_journals
    FOR EACH ROW EXECUTE FUNCTION prevent_ledger_mutation();

DROP TRIGGER IF EXISTS trg_ledger_entries_immutable ON ledger_entries;
CREATE TRIGGER trg_ledger_entries_immutable
    BEFORE UPDATE OR DELETE ON ledger_entries
    FOR EACH ROW EXECUTE FUNCTION prevent_ledger_mutation();

DROP TRIGGER IF EXISTS trg_transactions_immutable ON transactions;
CREATE TRIGGER trg_transactions_immutable
    BEFORE UPDATE OR DELETE ON transactions
    FOR EACH ROW EXECUTE FUNCTION prevent_ledger_mutation();
