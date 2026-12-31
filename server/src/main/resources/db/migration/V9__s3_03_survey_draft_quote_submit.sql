-- =========================================================================
-- Flyway Migration V9: S3-03 Survey Draft, Quote Confirmation & Submit
-- =========================================================================

-- 1. Add draft lifecycle, consent, targeting, deadline, and confirmation columns
--    (kept nullable so legacy raw SQL fixtures remain compatible)
ALTER TABLE surveys
    ADD COLUMN IF NOT EXISTS research_group_id BIGINT REFERENCES research_groups(id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS research_purpose TEXT,
    ADD COLUMN IF NOT EXISTS consent_text TEXT,
    ADD COLUMN IF NOT EXISTS target_major VARCHAR(255),
    ADD COLUMN IF NOT EXISTS target_academic_year INT,
    ADD COLUMN IF NOT EXISTS deadline_at TIMESTAMP WITH TIME ZONE,
    ADD COLUMN IF NOT EXISTS submitted_at TIMESTAMP WITH TIME ZONE,
    ADD COLUMN IF NOT EXISTS quote_confirmed_at TIMESTAMP WITH TIME ZONE,
    ADD COLUMN IF NOT EXISTS quote_confirmed_budget_vnd BIGINT,
    ADD COLUMN IF NOT EXISTS cancelled_at TIMESTAMP WITH TIME ZONE;

-- 2. Default status is strictly DRAFT (never auto-publish on creation)
ALTER TABLE surveys
    ALTER COLUMN status SET DEFAULT 'DRAFT';

-- 3. Enforce lifecycle, targeting, pricing bounds, and HTTPS-only external form URL
ALTER TABLE surveys
    ADD CONSTRAINT chk_surveys_status CHECK (
        status IN (
            'DRAFT',
            'PENDING_APPROVAL',
            'ACTIVE',
            'PAUSED',
            'COMPLETED',
            'CLOSED',
            'REJECTED',
            'CANCELLED'
        )
    ),
    ADD CONSTRAINT chk_surveys_target_academic_year CHECK (
        target_academic_year IS NULL OR target_academic_year BETWEEN 1 AND 6
    ),
    ADD CONSTRAINT chk_surveys_target_batch CHECK (
        target_batch IS NULL OR target_batch BETWEEN 1 AND 99
    ),
    ADD CONSTRAINT chk_surveys_duration_range CHECK (
        duration_minutes >= 1 AND duration_minutes <= 20
    ),
    ADD CONSTRAINT chk_surveys_target_responses_range CHECK (
        target_responses >= 10 AND target_responses <= 100000
    ),
    ADD CONSTRAINT chk_surveys_external_form_https CHECK (
        external_form_url ~* '^https://'
    ),
    ADD CONSTRAINT chk_surveys_quote_confirmed_budget CHECK (
        quote_confirmed_budget_vnd IS NULL OR quote_confirmed_budget_vnd >= 0
    ),
    ADD CONSTRAINT chk_surveys_quote_confirmed_matches_budget CHECK (
        quote_confirmed_budget_vnd IS NULL OR quote_confirmed_budget_vnd = total_budget
    );

-- 4. Indexes for creator dashboard and research group lookups
CREATE INDEX IF NOT EXISTS idx_surveys_creator_updated
    ON surveys (creator_id, updated_at DESC, id DESC);

CREATE INDEX IF NOT EXISTS idx_surveys_research_group
    ON surveys (research_group_id);

-- 5. DB-level immutability trigger:
--    - creator_id is always immutable.
--    - status cannot revert back to DRAFT after leaving DRAFT or being submitted (blocks 2-step bypass).
--    - pricing snapshot, sizing, form URL, purpose/consent, and confirmation metadata are strictly
--      immutable once the survey leaves DRAFT or has submitted_at set.
CREATE OR REPLACE FUNCTION prevent_survey_pricing_mutation_after_draft()
RETURNS TRIGGER AS $$
BEGIN
    IF NEW.creator_id IS DISTINCT FROM OLD.creator_id THEN
        RAISE EXCEPTION 'SURVEY_PRICING_IMMUTABLE: survey creator_id is immutable'
            USING ERRCODE = '55000';
    END IF;

    IF (OLD.status <> 'DRAFT' OR OLD.submitted_at IS NOT NULL) THEN
        IF NEW.status = 'DRAFT' THEN
            RAISE EXCEPTION 'SURVEY_PRICING_IMMUTABLE: cannot revert survey status back to DRAFT'
                USING ERRCODE = '55000';
        END IF;

        IF (
            NEW.price_per_response IS DISTINCT FROM OLD.price_per_response
            OR NEW.reward_per_response IS DISTINCT FROM OLD.reward_per_response
            OR NEW.platform_fee_per_response IS DISTINCT FROM OLD.platform_fee_per_response
            OR NEW.total_budget IS DISTINCT FROM OLD.total_budget
            OR NEW.pricing_config_id IS DISTINCT FROM OLD.pricing_config_id
            OR NEW.pricing_config_version IS DISTINCT FROM OLD.pricing_config_version
            OR NEW.pricing_tier IS DISTINCT FROM OLD.pricing_tier
            OR NEW.reward_rate_bps_snapshot IS DISTINCT FROM OLD.reward_rate_bps_snapshot
            OR NEW.pricing_snapshot_at IS DISTINCT FROM OLD.pricing_snapshot_at
            OR NEW.duration_minutes IS DISTINCT FROM OLD.duration_minutes
            OR NEW.target_responses IS DISTINCT FROM OLD.target_responses
            OR NEW.external_form_url IS DISTINCT FROM OLD.external_form_url
            OR NEW.research_purpose IS DISTINCT FROM OLD.research_purpose
            OR NEW.consent_text IS DISTINCT FROM OLD.consent_text
            OR NEW.submitted_at IS DISTINCT FROM OLD.submitted_at
            OR NEW.quote_confirmed_at IS DISTINCT FROM OLD.quote_confirmed_at
            OR NEW.quote_confirmed_budget_vnd IS DISTINCT FROM OLD.quote_confirmed_budget_vnd
        ) THEN
            RAISE EXCEPTION 'SURVEY_PRICING_IMMUTABLE: survey snapshot and terms cannot be modified after leaving DRAFT'
                USING ERRCODE = '55000';
        END IF;
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_surveys_immutable_pricing_after_draft ON surveys;
CREATE TRIGGER trg_surveys_immutable_pricing_after_draft
    BEFORE UPDATE ON surveys
    FOR EACH ROW EXECUTE FUNCTION prevent_survey_pricing_mutation_after_draft();
