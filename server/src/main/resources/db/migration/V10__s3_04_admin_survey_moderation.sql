-- =========================================================================
-- Flyway Migration V10: S3-04 Admin Survey Moderation & Atomic Budget Hold
-- =========================================================================

-- 1. Moderation decision columns (nullable so legacy test rows remain valid)
ALTER TABLE surveys
    ADD COLUMN IF NOT EXISTS approved_at TIMESTAMP WITH TIME ZONE,
    ADD COLUMN IF NOT EXISTS approved_by BIGINT REFERENCES users(id) ON DELETE RESTRICT,
    ADD COLUMN IF NOT EXISTS approval_note VARCHAR(500),
    ADD COLUMN IF NOT EXISTS approval_idempotency_key VARCHAR(128),
    ADD COLUMN IF NOT EXISTS approval_hold_id BIGINT REFERENCES wallet_holds(id) ON DELETE RESTRICT,
    ADD COLUMN IF NOT EXISTS approval_journal_id BIGINT REFERENCES ledger_journals(id) ON DELETE RESTRICT,
    ADD COLUMN IF NOT EXISTS rejected_at TIMESTAMP WITH TIME ZONE,
    ADD COLUMN IF NOT EXISTS rejected_by BIGINT REFERENCES users(id) ON DELETE RESTRICT,
    ADD COLUMN IF NOT EXISTS rejection_reason VARCHAR(500);

-- 2. Partial unique indexes preventing duplicate holds and duplicate idempotency keys
CREATE UNIQUE INDEX IF NOT EXISTS uk_wallet_holds_active_survey
    ON wallet_holds (book_code, survey_id)
    WHERE survey_id IS NOT NULL AND status = 'ACTIVE';

CREATE UNIQUE INDEX IF NOT EXISTS uk_surveys_approval_idempotency
    ON surveys (approval_idempotency_key)
    WHERE approval_idempotency_key IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_surveys_status_submitted_at
    ON surveys (status, submitted_at ASC, id ASC);

-- 3. Consistency CHECK constraints for approval/rejection decisions
ALTER TABLE surveys
    ADD CONSTRAINT chk_surveys_approval_consistency CHECK (
        approved_at IS NULL
        OR (
            approved_by IS NOT NULL
            AND approved_by <> creator_id
            AND approval_idempotency_key IS NOT NULL
            AND approval_hold_id IS NOT NULL
            AND approval_journal_id IS NOT NULL
            AND rejected_at IS NULL
            AND status NOT IN ('DRAFT', 'PENDING_APPROVAL', 'REJECTED')
        )
    ),
    ADD CONSTRAINT chk_surveys_rejection_consistency CHECK (
        rejected_at IS NULL
        OR (
            status = 'REJECTED'
            AND rejected_by IS NOT NULL
            AND rejected_by <> creator_id
            AND rejection_reason IS NOT NULL
            AND char_length(btrim(rejection_reason)) >= 10
            AND approved_at IS NULL
        )
    ),
    ADD CONSTRAINT chk_surveys_rejected_has_reason CHECK (
        status <> 'REJECTED'
        OR (
            rejected_at IS NOT NULL
            AND rejected_by IS NOT NULL
            AND rejected_by <> creator_id
            AND rejection_reason IS NOT NULL
            AND char_length(btrim(rejection_reason)) >= 10
        )
    );

-- 4. DB-level immutability trigger on moderation decision fields
CREATE OR REPLACE FUNCTION prevent_survey_moderation_mutation()
RETURNS TRIGGER AS $$
BEGIN
    IF OLD.approved_at IS NOT NULL AND (
        NEW.status IN ('DRAFT', 'PENDING_APPROVAL', 'REJECTED')
        OR NEW.approved_at IS DISTINCT FROM OLD.approved_at
        OR NEW.approved_by IS DISTINCT FROM OLD.approved_by
        OR NEW.approval_note IS DISTINCT FROM OLD.approval_note
        OR NEW.approval_hold_id IS DISTINCT FROM OLD.approval_hold_id
        OR NEW.approval_journal_id IS DISTINCT FROM OLD.approval_journal_id
        OR NEW.approval_idempotency_key IS DISTINCT FROM OLD.approval_idempotency_key
        OR NEW.rejected_at IS DISTINCT FROM OLD.rejected_at
        OR NEW.rejected_by IS DISTINCT FROM OLD.rejected_by
        OR NEW.rejection_reason IS DISTINCT FROM OLD.rejection_reason
    ) THEN
        RAISE EXCEPTION 'SURVEY_MODERATION_IMMUTABLE: approval decision cannot be modified once recorded'
            USING ERRCODE = '55000';
    END IF;

    IF OLD.rejected_at IS NOT NULL AND (
        NEW.status IS DISTINCT FROM OLD.status
        OR NEW.approved_at IS DISTINCT FROM OLD.approved_at
        OR NEW.approved_by IS DISTINCT FROM OLD.approved_by
        OR NEW.approval_hold_id IS DISTINCT FROM OLD.approval_hold_id
        OR NEW.approval_journal_id IS DISTINCT FROM OLD.approval_journal_id
        OR NEW.approval_idempotency_key IS DISTINCT FROM OLD.approval_idempotency_key
        OR NEW.rejected_at IS DISTINCT FROM OLD.rejected_at
        OR NEW.rejected_by IS DISTINCT FROM OLD.rejected_by
        OR NEW.rejection_reason IS DISTINCT FROM OLD.rejection_reason
    ) THEN
        RAISE EXCEPTION 'SURVEY_MODERATION_IMMUTABLE: rejection decision is terminal and cannot be modified'
            USING ERRCODE = '55000';
    END IF;

    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_surveys_immutable_moderation_decision ON surveys;
CREATE TRIGGER trg_surveys_immutable_moderation_decision
    BEFORE UPDATE ON surveys
    FOR EACH ROW EXECUTE FUNCTION prevent_survey_moderation_mutation();
