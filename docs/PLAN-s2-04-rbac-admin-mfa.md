# PLAN: S2-04 RBAC, Dedicated Admin Provisioning, Mandatory MFA/TOTP, Safe Recovery & Account Lock Audit (`s2-04-rbac-admin-mfa`)

- **Status:** Approved by Owner — 2026-12-29
- **Backlog Item:** [S2-04 #20](https://github.com/Anphan0612/HCMUE_Project/issues/20) (Epic [E02 #2](https://github.com/Anphan0612/HCMUE_Project/issues/2), Sprint 2, Milestone M1, Priority P0)
- **Target Branch:** `feature/S2-04-rbac-admin-mfa` (branched from `origin/develop`)
- **Tier L Triggers:** Adds forward Flyway migration `V6__s2_04_rbac_admin_mfa_audit.sql`, modifies `SecurityConfig`, `SessionAuthFilter`, `SessionService`, `AuthController`, adds RBAC, RFC 6238 TOTP MFA, recovery codes, and append-only audit logging. High-risk diff requiring cross-family review before merge.

---

## 1. Goal & Acceptance Criteria Mapping

1. **Zero Student Self-Elevation (Dedicated Admin Provisioning):**
   - Student OTP flow (`/api/auth/send-otp`, `/api/auth/verify-otp`) always provisions `role = 'STUDENT'` and rejects `ADMIN` accounts with `403 ADMIN_LOGIN_REQUIRED` so admins cannot bypass password + MFA.
   - `PUT /api/users/me/profile` never accepts `role`, `accountStatus`, `trustLevel`, or `email`.
   - Admin accounts are provisioned strictly via server-side environment bootstrap (`APP_ADMIN_BOOTSTRAP_EMAIL`, `APP_ADMIN_BOOTSTRAP_PASSWORD` >= 12 chars hashed with `BCryptPasswordEncoder`, disabled/fail-closed when blank) — never hardcoded in SQL or source code, never via public self-signup.
2. **Mandatory Admin MFA/TOTP & Safe Single-Use Recovery:**
   - `POST /api/admin/auth/login` verifies credentials with constant-time dummy BCrypt comparison on unknown emails, persists failed attempts via `REQUIRES_NEW` (`5` failures / 15m -> `429 ADMIN_LOGIN_RATE_LIMITED`), rotates any existing session, and issues an `HttpOnly` cookie session with `mfa_verified_at = NULL` -> `ROLE_ADMIN_MFA_PENDING`.
   - All `/api/admin/**` business routes require `ROLE_ADMIN` (`mfa_verified_at IS NOT NULL`): students receive `403 ACCESS_DENIED`; `ADMIN_MFA_PENDING` sessions receive `403 MFA_REQUIRED`.
   - Pure JDK 21 RFC 6238 TOTP (`HmacSHA1`, 30s period, 6 digits, ±1 step window, RFC 4648 Base32) with AES-256-GCM encrypted secret at rest, atomic `last_used_time_step < :step` replay protection, and `REQUIRES_NEW` brute-force lockout (`5` failures / 15m -> `429 MFA_LOCKED`).
   - 8 single-use CSPRNG recovery codes (`XXXX-XXXX`), stored solely as server-keyed `HMAC-SHA256` hashes, returned once on enrollment/regeneration, atomically consumed (`WHERE used_at IS NULL`), never logged or written to disk.
   - Session rotation upon MFA confirmation, TOTP verification, or recovery consumption (`ROTATED_ON_MFA`) to prevent session fixation across privilege elevation.
3. **Immediate Session Revocation on Lock & Append-Only Audit Trail:**
   - `POST /api/admin/users/{userId}/lock` (reason required) blocks self-lock (`400 CANNOT_LOCK_SELF`) and locking other admins (`403 CANNOT_LOCK_ADMIN`), atomically marks `LOCKED`, revokes all active `auth_sessions`, and appends an `ACCOUNT_LOCKED` entry to `audit_logs`.
   - `POST /api/admin/users/{userId}/unlock` (reason required) unlocks and appends `ACCOUNT_UNLOCKED`.
   - `GET /api/admin/users` and `GET /api/admin/audit-logs` return bounded paginated explicit DTOs (`size <= 100`).
4. **Zero IDOR / Cross-User Data Access Guardrails:**
   - Restrict `GET /api/surveys/{id}` so non-`ACTIVE` surveys are visible only to their creator or an MFA-verified `ADMIN`.
   - Full PostgreSQL 16 IT negative tests covering student -> admin routes, MFA-pending -> admin routes, and cross-user wallet/group/survey access.

---

## 2. Database Schema (`V6__s2_04_rbac_admin_mfa_audit.sql`)

- `ALTER TABLE auth_sessions ADD COLUMN IF NOT EXISTS mfa_verified_at TIMESTAMP WITH TIME ZONE;`
- `admin_credentials` (`user_id`, `password_hash`, `failed_login_attempts`, `login_locked_until`, `updated_at`)
- `admin_mfa_secrets` (`user_id`, `secret_ciphertext`, `enrolled_at`, `last_used_time_step`, `failed_attempts`, `locked_until`, `updated_at`)
- `admin_recovery_codes` (`id`, `user_id`, `code_hash`, `created_at`, `used_at`, unique `(user_id, code_hash)`)
- `audit_logs` (`id`, `action`, `actor_user_id`, `target_user_id`, `reason`, `client_ip`, `metadata_json`, `created_at`)

---

## 3. Verification Criteria

- `node .agents/skills/verify-gates/scripts/run-gates.mjs --mode=fast` (`fe-typecheck`) -> `PASS`
- `npm.cmd run build` -> `PASS`
- `node scripts/check-environments.mjs` -> `PASS`
- `docker compose -p hcmue-e01-ci -f docker-compose.test.yml up --abort-on-container-exit --exit-code-from tests` -> `PASS` (all unit tests including `TotpCryptoServiceTest` & `AdminLogSafetyTest`, plus PostgreSQL 16 ITs including `AdminRbacMfaPostgreSqlIT`)
- Remote GitHub Actions CI (`frontend`, `backend`, `infrastructure`, `images`) -> `PASS`
- Clean-context review + cross-family review sign-off before owner merges PR.

---

## 4. Round 2 Hardening Notes (`attack-the-premise`, 2026-12-30)

- **Survey DTO redaction:** `GET /api/surveys`, `GET /api/surveys/{id}`, and `POST /api/surveys` all return `SurveyResponse`, and `Survey.secretCompletionCode` is annotated `@JsonIgnore` as defense-in-depth.
- **Strict `ROLE_ADMIN_MFA_PENDING` boundary:** Pending admin sessions are restricted exclusively to `GET /api/auth/me`, `POST /api/auth/logout`, `GET /api/auth/csrf`, and `/api/admin/mfa/{setup,confirm,verify,recover}`; all other routes return `403 MFA_REQUIRED`.
- **Atomic MFA + session rotation:** `AdminMfaService` executes MFA state transitions and `SessionService.rotateSession(...)` in a single `@Transactional` boundary (cookie emitted only post-commit). Success updates include `locked_until IS NULL OR locked_until <= clock_timestamp()` without `FOR UPDATE` (avoids deadlock with `REQUIRES_NEW` failure increments).
- **Brute-force & IP throttling:** Failure counters reset to `1` once lockout expires; `POST /api/admin/auth/login` enforces PostgreSQL per-IP rate limiting (`20/15m` via `otp_rate_limit_events`, skipping unauthenticated `audit_logs` writes when throttled) and uniform dummy BCrypt timing on locked accounts.
- **Bootstrap & key separation:** `TotpCryptoService` requires non-null `userId` AAD; `AdminBootstrapRunner` rejects whitespace-only passwords and requires dedicated `APP_MFA_*` keys in `staging`/`prod` whenever bootstrap is configured OR admin rows already exist in PostgreSQL (while allowing admin-free staging smoke boots).
- **Frontend state & test coverage:** Fixed `AdminAuthModal` `recovery-display` reset, `AdminManagementPanel` selective 401 handling + `session-expired` cleanup in `App.tsx`, full-path `AdminLogSafetyTest`, new `AdminBootstrapRunnerTest`, deterministic TOTP replay IT, and IT coverage for `GET /api/surveys`, `ROLE_ADMIN_MFA_PENDING`, `CANNOT_LOCK_ADMIN`, LIKE escaping, lockout expiry reset, CSRF, and IP throttling.
