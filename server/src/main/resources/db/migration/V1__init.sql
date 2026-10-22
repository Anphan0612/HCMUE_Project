-- =========================================================================
-- Flyway Migration V1: Initial Database Schema for HCMUE NCKH Platform
-- =========================================================================

-- 1. Users Table
CREATE TABLE IF NOT EXISTS users (
    id BIGSERIAL PRIMARY KEY,
    email VARCHAR(255) NOT NULL UNIQUE,
    full_name VARCHAR(255) NOT NULL,
    mssv VARCHAR(50),
    batch INT,
    academic_year INT,
    faculty_name VARCHAR(255),
    role VARCHAR(50) NOT NULL DEFAULT 'STUDENT',
    trust_level INT NOT NULL DEFAULT 0,
    created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_users_email ON users(email);
CREATE INDEX idx_users_mssv ON users(mssv);

-- 2. OTP Verification Table
CREATE TABLE IF NOT EXISTS otps (
    id BIGSERIAL PRIMARY KEY,
    email VARCHAR(255) NOT NULL,
    otp_hash VARCHAR(255) NOT NULL,
    attempts INT NOT NULL DEFAULT 0,
    max_attempts INT NOT NULL DEFAULT 3,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    verified BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_otps_email ON otps(email);

-- 3. Whitelist Students Table (Option C)
CREATE TABLE IF NOT EXISTS whitelist_students (
    id BIGSERIAL PRIMARY KEY,
    mssv VARCHAR(50) NOT NULL UNIQUE,
    full_name VARCHAR(255) NOT NULL,
    faculty VARCHAR(255) NOT NULL,
    major VARCHAR(255) NOT NULL,
    status VARCHAR(50) NOT NULL DEFAULT 'studying', -- studying, graduated, suspended
    academic_year INT NOT NULL DEFAULT 1,
    notes TEXT,
    created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_whitelist_mssv ON whitelist_students(mssv);

-- 4. Wallets Table (Ledger-oriented with Optimistic Lock)
CREATE TABLE IF NOT EXISTS wallets (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL UNIQUE REFERENCES users(id) ON DELETE CASCADE,
    available_balance BIGINT NOT NULL DEFAULT 0,
    pending_balance BIGINT NOT NULL DEFAULT 0,
    total_earned BIGINT NOT NULL DEFAULT 0,
    version BIGINT NOT NULL DEFAULT 0, -- Optimistic locking for concurrency
    created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
);

-- 5. Transactions Table (Immutable Financial Ledger)
CREATE TABLE IF NOT EXISTS transactions (
    id BIGSERIAL PRIMARY KEY,
    wallet_id BIGINT NOT NULL REFERENCES wallets(id) ON DELETE RESTRICT,
    type VARCHAR(50) NOT NULL, -- TOPUP, HOLD_BUDGET, REWARD, WITHDRAWAL, REFUND
    amount BIGINT NOT NULL,
    balance_after BIGINT NOT NULL,
    reference_code VARCHAR(100) NOT NULL UNIQUE,
    description TEXT,
    status VARCHAR(50) NOT NULL DEFAULT 'COMPLETED', -- PENDING, COMPLETED, FAILED
    created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_transactions_wallet_id ON transactions(wallet_id);
CREATE INDEX idx_transactions_reference ON transactions(reference_code);

-- 6. Surveys Table
CREATE TABLE IF NOT EXISTS surveys (
    id BIGSERIAL PRIMARY KEY,
    creator_id BIGINT NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    title VARCHAR(500) NOT NULL,
    description TEXT,
    external_form_url VARCHAR(1000) NOT NULL,
    duration_minutes INT NOT NULL DEFAULT 5,
    target_responses INT NOT NULL,
    current_responses INT NOT NULL DEFAULT 0,
    price_per_response BIGINT NOT NULL,   -- Giá P người đăng trả
    reward_per_response BIGINT NOT NULL,  -- Thưởng R sinh viên nhận
    total_budget BIGINT NOT NULL,
    status VARCHAR(50) NOT NULL DEFAULT 'PENDING_APPROVAL', -- PENDING_APPROVAL, ACTIVE, PAUSED, COMPLETED, CLOSED
    target_faculty VARCHAR(255),
    target_batch INT,
    secret_completion_code VARCHAR(100),
    created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_surveys_creator ON surveys(creator_id);
CREATE INDEX idx_surveys_status ON surveys(status);

-- 7. Submissions Table (1 Student = 1 Submission per Survey)
CREATE TABLE IF NOT EXISTS submissions (
    id BIGSERIAL PRIMARY KEY,
    survey_id BIGINT NOT NULL REFERENCES surveys(id) ON DELETE CASCADE,
    student_id BIGINT NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    completion_code VARCHAR(100) NOT NULL,
    duration_seconds INT NOT NULL,
    status VARCHAR(50) NOT NULL DEFAULT 'PENDING', -- PENDING, APPROVED, REJECTED, AUTO_APPROVED
    rejection_reason TEXT,
    submitted_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
    reviewed_at TIMESTAMP WITH TIME ZONE,
    CONSTRAINT uk_survey_student UNIQUE (survey_id, student_id)
);

CREATE INDEX idx_submissions_survey ON submissions(survey_id);
CREATE INDEX idx_submissions_student ON submissions(student_id);

-- Seed initial Whitelist demo records for Khoa KHGD
INSERT INTO whitelist_students (mssv, full_name, faculty, major, status, academic_year, notes)
VALUES 
    ('49.01.104.056', 'Phan Quốc An', 'Khoa Khoa học Giáo dục', 'Khoa học Giáo dục', 'studying', 3, 'Sinh viên tích cực NCKH'),
    ('48.01.104.012', 'Trần Thị Mai', 'Khoa Khoa học Giáo dục', 'Tâm lý học giáo dục', 'studying', 4, 'Khóa luận tốt nghiệp'),
    ('50.01.104.088', 'Lê Hoàng Nam', 'Khoa Khoa học Giáo dục', 'Quản lý giáo dục', 'studying', 2, 'Sinh viên năm 2'),
    ('46.01.104.005', 'Võ Minh Trí', 'Khoa Khoa học Giáo dục', 'Khoa học Giáo dục', 'graduated', 5, 'Đã tốt nghiệp 2024')
ON CONFLICT (mssv) DO NOTHING;
