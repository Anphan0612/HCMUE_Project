# PLAN — S4-04: Atomic Settlement Hardening, Separated Pending Buckets & Ledger Reconciliation

- **Issue:** `#32` (`[S4-04] Settlement nguyên tử: phân bổ ngân sách P, ghi thưởng R và phần nền tảng P−R; số dư pending/available`)
- **Epic / Sprint / Milestone:** `E05` / `S4` / `M1` (`priority:P0`)
- **Release Mode:** `SIMULATED` only (Gate B for real money remains **CLOSED**)
- **Dependencies:** `S4-03` (`#31`, merged `3570616`), `S3-02` (`#24`)

## 1. Scope
- Add DB-level uniqueness preventing double-approval, double-rejection, or approve+reject on the same `submission_id` (`V17`).
- Map concurrent unique-index collisions (`uk_submissions_review_actor_idem`, `uk_ledger_journals_submission_final_decision`) to deterministic `409` responses (`IDEMPOTENCY_CONFLICT` / `SUBMISSION_ALREADY_REVIEWED`).
- Enforce Gate B fail-closed guard in `LedgerService.requestWithdrawal` (`assertSimulatedBookOnly(releaseMode)` instead of constant `BOOK_SIMULATED`).
- Separate `wallets.pending_balance` into ledger-derived buckets: `studentPendingRewardVnd` (`student_pending`), `studentWithdrawingVnd` (`student_withdrawing`), `creatorSurveyEscrowVnd` (`survey_free + attempt_reserved`).
- Expose read-only reconciliation endpoint `GET /api/admin/ledger/reconciliation` for MFA-verified admins and render a reconciliation summary card inside `AdminManagementPanel.tsx` (`Ví test & Sổ cái` tab).
- Bundle `S4-03` Round 2 non-blocking polish (`r2-m01..r2-m05`).
- Add comprehensive PostgreSQL 16 ITs (`SettlementConcurrencyAndIntegrityPostgreSqlIT.java`) covering mid-transaction fault rollback, multi-threaded races, pending-cannot-be-withdrawn invariant, dual-role buckets, and full ledger reconciliation.

## 2. Database Migration (`V17__s4_04_settlement_uniqueness_and_reconciliation.sql`)
Additive only (`V1`–`V16` untouched):
- Nullable `submission_id BIGINT REFERENCES submissions(id) ON DELETE RESTRICT` on `ledger_journals`.
- Partial unique index `uk_ledger_journals_submission_final_decision` on `(submission_id) WHERE submission_id IS NOT NULL AND event_type IN ('SUBMISSION_APPROVE', 'SUBMISSION_REJECT')`.
- Lookup index `idx_ledger_journals_submission_id`.
- `submission_id` is written strictly on `INSERT` (never updated) to respect `trg_ledger_journals_immutable`.

## 3. Ledger Buckets, Withdrawal Guard & Reconciliation (`SIMULATED`, `BIGINT` VND)
- `LedgerService.computeWalletPendingBreakdown(long userId)` (`@Transactional(readOnly = true)`): pure `SELECT` over `ledger_entries` + `ledger_journals` (`book_code = 'SIMULATED'`).
- `LedgerService.requestWithdrawal`: checks `assertSimulatedBookOnly(releaseMode)` first; blocks withdrawals when `available_balance < amountVnd` (pending rewards never withdrawable).
- `LedgerService.reconcileSimulatedLedger()` (`@Transactional(readOnly = true)`): checks `totalDebitVnd == totalCreditVnd`, `unbalancedJournalCount == 0`, `SUM(wallets.available_balance) == net(creator_available + student_available)`, `SUM(wallets.pending_balance) == net(survey_free + attempt_reserved + student_pending + student_withdrawing)`, and `SUM(wallet_holds.remaining_vnd WHERE status='ACTIVE') == net(survey_free)`.

## 4. API & Frontend Updates
- `GET /api/admin/ledger/reconciliation` (`ROLE_ADMIN` + MFA).
- Additive fields `studentPendingRewardVnd`, `studentWithdrawingVnd`, `creatorSurveyEscrowVnd` on `WalletSummaryResponse` and `StudentSubmissionHistoryResponse`.
- `AdminManagementPanel.tsx`: reconciliation summary card in `Ví test & Sổ cái`.
- `StudentSubmissionHistorySection.tsx`: separated pending reward vs withdrawal vs creator escrow labels (`r2-m04`).
- `CreatorSubmissionsModal.tsx` & `AdminManualSubmissionsTab.tsx`: `reqSeqRef`/`mountedRef` guards after `await` (`r2-m02`), Unicode code-point validation + page clamping (`r2-m03`).

## 5. Verification Matrix
- `LedgerServiceGateBTest`: verifies `requestWithdrawal` fails closed outside `SIMULATED`.
- `SettlementConcurrencyAndIntegrityPostgreSqlIT` (PG16):
  1. Mid-transaction fault injection (`@MockitoSpyBean AuditLogService`) rolls back submission, survey counter, wallet, and ledger atomically; retry with same `idempotencyKey` succeeds once.
  2. Multi-threaded races: 6-way approve, approve vs reject, 4-way same-key replay, cross-survey same-key race (`r2-m01` -> `409 IDEMPOTENCY_CONFLICT`, zero `500`), concurrent approve + startAttempt (zero deadlock).
  3. Dual-role pending reward (`30,000 VND`) blocked from withdrawal (`400 INSUFFICIENT_BALANCE`) until approved; separated buckets match ledger; post-approval withdrawal succeeds (`200 OK`).
  4. Regression guards (`r2-m05`): cross-survey IDOR (`404`), `search > 200` (`400`), backslash escape, overdue `ATT_STARTED` keeping `wallet_holds.status = 'ACTIVE'`, `research_groups.owner_user_id` conflict (`403 ADMIN_CONFLICT_OF_INTEREST`).
- Local gates: `fe-typecheck`, `npm.cmd run lint`, `npm.cmd run build`; CI `-Ppostgres-it` + all 7 PR checks.
