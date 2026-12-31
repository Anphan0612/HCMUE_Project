-- =========================================================================
-- Flyway Migration V7: S3-01 Pricing Engine & Immutable Survey Snapshots
-- =========================================================================

-- 1. Append-only versioned pricing configuration (integer VND + basis points)
CREATE TABLE IF NOT EXISTS pricing_configs (
    id BIGSERIAL PRIMARY KEY,
    version INT NOT NULL UNIQUE,
    is_active BOOLEAN NOT NULL DEFAULT FALSE,
    currency_code VARCHAR(3) NOT NULL DEFAULT 'VND',
    tier_s_max_minutes INT NOT NULL DEFAULT 5,
    tier_m_max_minutes INT NOT NULL DEFAULT 10,
    tier_l_max_minutes INT NOT NULL DEFAULT 20,
    price_s_vnd BIGINT NOT NULL,
    price_m_vnd BIGINT NOT NULL,
    price_l_vnd BIGINT NOT NULL,
    reward_rate_bps INT NOT NULL,
    rounding_mode VARCHAR(32) NOT NULL DEFAULT 'HALF_UP_1_VND',
    change_reason VARCHAR(500) NOT NULL,
    created_by BIGINT REFERENCES users(id) ON DELETE SET NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT clock_timestamp(),
    CONSTRAINT chk_pricing_configs_version CHECK (version >= 1),
    CONSTRAINT chk_pricing_configs_currency CHECK (currency_code = 'VND'),
    CONSTRAINT chk_pricing_configs_tiers CHECK (
        tier_s_max_minutes >= 1
        AND tier_s_max_minutes < tier_m_max_minutes
        AND tier_m_max_minutes < tier_l_max_minutes
        AND tier_l_max_minutes <= 20
    ),
    CONSTRAINT chk_pricing_configs_prices CHECK (
        price_s_vnd > 0
        AND price_m_vnd > 0
        AND price_l_vnd > 0
        AND price_s_vnd <= price_m_vnd
        AND price_m_vnd <= price_l_vnd
    ),
    CONSTRAINT chk_pricing_configs_reward_bps CHECK (reward_rate_bps BETWEEN 0 AND 10000),
    CONSTRAINT chk_pricing_configs_rounding CHECK (rounding_mode = 'HALF_UP_1_VND')
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_pricing_configs_single_active
    ON pricing_configs (is_active)
    WHERE is_active = TRUE;

CREATE INDEX IF NOT EXISTS idx_pricing_configs_version_desc
    ON pricing_configs (version DESC);

INSERT INTO pricing_configs (
    version, is_active, currency_code,
    tier_s_max_minutes, tier_m_max_minutes, tier_l_max_minutes,
    price_s_vnd, price_m_vnd, price_l_vnd,
    reward_rate_bps, rounding_mode, change_reason, created_by
)
VALUES (
    1, TRUE, 'VND',
    5, 10, 20,
    5000, 10000, 20000,
    6000, 'HALF_UP_1_VND',
    'Initial PRD 5.2 pricing baseline (S/M/L, 60% reward ratio)',
    NULL
)
ON CONFLICT (version) DO NOTHING;

-- 2. Immutable pricing snapshot columns on surveys
ALTER TABLE surveys
    ADD COLUMN IF NOT EXISTS pricing_config_id BIGINT REFERENCES pricing_configs(id) ON DELETE RESTRICT,
    ADD COLUMN IF NOT EXISTS pricing_config_version INT,
    ADD COLUMN IF NOT EXISTS pricing_tier VARCHAR(8),
    ADD COLUMN IF NOT EXISTS reward_rate_bps_snapshot INT,
    ADD COLUMN IF NOT EXISTS platform_fee_per_response BIGINT,
    ADD COLUMN IF NOT EXISTS pricing_snapshot_at TIMESTAMP WITH TIME ZONE;

CREATE INDEX IF NOT EXISTS idx_surveys_pricing_config
    ON surveys (pricing_config_id);

UPDATE surveys
SET platform_fee_per_response = COALESCE(
        platform_fee_per_response,
        GREATEST(price_per_response - reward_per_response, 0)
    ),
    pricing_tier = COALESCE(
        pricing_tier,
        CASE
            WHEN duration_minutes <= 5 THEN 'S'
            WHEN duration_minutes <= 10 THEN 'M'
            ELSE 'L'
        END
    ),
    pricing_snapshot_at = COALESCE(pricing_snapshot_at, created_at)
WHERE platform_fee_per_response IS NULL
   OR pricing_tier IS NULL
   OR pricing_snapshot_at IS NULL;

ALTER TABLE surveys
    ADD CONSTRAINT chk_surveys_pricing_invariants CHECK (
        price_per_response >= 0
        AND reward_per_response >= 0
        AND price_per_response >= reward_per_response
        AND total_budget >= 0
        AND (
            platform_fee_per_response IS NULL
            OR (
                platform_fee_per_response >= 0
                AND price_per_response = reward_per_response + platform_fee_per_response
            )
        )
    ),
    ADD CONSTRAINT chk_surveys_pricing_tier CHECK (
        pricing_tier IS NULL OR pricing_tier IN ('S', 'M', 'L')
    ),
    ADD CONSTRAINT chk_surveys_reward_rate_bps CHECK (
        reward_rate_bps_snapshot IS NULL OR reward_rate_bps_snapshot BETWEEN 0 AND 10000
    );
