# PLAN: S3-02 Immutable Double-Entry Ledger, Wallet/Hold & Audited Simulated Test Credit (`s3-02-immutable-ledger`)

- **Status:** Approved by Owner — 2026-12-31
- **Backlog Item:** [S3-02 #24](https://github.com/Anphan0612/HCMUE_Project/issues/24) (Epic [E05 #5](https://github.com/Anphan0612/HCMUE_Project/issues/5), Sprint 3, Milestone M1, Priority P0)
- **Target Branch:** `feature/S3-02-immutable-ledger` (branched from `develop` @ `155947e`)
- **Risk Tier:** Tier L (Flyway `V8`, immutable double-entry `BIGINT` VND ledger, DB triggers, concurrency locks, `ROLE_ADMIN` test-credit API + `audit_logs`, `>5` files)
- **Release Mode:** `SIMULATED` (Gate B real money remains CLOSED)

---

## 1. Acceptance Criteria Mapping

1. **Không sửa/xóa bút toán:**
   - PostgreSQL `BEFORE UPDATE OR DELETE` trigger `prevent_ledger_mutation()` on `ledger_journals`, `ledger_entries`, and `transactions` raises `LEDGER_IMMUTABLE` (`ERRCODE '55000'`).
   - All `Transaction` entity fields and `Wallet.bookCode`/`userId` are marked `updatable = false`.
2. **Sửa sai bằng bút toán bù:**
   - `POST /api/admin/ledger/journals/{journalId}/reverse` posts a mirrored `COMPENSATING_REVERSAL` journal (`DEBIT`↔`CREDIT`) linked via `reverses_journal_id` (partial unique index prevents double reversal; reversing a reversal is rejected with `409 CANNOT_REVERSE_REVERSAL`).
   - Reversals verify resulting wallet balances remain non-negative (`409 INSUFFICIENT_FUNDS_FOR_REVERSAL`) and `HOLD_BUDGET` holds are still `ACTIVE` with full `remaining_vnd` (`409 HOLD_NOT_REVERSIBLE`).
3. **Không âm số dư:**
   - DB CHECK constraints `chk_wallets_non_negative` (`available_balance >= 0 AND pending_balance >= 0 AND total_earned >= 0`) plus conditional SQL `UPDATE ... WHERE available_balance >= ?` inside `SELECT ... FOR UPDATE`.
   - Zero `float`/`Float`/`double`/`Double` across `vn.edu.hcmue.nckh.wallet.*` (reflection test enforced).
4. **Test concurrency trên PostgreSQL:**
   - `ImmutableLedgerPostgreSqlIT` tests concurrent `holdBudget` calls (`CyclicBarrier(2)`) against insufficient shared balance and concurrent `test-credit` calls sharing the same `idempotencyKey`, plus mid-transaction rollback atomicity.
5. **Cấp test chỉ ở mode mô phỏng, có kiểm soát quyền:**
   - Fail-closed guards: `app.wallet.release-mode` (default `SIMULATED`) and `app.wallet.test-credit-enabled` (default **`false`** in `LedgerService.java`, `application.yml`, `application-prod.yml`, and `docker-compose.yml`; explicitly enabled in `dev`/`staging` simulated profiles).
   - Canonical lock order: `IDEM -> REV -> wallets (id ASC) -> wallet_holds`.
   - Before Gate B (real money) opens, migrate `wallets` from `UNIQUE(user_id)` to `UNIQUE(user_id, book_code)` and revoke `TRUNCATE`/`UPDATE`/`DELETE` on ledger tables for the app DB role.
   - Self-topup endpoint `POST /api/wallet/{userId}/topup` returns `403 SELF_TOPUP_DISABLED` (after ownership check).
   - Admin test-credit endpoint `POST /api/admin/wallet/test-credit` requires `ROLE_ADMIN` with MFA + CSRF, mandatory `reason` (`3..500`), `idempotencyKey`, and records `TEST_BALANCE_GRANTED` in `audit_logs` atomically.
   - All user wallet responses use DTOs (`WalletSummaryResponse`, `WalletTransactionResponse`, `WalletHoldResponse`) without leaking admin identity or internal audit metadata.

---

## 2. Schema (`V8__s3_02_immutable_ledger.sql`)

- Leaves applied Flyway migrations `V1`–`V7` completely untouched.
- Adds `book_code` (`SIMULATED`/`REAL`) and non-negative CHECK constraints on `wallets`.
- Creates `ledger_journals`, `ledger_entries`, `wallet_holds`, and immutability triggers (`trg_ledger_journals_immutable`, `trg_ledger_entries_immutable`, `trg_transactions_immutable`).

---

## 3. Verification Criteria

- Unit tests: `LedgerServiceTest` (balanced/unbalanced/overflow/direction checks, `SIMULATED` fail-closed guards, zero-float reflection check across all wallet classes & DTOs).
- PostgreSQL 16 ITs: `ImmutableLedgerPostgreSqlIT` (DB trigger immutability, non-negative CHECK, RBAC/MFA/CSRF/self-topup disabled, idempotency replay & conflict, compensating reversals, `CyclicBarrier(2)` concurrency, rollback atomicity) + `PostgreSqlSmokeIT` (`V8` & new tables).
- Local gates (`fe-typecheck`, `npm.cmd run build`), GitHub Actions CI (`frontend`, `backend`, `infrastructure`, `images`), and independent read-only `senior-pr-reviewer` audit.
