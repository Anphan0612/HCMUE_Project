-- =========================================================================
-- Flyway Migration V11: S3-05 Survey Discovery & Creator Dashboard Indexes
-- =========================================================================

-- 1. Partial index for paginated active survey catalog ordered by newest approval
CREATE INDEX IF NOT EXISTS idx_surveys_active_catalog
    ON surveys (approved_at DESC NULLS LAST, created_at DESC, id DESC)
    WHERE status = 'ACTIVE';

-- 2. Partial index for active survey filtering by year, tier, duration, and reward
CREATE INDEX IF NOT EXISTS idx_surveys_active_targeting
    ON surveys (target_academic_year, pricing_tier, duration_minutes, reward_per_response DESC)
    WHERE status = 'ACTIVE';

-- 3. Composite index for creator dashboard filtering by status and recency
CREATE INDEX IF NOT EXISTS idx_surveys_creator_status_updated
    ON surveys (creator_id, status, updated_at DESC, id DESC);
