# Plan: S3-03 Survey Draft, Quote Confirmation & Submit-for-Approval (`#25`)

- **Issue:** [#25](https://github.com/Anphan0612/HCMUE_Project/issues/25) (Sprint 3, Epic E03 `#3`, Milestone M1)
- **Branch:** `feature/S3-03-survey-draft-quote-submit` (base: `develop`)
- **Tier:** L (Flyway `V9` migration, survey lifecycle state change, >5 FE/BE files)
- **Release Mode:** `SIMULATED` (Gate B real money remains CLOSED)
- **Dependencies:** `S2-03` (`#19`, merged), `S3-01` (`#23`, merged), `S3-02` (`#24`, merged)

## Acceptance Criteria
1. Unified FE/BE validation (`ExternalFormUrlValidator` + `SurveyValidationRules` <-> `surveyValidation.ts`).
2. Owner-only editing (`403 ACCESS_DENIED` for any non-creator, including `ADMIN`).
3. Required budget amount to hold displayed explicitly before confirmation; stale quote confirmation returns `409 QUOTE_CHANGED`.
4. Creating or submitting a survey NEVER auto-publishes (`DRAFT` -> `PENDING_APPROVAL`) and NEVER deducts/holds wallet balance (`J0`; atomic hold + `ACTIVE` belongs to `S3-04`).

## Schema (`V9__s3_03_survey_draft_quote_submit.sql`)
- Add nullable columns to `surveys`: `research_group_id`, `research_purpose`, `consent_text`, `target_major`, `target_academic_year`, `deadline_at`, `submitted_at`, `quote_confirmed_at`, `quote_confirmed_budget_vnd`, `cancelled_at`.
- Set `surveys.status` default to `'DRAFT'`.
- Constraints: `chk_surveys_status`, `chk_surveys_target_academic_year`, `chk_surveys_duration_range` (`1..20`), `chk_surveys_target_responses_range` (`10..100000`), `chk_surveys_external_form_https` (`~* '^https://'`), `chk_surveys_quote_confirmed_budget`.
- Indexes: `idx_surveys_creator_updated`, `idx_surveys_research_group`.
- Trigger `trg_surveys_immutable_pricing_after_draft` (`BEFORE UPDATE`): blocks mutation of pricing snapshot columns + `duration_minutes` + `target_responses` once `OLD.status <> 'DRAFT'` (`SURVEY_PRICING_IMMUTABLE`, `ERRCODE = '55000'`).

## Backend API (`server/src/main/java/vn/edu/hcmue/nckh/survey/`)
- `GET /api/surveys` — `ACTIVE` only; draft/pending never auto-published.
- `GET /api/surveys/mine` — authenticated caller's surveys across statuses (includes `secretCompletionCode`).
- `GET /api/surveys/{id}` — unchanged visibility (`ACTIVE`, creator, or MFA-verified `ADMIN`).
- `POST /api/surveys` — creates `DRAFT` (`J0`, no wallet hold), validates optional `researchGroupId` ownership, validates HTTPS external form URL, computes active quote snapshot, CSPRNG 12-char Base32 `secretCompletionCode` if omitted, audits `SURVEY_DRAFT_CREATED` (no secret code logged).
- `PUT /api/surveys/{id}` — locked `FOR UPDATE`, owner-only (`403 ACCESS_DENIED`), `DRAFT`-only (`409 SURVEY_NOT_EDITABLE`), re-quotes active pricing, audits `SURVEY_DRAFT_UPDATED`.
- `POST /api/surveys/{id}/submit-for-approval` — locked `FOR UPDATE`, owner-only, `DRAFT`-only (`409 SURVEY_NOT_DRAFT`), requires `researchPurpose` (`20..2000`), `consentText` (`20..2000`), valid HTTPS URL, future `deadlineAt` if set, `consentDisclaimerConfirmed = true`, and matching `{ confirmedPricingConfigVersion, confirmedTotalBudgetVnd }` (`409 QUOTE_CHANGED` if stale); transitions `DRAFT -> PENDING_APPROVAL` (`J0`), audits `SURVEY_SUBMITTED_FOR_APPROVAL`.
- `POST /api/surveys/{id}/cancel` — locked `FOR UPDATE`, owner-only, allowed from `DRAFT` or `PENDING_APPROVAL` (`409 SURVEY_CANNOT_BE_CANCELLED`), transitions to `CANCELLED`, audits `SURVEY_CANCELLED`.

## Frontend (`src/`)
- `src/services/survey/surveyValidation.ts` — mirrors `SurveyValidationRules` & `ExternalFormUrlValidator` + `BigInt` `HALF_UP_1_VND` quote preview.
- `src/services/survey/surveyApi.ts` — typed API client with CSRF and `credentials: 'same-origin'`.
- `src/components/SurveyDraftModal.tsx` — native `<dialog>` create/edit/confirm-submit modal with live server quote + wallet balance (`SIMULATED`) + `409 QUOTE_CHANGED` re-confirmation flow.
- `src/pages/SurveysPage.tsx` — **"Khảo sát của tôi (Bản nháp & Chờ duyệt)"** section wired to backend API; demo survey list preserved below until `S3-05`/`S4-01`.

## Verification Plan
- Unit tests: `ExternalFormUrlValidatorTest`, `SurveyValidationRulesTest`.
- PostgreSQL 16 ITs: `SurveyDraftQuoteSubmitPostgreSqlIT` + updated `PricingEnginePostgreSqlIT`.
- Gates: `node .agents/skills/verify-gates/scripts/run-gates.mjs --mode=fast`, `npm.cmd run build`, GitHub Actions CI (`frontend`, `backend`, `infrastructure`, `images`) 4/4 PASS, independent read-only `senior-pr-reviewer` (`Model: "pro"`).
