# PLAN — S4-02: External Form Completion Code Submission & Creator Guidance

- **Issue:** [#30](https://github.com/Anphan0612/HCMUE_Project/issues/30) (`S4-02`, Epic `E04`, Sprint `S4`, Milestone `M1`)
- **Branch:** `feature/S4-02-external-form-code-submit-guidance` (base `develop` @ `607c1165ab6aa89fd9166583f9ffa233874db87a`)
- **Release Mode:** `SIMULATED` only (**Gate B real money remains CLOSED**)
- **Risk Tier:** **L** (Flyway `V14`, ledger `JP` posting `deferred_fee`/`student_pending`, rollback-proof code-attempt budget, HMAC idempotency fingerprint, secret redaction)

## 1. Objective
Enable students holding a valid `ATT_STARTED` attempt to open the external survey form, enter the end-of-form completion code (explicitly distinguished from the 6-digit email login OTP), and submit atomically into `PENDING` (or `MANUAL_REVIEW` when `TOO_FAST < 50%`). Provide creators with structured external-form, `attemptRef` reconciliation, and Attention Check guidance.

## 2. Database Migration (`V14__s4_02_attempt_submission_and_pending_escrow.sql`)
Additive only (`V1`–`V13` untouched):
- Extend `ledger_journals.event_type` with `'ATTEMPT_SUBMIT'`.
- Extend `ledger_entries.account_code` with `'deferred_fee'`.
- Extend `submissions` with nullable attempt-backed columns (`participation_id`, `attempt_id`, `attempt_ref`, `submit_idempotency_key`, `submit_request_fingerprint`, `submit_journal_id`, `too_fast_flag`, `auto_approve_due_at`, `reserved_price_vnd`, `reserved_reward_vnd`, `reserved_fee_vnd`), status/amount CHECKs, partial unique indexes, and operational indexes for `S4-03`/`S4-05`.

## 3. Double-Entry Ledger Posting (`JP` / `ATTEMPT_SUBMIT`)
- `DEBIT attempt_reserved(creatorWallet) P = CREDIT student_pending(studentWallet) R + CREDIT deferred_fee(null) F`
- `creator.pending_balance -= P`, `student.pending_balance += R` (`available_balance` and `total_earned` untouched until approval in `S4-03`/`S4-04`/`S4-05`).
- `wallet_holds.remaining_vnd` stays unchanged (already decremented on `ATT_STARTED`); `wallet_holds.status` remains `ACTIVE` while `remaining_vnd > 0 || hasMoreInFlightObligations`.
- Fail-closed Gate B check (`assertSimulatedBookOnly(releaseMode)`).

## 4. Attempt Submission Invariants (`POST /api/surveys/{id}/attempts/{attemptId}/submit`)
- Accepts only caller's `ATT_STARTED` attempt with `expires_at > opNow` (`clock_timestamp()`, `ChronoUnit.MICROS`) on an `ACTIVE` or `PAUSED` survey (`PAUSED` allows live attempts to finish within TTL).
- Idempotency: `idempotencyKey` + keyed HMAC-SHA256 fingerprint (`surveyId|attemptId|upperCode`). Exact replay returns existing submission without burning tries; mismatch returns `409 IDEMPOTENCY_CONFLICT`.
- Format pre-check (`^[A-Za-z0-9_-]{6,100}$`): rejects `400 INVALID_CODE_FORMAT` with **0** tries burned.
- Persistent 5-try budget: wrong code increments `code_attempts_used` and `failed_code_attempts` and commits cleanly (no rollback on HTTP error). 5th wrong try transitions `ATT_CODE_LOCKED`, sets `participations.code_locked = TRUE`, releases `attempt_reserved -> survey_free` (`wallet_holds.remaining_vnd += P`), and returns `403 PARTICIPATION_CODE_LOCKED`.
- Server elapsed duration: `elapsedSeconds < min_duration_seconds` -> `MANUAL_REVIEW` (`too_fast_flag = TRUE`, `auto_approve_due_at = NULL`); otherwise `PENDING` (`auto_approve_due_at = opNow + 72h`).
- Zero secret leakage: stores `'[VERIFIED]'` in `submissions.completion_code`; never exposes `secretCompletionCode` in HTTP responses or `audit_logs`.
- Occupied-slot invariant: counts live `ATT_STARTED` attempts plus `submissions` in `('PENDING', 'MANUAL_REVIEW', 'REJECTED', 'DISPUTED')`.

## 5. Frontend UX
- `src/components/ExternalFormGuidanceCard.tsx`: reusable creator checklist covering no-email-collection, `attemptRef` Q1 reconciliation, Attention Check sample, end-of-form code vs login OTP distinction, and external-form data-recall limits.
- `src/components/SurveyDraftModal.tsx` & `src/components/SurveyDetailModal.tsx` (`creator`): embed guidance card and clarify completion-code label.
- `src/components/SurveyDetailModal.tsx` (`catalog`): 3-step active-attempt submit flow with explicit OTP distinction, completion code input, stable idempotency key, remaining-tries error feedback, and `PENDING` / `MANUAL_REVIEW` confirmation card.

## 6. Verification
- `SurveyAttemptSubmissionPostgreSqlIT` (PostgreSQL 16): valid `PENDING` + `JP` ledger + idempotent replay + `IDEMPOTENCY_CONFLICT` + occupied-slot accounting + secret redaction; `TOO_FAST` -> `MANUAL_REVIEW` + `PAUSED` survey active-attempt submit; format pre-check + persistent 4-wrong/5th-right vs 5th-wrong `ATT_CODE_LOCKED` + hold release + negative auth/MFA/CSRF/IDOR/expired/abandoned guards.
- `LedgerServiceGateBTest`: verifies `moveAttemptReserveToStudentPending` fails closed (`403 SIMULATED_MODE_REQUIRED`) in `REAL` mode.
- Local `fe-typecheck`, `npm.cmd run lint`, `npm.cmd run build`, **7/7 GitHub PR checks PASS**, Senior Staff PR Review `APPROVE` + Vietnamese PR comment.
