# PLAN — S4-01: Participation, Attempt & TTL Slot Reservation

- **Issue:** [#29](https://github.com/Anphan0612/HCMUE_Project/issues/29) (`S4-01`, Epic `E04`, Sprint `S4`, Milestone `M1`)
- **Branch:** `feature/S4-01-participation-attempt-slot-reservation` (base `develop` @ `d685675f5c60da0f1bf1f815f5bd8007caac342c`)
- **Release Mode:** `SIMULATED` only (**Gate B real money remains CLOSED**)
- **Risk Tier:** **L** (Flyway `V13`, immutable ledger extension, concurrency/advisory locks, quota enforcement)

## 1. Objective
Enable students to start a survey attempt using authoritative server DB time (`clock_timestamp()`), verify self-declared profile eligibility, reserve one slot and `P` VND atomically with TTL expiry, enforce anti-hoarding quotas, and prevent duplicate valid attempts for the same survey.

## 2. Database Migration (`V13__s4_01_participations_and_attempts.sql`)
Additive migration only (`V1`–`V12` untouched):
- Extend `ledger_journals.event_type` CHECK to include `ATTEMPT_RESERVE`, `ATTEMPT_RELEASE`.
- Extend `ledger_entries.account_code` CHECK to include `attempt_reserved`.
- Create `participations` (`UNIQUE(survey_id, student_id)`, code-attempt counters & lock fields ready for `S4-02`).
- Create `attempts` (`UNIQUE(participation_id, sequence)`, partial unique index `WHERE state = 'ATT_STARTED'`, partial unique index on `(student_id, survey_id, start_idempotency_key)`, `attempt_ref` CSPRNG `ATT-<12 chars>`, server `started_at`/`expires_at`/`min_duration_seconds`, snapshot `P/R/F`, journal FK references).

## 3. Ledger Double-Entry Postings (`SIMULATED` Book)
- `START` (`ATTEMPT_RESERVE`): `DEBIT survey_free P` / `CREDIT attempt_reserved P`; `wallet_holds.remaining_vnd -= P` (status remains `ACTIVE` even at `0` so expired/abandoned attempts can return funds cleanly). `wallets.pending_balance` unchanged.
- `EXPIRE` / `ABANDON` (`ATTEMPT_RELEASE`): `DEBIT attempt_reserved P` / `CREDIT survey_free P`; `wallet_holds.remaining_vnd += P` (restoring `SETTLED -> ACTIVE` if applicable). `wallets.pending_balance` unchanged.

## 4. Server-Side Policy & Anti-Hoarding Invariants
All timestamps use PostgreSQL `clock_timestamp()` truncated to `ChronoUnit.MICROS` after acquiring row locks:
- **TTL:** `expires_at = min(opNow + max(2 * duration_minutes, 15m), survey.deadline_at)`; reject with `409 SURVEY_DEADLINE_TOO_CLOSE` if `<= 60s` remains (`> 60s` required).
- **Concurrent cap:** max **2** active `ATT_STARTED` attempts per student platform-wide (`409 MAX_CONCURRENT_ATTEMPTS_REACHED`).
- **Daily cap:** max **10** starts per student per calendar day in `Asia/Ho_Chi_Minh` (`429 DAILY_PARTICIPATION_LIMIT_REACHED`).
- **Per-survey 24h retry cap:** max **3** starts per `(student, survey)` per rolling 24h (`429 SURVEY_RETRY_LIMIT_REACHED`).
- **No counter reset:** expiry and abandon never decrement daily or 24h counters.
- **Capacity:** `occupied = current_responses + active_attempts < target_responses` and `wallet_holds.remaining_vnd >= P`.
- **Zero-IDOR & self-dealing:** blocks survey creator and research group owner (`403 CREATOR_CANNOT_PARTICIPATE`), blocks `ALREADY_SUBMITTED` (`409`), enforces `SurveyEligibilityEvaluator`.
- **Canonical lock DAG:** `advisory_lock(student_quota)` -> `surveys (FOR UPDATE)` -> `participations (FOR UPDATE)` -> `attempts (FOR UPDATE)` -> `wallets (id ASC)` -> `wallet_holds (FOR UPDATE)`.
- **Release paths:** explicit `POST /abandon`, inline expiry on reads/starts (`REQUIRES_NEW` via `AttemptExpiryService` outside outer survey locks), and `AttemptExpiryScheduler` (`fixedDelay`, batch `50`).
- **Backward compatibility:** existing `S3-05`/`S3-06` `/submit` ITs continue passing while factoring active attempts into `remainingSlots`.

## 5. API Endpoints (`docs/API_CONTRACT.md` §12)
- `POST /api/surveys/{id}/attempts/start`
- `GET /api/surveys/{id}/attempts/active` (returns non-null `ActiveAttemptLookupResponse` wrapper for `parseJsonEnvelope` compatibility)
- `POST /api/surveys/{id}/attempts/{attemptId}/abandon`
- `GET /api/participations/me`

## 6. Frontend UX
- `src/services/survey/surveyApi.ts`: typed client methods for all 4 endpoints.
- `src/components/SurveyDetailModal.tsx`: live available slots (`target - current - active`), Start/Reserve CTA with idempotency key, copyable `attemptRef`, server-synced display countdown with disclaimer, external form link, and Abandon CTA.

## 7. Verification Matrix
- `SurveyParticipationAttemptPostgreSqlIT` (PostgreSQL 16):
  1. 5-thread `CyclicBarrier` race for 2 slots -> exactly 2 `200 OK`, 3 `409 SURVEY_FULL`, balanced ledger.
  2. Idempotent replay, duplicate `ACTIVE_ATTEMPT_ALREADY_EXISTS`, owner/eligibility/unknown-field/IDOR guards, abandon restore without quota reset, 24h retry cap (`429`), `ALREADY_SUBMITTED`, `PARTICIPATION_CODE_LOCKED`.
  3. Concurrent cap (`409`), inline & batch TTL expiry (idempotent, no double release), Vietnam calendar day cap (`429`), `SURVEY_DEADLINE_TOO_CLOSE`, guest `401`, `pendingAdmin` `403 MFA_REQUIRED`, global `SUM(DEBIT) == SUM(CREDIT)`, zero secret leaks in `audit_logs`.
- Gates: `fe-typecheck`, `npm.cmd run lint`, `npm.cmd run build`, **7/7 GitHub PR checks PASS**, Senior Staff PR Review `APPROVE` + Vietnamese PR comment.
