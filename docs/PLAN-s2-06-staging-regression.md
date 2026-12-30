# PLAN: S2-06 Sprint 2 Auth/Profile/Session Regression & Staging Verification (`s2-06-staging-regression`)

- **Status:** Approved by Owner — 2026-12-30
- **Backlog Item:** [S2-06 #22](https://github.com/Anphan0612/HCMUE_Project/issues/22) (Epic [E08 #8](https://github.com/Anphan0612/HCMUE_Project/issues/8), Sprint 2, Milestone M1, Priority P0)
- **Target Branch:** `feature/S2-06-staging-regression` (branched from `develop` @ `c86d7ea`)
- **Scope:** Strictly tests, staging verification scripts, and sanitized verification docs (5 files; zero production Java/React code, zero Flyway, zero Docker Compose/CI edits).

---

## 1. Acceptance Criteria Mapping

1. **AC 1 — Primary automated tests & real-mailbox test ledger:**
   - Adds `Sprint2AuthProfileRegressionIT` verifying end-to-end Sprint 2 flows against real PostgreSQL 16 (OTP signup → self-declared profile → research group CRUD → idle touch refresh → idle timeout expiry → hard `max_expires_at` ceiling → logout revocation → `ROLE_ADMIN_MFA_PENDING` isolation → MFA rotation → student lock/unlock revocation & audit trail).
   - Upgrades `scripts/check-environments.mjs` (`--staging-smoke`) and `scripts/verify-staging.mjs` (adding `--tailnet` support for private Tailscale Serve staging) to verify `GET /` S2-05 disclaimer/no `edu-univ.vn`, unauthenticated `401` across all Sprint 2 protected routes (`/api/users/me/profile`, `/api/groups`, `/api/admin/users`, `/api/admin/audit-logs`), and `POST /api/admin/auth/login` CSRF + invalid-credential guards.
   - Records sanitized M0 real-mailbox OTP evidence (`4***@student.hcmue.edu.vn`) and the live Sprint 2 staging re-verification checklist in `docs/SPRINT2_STAGING_VERIFICATION.md`.
2. **AC 2 — No bulk personal-document upload required for account creation:**
   - Verified in schema (`V1`–`V6`: zero document/ID-card blob tables), backend (`AuthController.verifyOtp` requires only `email` + `otpCode`; `UserProfileController` stores optional self-declared fields), and automated IT asserting brand-new student registration succeeds with `email` + `otpCode` alone and zero inferred identity fields.

---

## 2. Verification Criteria

- `node .agents/skills/verify-gates/scripts/run-gates.mjs --mode=fast` (`fe-typecheck`) -> `PASS`
- `node --check scripts/check-environments.mjs` & `node --check scripts/verify-staging.mjs` -> `PASS`
- GitHub Actions CI (`frontend`, `backend` including `Sprint2AuthProfileRegressionIT`, `infrastructure`, `images` including upgraded `--staging-smoke`) -> `PASS`
- Clean-context `pr-reviewer` verdict saved to `.agents/runs/s2-06-staging-regression/verdict.json`.
