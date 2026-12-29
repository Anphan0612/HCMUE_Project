# PLAN: S1-04 & S1-05 Staging HTTPS & Real-Mailbox OTP M0 Closure (`s1-04-05-staging-m0-closure`)

- **Status:** Approved by Owner — 2026-12-29
- **Backlog Items:** [S1-04 #12](https://github.com/Anphan0612/HCMUE_Project/issues/12) (`In Progress`), [S1-05 #13](https://github.com/Anphan0612/HCMUE_Project/issues/13) (`Review/Test`) -> closes **Milestone M0 (8/8 Sprint 1 tasks `Done`)**
- **Target Branch:** `feature/S1-04-05-staging-m0-closure` (branched from `origin/develop`)
- **Tier L Triggers:** Touches `docker-compose.staging.yml`, `.github/workflows/ci.yml`, staging environment verification scripts, HTTPS ingress/access-control template, and real-mailbox OTP verification runbook.

---

## 1. Goal & Non-Goals

### Goal
1. **Fix fail-closed staging override bug in `docker-compose.staging.yml`:**
   - Base `docker-compose.yml` sets `APP_MAIL_ALLOWLIST_ENABLED: ${APP_MAIL_ALLOWLIST_ENABLED:-false}`, which silently overrides `application-staging.yml` (`true`) if `.env.staging` omits the variable.
   - Explicitly default `APP_MAIL_ALLOWLIST_ENABLED: ${APP_MAIL_ALLOWLIST_ENABLED:-true}` and `APP_AUTH_COOKIE_SECURE: ${APP_AUTH_COOKIE_SECURE:-true}` in `docker-compose.staging.yml`, and parameterize `STAGING_WEB_PORT` (defaulting to `3100`, loopback-only `127.0.0.1`).
2. **Add staging HTTPS ingress template & automated verification (`S1-04`):**
   - Provide `deploy/cloudflare/staging-tunnel-config.example.yml` routing a private hostname strictly to `http://127.0.0.1:3100` behind Cloudflare Zero Trust Access (no tunnel UUIDs, domains, or tokens committed).
   - Extend `scripts/check-environments.mjs` with static fail-closed staging assertions and a `--staging-smoke` mode running an isolated disposable `hcmue-staging-smoke-*` stack with real `docker-compose.staging.yml` defaults.
   - Add zero-dependency `scripts/verify-staging.mjs` to verify live staging HTTPS access control (rejecting unauthenticated public `200`), optional service-token HTTPS checks, loopback app/security/CSRF checks, and optional Docker isolation checks (`--check-docker-isolation`).
   - Run `--staging-smoke` in `.github/workflows/ci.yml` inside job `images`.
   - Update `docs/ENVIRONMENTS.md` with the approved M0 Cloudflare Tunnel + Zero Trust Access runbook, real SMTP allowlist setup, and reproducible verification commands.
3. **Human-operated live staging & real-mailbox OTP verification (`S1-04` + `S1-05`):**
   - Owner starts Docker Desktop, configures ignored `.env.staging` with unique secrets and consented `@student.hcmue.edu.vn` address in `APP_MAIL_ALLOWLIST`, boots `hcmue-staging` using the reviewed commit SHA image tag, starts `cloudflared` behind Zero Trust Access, runs `verify-staging.mjs`, and completes one real OTP login flow confirming `HCMUE_SESSION` (`HttpOnly; Secure; SameSite=Lax`), `/api/auth/me` `200`, non-allowlisted `403`, and zero plaintext OTP in container logs.

### Non-Goals
- Do not start Sprint 2 tasks (`S2-04`, `S2-05`, `S2-06`) until Sprint 1 reaches `8/8 Done`.
- Do not replace remaining Survey/CMS frontend fixtures (scoped to S3 and S6).
- Do not enable real money (`Gate B` remains CLOSED; `SIMULATED` only) or deploy `prod` (`S6-07`).

---

## 2. M0 Staging Architecture

```text
Consented Tester Browser
  -> Cloudflare Zero Trust Access (HTTPS + email allowlist)
  -> Cloudflare Tunnel (cloudflared on host)
  -> http://127.0.0.1:3100 (hcmue-staging web / nginx, non-root)
  -> server:8080 (Spring Boot profile=staging, non-root, Secure cookies, mail allowlist ON)
  -> postgres:5432 (internal network only, distinct volume/user/password from hcmue-dev)
  -> External SMTP (STARTTLS, fail-closed, APP_MAIL_ALLOWLIST enforced)
```

---

## 3. Impacted Files

| File | Action | Summary |
| :--- | :--- | :--- |
| `docs/PLAN-s1-04-05-staging-m0-closure.md` | Create | Records approved Tier L plan and M0 closure boundary |
| `docker-compose.staging.yml` | Modify | Enforce staging fail-closed defaults (`APP_MAIL_ALLOWLIST_ENABLED=true`, `APP_AUTH_COOKIE_SECURE=true`) and `STAGING_WEB_PORT` (default `3100`) |
| `deploy/cloudflare/staging-tunnel-config.example.yml` | Create | Placeholder `cloudflared` ingress config targeting `http://127.0.0.1:3100` |
| `scripts/check-environments.mjs` | Modify | Assert staging fail-closed compose defaults and add `--staging-smoke` disposable stack verification |
| `scripts/verify-staging.mjs` | Create | Read-only live staging HTTPS access-gate, loopback security/CSRF, and Docker isolation verifier |
| `docs/ENVIRONMENTS.md` | Modify | Document M0 staging deployment, Cloudflare Tunnel + Zero Trust Access, SMTP allowlist, and verification steps |
| `.github/workflows/ci.yml` | Modify | Run `--staging-smoke` in job `images` |

---

## 4. Verification Criteria & Closure Gate

### Automated (Step 1 & 2 — PR Gate)
- `node --check scripts/check-environments.mjs` and `node --check scripts/verify-staging.mjs` -> `PASS`
- `node .agents/skills/verify-gates/scripts/run-gates.mjs --mode=fast` (`fe-typecheck`) -> `PASS`
- `node scripts/check-environments.mjs` -> `PASS`
- Remote GitHub Actions CI (`frontend`, `backend`, `infrastructure`, `images` including both `--smoke` and `--staging-smoke`) -> `PASS`
- Clean-context `pr-reviewer` verdict saved verbatim to `.agents/runs/s1-04-05-staging-m0-closure/verdict.json` with zero `blocker`/`major` issues.
- PR targets `develop` without auto-closing keywords (`#12` and `#13` remain open until Step 3/4 evidence is attached).

### Live Operational Evidence (Step 3 & 4 — Issue Closure Gate)
- Do **not** close `#12` (`S1-04`) or `#13` (`S1-05`) until sanitized evidence is recorded for:
  1. `node scripts/verify-staging.mjs --url=https://<staging-host> --check-docker-isolation` -> `PASS` (public unauthenticated request blocked by Access gate, loopback security/CSRF checks pass, `hcmue-staging` isolated and non-root).
  2. One real OTP login flow to a consenting `@student.hcmue.edu.vn` address listed in `APP_MAIL_ALLOWLIST` -> email received via real SMTP, `/api/auth/verify-otp` sets `HCMUE_SESSION` (`HttpOnly; Secure; SameSite=Lax`), `/api/auth/me` returns `200`, non-allowlisted address returns `403 RECIPIENT_NOT_ALLOWLISTED`, and container logs contain zero plaintext OTPs.
  3. Sanitized evidence saved under `.agents/runs/s1-m0/` (no secrets, tokens, OTP codes, or full personal email addresses) and posted to `#12` and `#13` before closing both issues as `COMPLETED` and moving them to `Done`.
