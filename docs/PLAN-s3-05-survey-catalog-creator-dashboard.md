# Plan: S3-05 Survey Catalog (Filter, Pagination, Eligibility) & Basic Creator Dashboard (`#27`)

- **Issue:** [#27](https://github.com/Anphan0612/HCMUE_Project/issues/27) (Sprint 3, Epic E03 `#3`, Milestone M1)
- **Branch:** `feature/S3-05-survey-catalog-creator-dashboard` (base: `develop` @ `744b80f6`)
- **Tier:** L (Flyway `V11` indexes, new catalog/dashboard APIs, hardened submit guards, >5 FE/BE files)
- **Release Mode:** `SIMULATED` (Gate B real money remains CLOSED)
- **Dependencies:** `S3-04` (`#26`, merged in PR `#70`)

## Acceptance Criteria
1. Only `ACTIVE` surveys appear in the student catalog and accept participation.
2. API enforces strict role/ownership authorization (authenticated full session only; cross-creator IDOR blocked with `403 ACCESS_DENIED`).
3. Reward (`VND`), duration, deadline, remaining slots, and target major/year criteria are displayed clearly; `secretCompletionCode` and creator email are never exposed to non-owners.
4. Cross-creator access tests verify Zero-IDOR across catalog, detail, creator dashboard, creator survey detail, and `/mine`.

## Migration (`V11__s3_05_survey_discovery_indexes.sql`)
- `idx_surveys_active_catalog` (partial index `WHERE status = 'ACTIVE'`)
- `idx_surveys_active_targeting` (partial index `WHERE status = 'ACTIVE'`)
- `idx_surveys_creator_status_updated` (composite index `(creator_id, status, updated_at DESC, id DESC)`)

## Backend (`server/src/main/java/vn/edu/hcmue/nckh/survey/`)
- `SurveyEligibilityEvaluator` & `SurveyEligibilityResult` (Unicode NFC + trim/collapse/case-fold matching against self-declared `User` profile; deterministic `participationBlockReason` priority).
- `SurveyDiscoveryService`:
  - `GET /api/surveys/catalog` — paginated (`size <= 50`), `ACTIVE` only, filters (`search`, `faculty`, `major`, `academicYear`, `pricingTier`, `maxDurationMinutes`, `minRewardVnd`, `eligibleOnly`, `sort`).
  - `GET /api/surveys/{id}` — backward-compatible enriched `SurveyResponse` (redacts `secretCompletionCode` for non-owners/non-verified-admins; non-`ACTIVE` returns `403 ACCESS_DENIED`).
  - `GET /api/surveys/creator/dashboard` — strictly owner-scoped summary KPIs, `SIMULATED` wallet/hold balances, and paginated survey list with hold metadata.
  - `GET /api/surveys/creator/surveys/{id}` — strictly owner-only operational detail (`403 ACCESS_DENIED` for any other user, even `ADMIN` or when `ACTIVE`).
  - `GET /api/surveys/mine` — optional `?creatorId` checked via `PrincipalAssertions.requireSameUser`.
- `SurveyService.submitSurveyResponse` — locks row `FOR UPDATE`, enforces `ACTIVE`, not own survey, not expired, remaining slots > 0, and profile eligibility.

## Frontend (`src/`)
- `src/services/survey/surveyApi.ts` — typed catalog/detail/dashboard clients.
- `src/components/SurveyDetailModal.tsx` — native `<dialog>` detail modal for `'catalog'` and `'creator'` modes.
- `src/components/CreatorDashboardSection.tsx` — KPI cards, status filter, search, pagination, and owner actions.
- `src/pages/SurveysPage.tsx` — authenticated 2-tab workspace (`Khảo sát đang mở` / `Dashboard người đăng`) preserving guest demo view (`S2-05`).

## Verification Plan
- Unit test: `SurveyEligibilityEvaluatorTest`.
- PostgreSQL 16 IT: `SurveyCatalogAndCreatorDashboardPostgreSqlIT` (runtime `UUID.randomUUID()` test credentials; no hardcoded passwords).
- Local gates: `fe-typecheck`, `npm.cmd run build`.
- Remote checks: GitHub Actions CI 4/4 + `gh pr checks` (incl. `GitGuardian Security Checks` & `Vercel`) + independent read-only `senior-pr-reviewer` (`Model: "pro"`).
