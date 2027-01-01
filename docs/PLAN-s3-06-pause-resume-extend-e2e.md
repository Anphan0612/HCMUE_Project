# Plan: S3-06 Pause/Resume, Deadline Extension & End-to-End Lifecycle IT (`#28`)

- **Issue:** [#28](https://github.com/Anphan0612/HCMUE_Project/issues/28) (Sprint 3, Epic E03 `#3`, Milestone M1)
- **Branch:** `feature/S3-06-pause-resume-extend-e2e` (base: `develop` @ `63d390c9`)
- **Tier:** L (Flyway `V12` migration, survey lifecycle state transitions, >5 FE/BE files)
- **Release Mode:** `SIMULATED` (Gate B real money remains CLOSED)
- **Dependencies:** `S3-04` (`#26`, merged in PR `#70`), `S3-05` (`#27`, merged in PR `#71`)

## Acceptance Criteria
1. Pause blocks new starts/participation (`ACTIVE -> PAUSED`, hidden from catalog, `POST /api/surveys/{id}/submit` returns `409 SURVEY_NOT_ACTIVE`).
2. Extending deadline never changes historical pricing snapshot (`P`/`R`/`F`/version/tier), even after Admin publishes a newer pricing config version.
3. No changes to `targetResponses` or held budget (`wallet_holds` / `wallets.pending_balance`) are permitted (`J0`; unknown fields rejected with `400 UNSUPPORTED_FIELD`).
4. End-to-end PostgreSQL 16 integration test covers full transactional lifecycle from draft creation through public participation, pause, deadline extension, resume, concurrent pause/submit isolation, Zero-IDOR, and audit logs.

## Migration (`V12__s3_06_survey_pause_resume_extend.sql`)
- Nullable columns on `surveys`: `paused_at`, `resumed_at`, `deadline_extended_at`.
- Non-null counter: `deadline_extension_count INT NOT NULL DEFAULT 0` with `CHECK (deadline_extension_count >= 0)`.

## Backend API
- `POST /api/surveys/{id}/pause` — owner-only (`403 ACCESS_DENIED`), `ACTIVE -> PAUSED`, before deadline, `J0`, audit `SURVEY_PAUSED`.
- `POST /api/surveys/{id}/resume` — owner-only, `PAUSED -> ACTIVE`, before deadline, remaining slots > 0, active hold >= `P`, `J0`, audit `SURVEY_RESUMED`.
- `POST /api/surveys/{id}/extend-deadline` — owner-only, `ACTIVE`/`PAUSED`, strict DTO (`@JsonIgnoreProperties(ignoreUnknown = false)`), `newDeadlineAt > current deadline_at` and within `[opNow + 1h, opNow + 180d]`, `J0`, audit `SURVEY_DEADLINE_EXTENDED`.
- `GlobalExceptionHandler`: maps `UnrecognizedPropertyException` to `400 UNSUPPORTED_FIELD`.

## Frontend
- `src/services/survey/surveyApi.ts`: typed `pauseSurvey`, `resumeSurvey`, `extendSurveyDeadline`.
- `src/components/ExtendDeadlineModal.tsx`: native `<dialog>` with explicit immutable pricing/target/hold notice.
- `src/components/CreatorDashboardSection.tsx`: Pause (2-step confirm), Resume, Extend buttons, extension count chip, and mutually exclusive error/empty state (`R4-m3`).
- `src/components/SurveyDetailModal.tsx`: display pause/resume/extension metadata and `'—'` fallbacks for nullable hold fields (`R4-n1`).

## Verification
- `SurveyLifecycleEndToEndPostgreSqlIT` (PG16 real DB, `UUID.randomUUID()` test credential, `@example.invalid`).
- Local gates: `fe-typecheck`, `npm.cmd run build`, `npm.cmd run lint`.
- Remote: CI **7/7 checks PASS** (incl. `GitGuardian Security Checks` & `Vercel`) + independent read-only `senior-pr-reviewer` (`Model: "pro"`) posting review comments directly onto the PR after every fix/review round.
