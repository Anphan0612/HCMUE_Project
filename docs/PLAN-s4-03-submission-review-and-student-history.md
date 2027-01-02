# PLAN — S4-03: Submission Review, Reasoned Rejection & Student History

- **Issue:** `#31` (`[S4-03] Danh sách phản hồi và duyệt/từ chối có lý do; lịch sử cho SV`)
- **Epic / Sprint / Milestone:** `E04` / `S4` / `M1` (`priority:P0`)
- **Release Mode:** `SIMULATED` only (Gate B for real money remains **CLOSED**)
- **Dependency:** `S4-02` (`#30`, merged `38c49d4`)

## 1. Scope & Boundary (`S4-03` vs `S4-04`)
- `S4-03` implements:
  - Creator / verified-admin submission list with `attemptRef` cross-reference (no full external form answers stored in the platform; `secretCompletionCode` never leaked).
  - Atomic `JA` (`SUBMISSION_APPROVE`) and `JR` (`SUBMISSION_REJECT`) double-entry postings via `LedgerService` with strict idempotency and no double-approval.
  - Strict reviewer authorization: `PENDING` reviewed only by survey owner; `MANUAL_REVIEW` (`too_fast_flag`) reviewed only by an independent MFA-verified admin (conflict-of-interest blocked).
  - Student submission history (`GET /api/submissions/me`) with wallet `available` vs `pending` vs `totalEarned` breakdown and rejection reason / appeal deadline visibility.
  - Minor `S4-02` carry-over `r2-m1` fix in `SurveyDetailModal.tsx`.
- `S4-04` (`#32`) will extend multi-threaded concurrency tests, mid-transaction fault injection, pending-withdrawal blocking, and global reconciliation checks.

## 2. Database Migration (`V16__s4_03_submission_review_and_rejection_reserve.sql`)
Additive only (`V1`–`V15` untouched):
- Extend `chk_ledger_journals_event_type` with `SUBMISSION_APPROVE`, `SUBMISSION_REJECT`.
- Extend `chk_ledger_entries_account` with `rejection_reserve`.
- Add nullable columns on `submissions`: `reviewed_by`, `reviewer_role`, `rejection_reason_code`, `review_note`, `review_idempotency_key`, `review_request_fingerprint`, `decision_journal_id`, `rejection_notice_at`, `appeal_deadline_at`.
- Add CHECK constraints enforcing `REJECTED` carries reason (`>= 10` chars), `rejection_reason_code`, `rejection_notice_at`, and `appeal_deadline_at > rejection_notice_at`; `APPROVED`/`AUTO_APPROVED` carry `reviewed_at`.
- Add indexes: `uk_submissions_review_actor_idem`, `idx_submissions_student_submitted`, `idx_submissions_manual_review`.

## 3. Atomic Double-Entry Postings (`SIMULATED`, `BIGINT` VND)
- **Approve (`JA` / `SUBMISSION_APPROVE`):**
  - `DEBIT student_pending (R) + DEBIT deferred_fee (F) = CREDIT student_available (R) + CREDIT platform_revenue (F)` (0-amount legs omitted).
  - Student wallet: `pending_balance -= R`, `available_balance += R`, `total_earned += R`; `surveys.current_responses += 1`.
  - `wallet_holds.status` becomes `SETTLED` only when `remaining_vnd == 0` AND no in-flight obligations remain.
- **Reject (`JR` / `SUBMISSION_REJECT`):**
  - `DEBIT student_pending (R) + DEBIT deferred_fee (F) = CREDIT rejection_reserve (P, survey_id)`.
  - Student wallet: `pending_balance -= R`; zero change to `available_balance`, `total_earned`, `platform_revenue`, or `creator_available`.
  - `wallet_holds.status` stays `ACTIVE` and slot remains occupied during the 3-business-day appeal window (`Asia/Ho_Chi_Minh`, skipping Sat/Sun).
- Both methods call `assertSimulatedBookOnly(releaseMode)` first (Gate B fail-closed).

## 4. Lock Order, Authorization & Idempotency
- **Canonical lock order:** `surveys FOR UPDATE` -> `submissions FOR UPDATE` -> `wallets (id ASC) FOR UPDATE` -> `wallet_holds FOR UPDATE`.
- **Idempotency:** HMAC-SHA256 fingerprint with domain prefix `SUBMISSION-REVIEW-V1|`. Same key + identical action/payload replays `200 OK` with 0 new journals; same key + different payload returns `409 IDEMPOTENCY_CONFLICT`; already reviewed with another key returns `409 SUBMISSION_ALREADY_REVIEWED`.
- **Authorization:**
  - `PENDING`: survey creator only (`403` for non-owners).
  - `MANUAL_REVIEW`: independent MFA-verified admin only (`403 MANUAL_REVIEW_ADMIN_ONLY` for creator, `403 ADMIN_CONFLICT_OF_INTEREST` when admin matches `creator_id`, `student_id`, or `research_groups.owner_user_id`).

## 5. API Endpoints (`docs/API_CONTRACT.md §14`)
- `GET /api/surveys/{surveyId}/submissions` (owner or verified admin)
- `POST /api/surveys/{surveyId}/submissions/{submissionId}/approve` (owner, `PENDING` only)
- `POST /api/surveys/{surveyId}/submissions/{submissionId}/reject` (owner, `PENDING` only)
- `GET /api/admin/submissions` (verified admin)
- `POST /api/admin/submissions/{submissionId}/approve` (independent verified admin, `MANUAL_REVIEW` only)
- `POST /api/admin/submissions/{submissionId}/reject` (independent verified admin, `MANUAL_REVIEW` only)
- `GET /api/submissions/me` (authenticated student's own history + wallet balance breakdown)

## 6. Frontend UI
- `CreatorSubmissionsModal.tsx` (opened from `CreatorDashboardSection.tsx`) with `attemptRef` cross-reference, copy button, status filters, approve action, disabled state for `MANUAL_REVIEW`, and reasoned reject form.
- `StudentSubmissionHistorySection.tsx` (new `Lịch sử của tôi` tab in `SurveysPage.tsx`) with `SIMULATED` wallet cards (`available` vs `pending` vs `totalEarned`) and rejection/appeal details.
- `Kiểm duyệt phản hồi` tab in `AdminManagementPanel.tsx` for `MANUAL_REVIEW` queue.
- `SurveyDetailModal.tsx` carry-over fix `r2-m1`.

## 7. Verification Matrix
- `LedgerServiceGateBTest.java`: Gate B fail-closed assertions for `approvePendingSubmission` and `rejectPendingSubmission`.
- `SubmissionReviewPostgreSqlIT.java` (PostgreSQL 16):
  1. Owner approve (`JA`), idempotent replay, `IDEMPOTENCY_CONFLICT`, `SUBMISSION_ALREADY_REVIEWED`, non-owner `403`, student history & secret non-leakage.
  2. Owner reject (`JR`), validation (`400`), zero reward/fee, slot & `rejection_reserve` retained, 3-business-day appeal deadline (`Asia/Ho_Chi_Minh`), replay & conflict guards.
  3. Too-fast `MANUAL_REVIEW`: owner `403 MANUAL_REVIEW_ADMIN_ONLY`, conflict-of-interest `403 ADMIN_CONFLICT_OF_INTEREST`, unverified MFA `403 MFA_REQUIRED`, independent admin approve/reject, admin on `PENDING` `409 SUBMISSION_NOT_IN_MANUAL_REVIEW`.
- Local gates: `fe-typecheck`, `npm.cmd run lint`, `npm.cmd run build`; CI `-Ppostgres-it` + all 7 PR checks.
