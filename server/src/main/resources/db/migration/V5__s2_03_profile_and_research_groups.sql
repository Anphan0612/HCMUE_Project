-- =========================================================================
-- Flyway Migration V5: S2-03 Self-Declared Student Profile & Research Groups
-- =========================================================================

UPDATE users
SET email = LOWER(BTRIM(email))
WHERE email <> LOWER(BTRIM(email));

ALTER TABLE users
    ADD COLUMN IF NOT EXISTS major_name VARCHAR(255),
    ADD COLUMN IF NOT EXISTS advisor_name VARCHAR(255),
    ADD COLUMN IF NOT EXISTS profile_self_declared BOOLEAN NOT NULL DEFAULT TRUE;

CREATE UNIQUE INDEX IF NOT EXISTS uq_users_email_lower ON users (LOWER(email));

CREATE TABLE IF NOT EXISTS research_groups (
    id BIGSERIAL PRIMARY KEY,
    owner_user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    name VARCHAR(200) NOT NULL,
    major_name VARCHAR(255),
    academic_year INT CHECK (academic_year IS NULL OR (academic_year >= 1 AND academic_year <= 6)),
    advisor_name VARCHAR(255),
    description VARCHAR(1000),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_research_groups_owner_user_id ON research_groups(owner_user_id);
