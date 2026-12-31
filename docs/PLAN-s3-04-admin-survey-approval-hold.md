# Plan: S3-04 Admin Survey Approval/Rejection & Atomic Budget Hold (`#26`)

- **Issue:** [#26](https://github.com/Anphan0612/HCMUE_Project/issues/26) (Sprint 3, Epic E03 `#3`, Milestone M1)
- **Branch:** `feature/S3-04-admin-survey-approval-hold` (base: `develop`)
- **Tier:** L (Flyway `V10`, atomic ledger hold + survey state transition, >5 FE/BE files)
- **Release Mode:** `SIMULATED` (Gate B real money remains CLOSED)
- **Dependencies:** `S3-02` (`#24`, merged), `S3-03` (`#25`, merged)

## Acceptance Criteria
1. Insufficient creator funds cannot transition survey to `ACTIVE` (`400 INSUFFICIENT_FUNDS`; stays `PENDING_APPROVAL`, detached `SURVEY_APPROVAL_FAILED` audit).
2. Duplicate or concurrent approval never holds budget twice (idempotent replay returns existing hold/journal; different key or race returns `409 SURVEY_NOT_PENDING_APPROVAL`; DB partial unique index `uk_wallet_holds_active_survey`).
3. Any failure after hold rolls back wallet, hold, journal, and status cleanly in the same transaction.
4. Rejection requires mandatory reason (`10..500` chars) and never touches wallet (`J0`).
5. Every approve/reject/failure operation records an immutable audit log entry (never containing `secretCompletionCode`).

## Migration (`V10__s3_04_admin_survey_moderation.sql`)
- Nullable moderation columns on `surveys`: `approved_at`, `approved_by`, `approval_note`, `approval_idempotency_key`, `approval_hold_id`, `approval_journal_id`, `rejected_at`, `rejected_by`, `rejection_reason`.
- Partial unique indexes: `uk_wallet_holds_active_survey` and `uk_surveys_approval_idempotency`.
- Consistency `CHECK` constraints + `trg_surveys_immutable_moderation_decision` (`BEFORE UPDATE`, SQLSTATE `55000`).

## Backend API
- `GET /api/admin/surveys` — MFA-verified `ADMIN` queue with creator wallet balance, known-provider/punycode flags, redacts `secretCompletionCode`.
- `POST /api/admin/surveys/{id}/approve` — conflict-of-interest check (`403 CANNOT_MODERATE_OWN_SURVEY`), deadline check (`409 SURVEY_DEADLINE_PASSED`), atomic `holdBudgetForSurveyApproval` + `ACTIVE` + `SURVEY_APPROVED` audit; detached `SURVEY_APPROVAL_FAILED` on rollback.
- `POST /api/admin/surveys/{id}/reject` — conflict-of-interest check, mandatory reason `10..500`, `REJECTED` (`J0`) + `SURVEY_REJECTED` audit.

## Frontend
- `AdminManagementPanel.tsx`: **"Duyệt khảo sát"** tab with status filter, balance check, provider/punycode warning, stable idempotency key per survey, conflict-of-interest guard, mandatory reject reason.
- `SurveysPage.tsx`: show `rejectionReason` on `REJECTED` cards & active hold badge on `ACTIVE` cards + S3-03 minor `R2-N2`.
- `SurveyDraftModal.tsx`: S3-03 minors `R2-N1` & `R2-N4`.

## Verification
- `AdminSurveyModerationPostgreSqlIT` covering all 5 ACs, concurrency, rollback via `@MockitoSpyBean AuditLogService`, conflict-of-interest, deadline expiry, RBAC/CSRF, and `V10` trigger.
- `fe-typecheck`, `npm.cmd run build`, GitHub Actions CI 4/4 PASS, independent read-only `senior-pr-reviewer` (`Model: "pro"`).
