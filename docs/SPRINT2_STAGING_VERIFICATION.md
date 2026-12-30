# Sprint 2 Regression & Staging Verification Ledger — S2-06 (#22)

- **Backlog Item:** [S2-06 #22](https://github.com/Anphan0612/HCMUE_Project/issues/22) (Epic E08 #8, Milestone M1)
- **Sprint 2 Scope:** `S2-01` (#17), `S2-02` (#18), `S2-03` (#19), `S2-04` (#20), `S2-05` (#21), `S2-06` (#22)
- **Release Mode:** `simulated` (Gate B real money remains CLOSED)
- **Sanitization:** Zero secrets, passwords, tokens, plaintext OTPs, or full personal email addresses are recorded in this document.

---

## 1. Automated Regression Suite (PostgreSQL 16 + CI)

All automated backend integration tests execute against real PostgreSQL 16.13 via `mvn --batch-mode --no-transfer-progress verify -Ppostgres-it` in GitHub Actions CI, using strictly `@example.invalid` identities:

| Suite | Sprint Item | Coverage |
|---|---|---|
| `OtpFlowPostgreSqlIT` | S2-01 | Tiered rate limits, partial unique index, atomic single-use OTP consumption, fail-closed SMTP, uniform `400 OTP_VERIFICATION_FAILED` |
| `SessionLifecyclePostgreSqlIT` | S2-02 | HttpOnly/SameSite/Path cookie, HMAC-only DB storage, CSRF (`X-XSRF-TOKEN`), logout revocation, fixation rotation, lock revocation, Zero-IDOR |
| `ProfileAndGroupPostgreSqlIT` | S2-03 | Concurrent `getOrCreateStudentUser` against DB `UNIQUE`, zero email-pattern inference, self-declared profile, owner-only `/api/groups` CRUD |
| `AdminRbacMfaPostgreSqlIT` | S2-04 | Dedicated admin login, RFC 6238 TOTP MFA, replay/lockout expiry reset, per-IP throttling, single-use recovery code concurrency, `ROLE_ADMIN_MFA_PENDING` isolation, `SurveyResponse` DTO redaction, LIKE escaping, audit logs |
| `Sprint2AuthProfileRegressionIT` | S2-06 | End-to-end OTP signup (zero document upload) → profile spoof guard → group lifecycle; DB-clock idle touch refresh, idle expiry, hard `max_expires_at` ceiling, logout revocation; pending-admin MFA isolation → enrollment rotation → student lock/unlock revocation & audit trail |
| `scripts/check-environments.mjs --staging-smoke` | S2-06 | Isolated `hcmue-staging-smoke-*` stack: non-root, fail-closed env, `Secure; SameSite=Lax` CSRF cookie, `GET /` S2-05 disclaimer/no `edu-univ.vn`, unauthenticated `401` on all Sprint 2 protected routes, admin login CSRF & `401 INVALID_ADMIN_CREDENTIALS`, private management paths `404` |

---

## 2. Zero Bulk Personal-Document Upload Verification (S2-06 AC 2)

- **Flyway schema (`V1`–`V6`):** No table or column stores uploaded ID cards, student cards, transcripts, or document blobs for account registration.
- **Registration API (`AuthController.verifyOtp`):** Accepts only `email` and `otpCode` (optional `fullName`). No `multipart/form-data` upload endpoint exists in auth/profile modules.
- **Profile API (`UserProfileController`):** All academic fields (`mssv`, `majorName`, `facultyName`, `academicYear`, `advisorName`) are optional, user-supplied, and flagged `profileSelfDeclared = true`.
- **Automated assertion:** `Sprint2AuthProfileRegressionIT.studentOtpSignupRequiresNoDocumentUploadAndCompletesProfileAndGroupLifecycle` registers a new student using strictly `email` + `otpCode` and asserts `role == "STUDENT"`, `profileSelfDeclared == true`, `mssv == null`, `facultyName == null`, and `token == null`.

---

## 3. Real-Mailbox OTP Evidence & Live Staging Checklist

### Carried-Forward M0 Real-Mailbox Evidence (`2026-12-29`, PR #62 / `3b662fe`)
- **Stack:** `hcmue-staging` (PostgreSQL 16.13 internal, non-root `server` UID 100 & `web` UID 101 bound strictly to `127.0.0.1:3100`).
- **HTTPS Access:** Tailscale Serve (`tailnet only`, no public Funnel).
- **Fail-closed Env:** `SPRING_PROFILES_ACTIVE=staging`, `APP_MAIL_ALLOWLIST_ENABLED=true`, `APP_AUTH_COOKIE_SECURE=true`.
- **Mailbox Dispatch (Sanitized):** `Dispatched OTP email via SMTP to 4***@student.hcmue.edu.vn`; real OTP received, verified, `HCMUE_SESSION` cookie carried `HttpOnly; Secure; SameSite=Lax`, session survived page reload, zero plaintext OTP codes in server logs.

### Live Sprint 2 Staging Re-Verification Checklist (run once Docker Desktop is started)
Replace `<commit-sha>` with the merged `develop` commit SHA and `<tailscale-host>` with your private Tailscale Serve hostname:

```powershell
# 1. Build & start isolated hcmue-staging stack
docker build -t hcmue-server:<commit-sha> ./server
docker build -t hcmue-web:<commit-sha> .
# Update IMAGE_TAG=<commit-sha> in ignored .env.staging, then:
docker compose --env-file .env.staging -f docker-compose.yml -f docker-compose.staging.yml up -d --no-build --wait

# 2. Run automated Sprint 2 staging verification (Tailscale Serve mode)
node scripts/verify-staging.mjs --url=https://<tailscale-host> --tailnet --check-docker-isolation
```

*(For Cloudflare Tunnel + Zero Trust Access staging, omit `--tailnet` so the script enforces that unauthenticated `/healthz` is blocked with `302`/`303`/`401`/`403`.)*

Manual 5-minute sign-off checklist before closing Sprint 2 (`S2-01`..`S2-06` → `Done`):
- [ ] Unauthenticated visitor sees personal-project non-official disclaimer on `Header`, `HomePage`, `Footer`, and `ContactPage`.
- [ ] Dev harness button (`Test Xác Thực SV`) is absent in `hcmue-staging`.
- [ ] Keyboard walkthrough (`Tab`, skip link, `Ctrl+K` `QuickSearchModal` `Escape`, mobile menu `390×844` `Escape`).
- [ ] Clicking survey participation/creation while logged out opens Student OTP Login modal.
- [ ] Real consented `@student.hcmue.edu.vn` OTP login succeeds, persists across F5, saves self-declared profile + creates/deletes a research group, and logs out cleanly (cookie cleared, `/api/auth/me` returns `401`).
- [ ] `docker compose -p hcmue-staging logs server --tail 100` contains zero plaintext OTPs, passwords, TOTP secrets, or recovery codes.
