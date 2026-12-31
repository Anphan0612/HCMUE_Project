# PLAN: S3-01 Pricing Engine, Admin Pricing Config & Immutable Survey Snapshots (`s3-01-pricing-engine`)

- **Status:** Approved by Owner — 2026-12-30
- **Backlog Item:** [S3-01 #23](https://github.com/Anphan0612/HCMUE_Project/issues/23) (Epic [E03 #3](https://github.com/Anphan0612/HCMUE_Project/issues/3), Sprint 3, Milestone M1, Priority P0)
- **Target Branch:** `feature/S3-01-pricing-engine` (branched from `develop` @ `48511dd`)
- **Risk Tier:** Tier L (Flyway `V7`, integer `BIGINT` VND pricing math, `ROLE_ADMIN` config mutation + `audit_logs`, `>5` files)
- **Release Mode:** `SIMULATED` (Gate B real money remains CLOSED)

---

## 1. Acceptance Criteria Mapping

1. **Test mốc thời lượng, số mẫu, làm tròn VND:**
   - Default PRD §5.2 tiers: `S` (`1–5` min, `5,000 VND`), `M` (`6–10` min, `10,000 VND`), `L` (`11–20` min, `20,000 VND`), `reward_rate_bps = 6000` (`60.00%`).
   - Exact integer rounding `HALF_UP_1_VND`: `R = (P * rewardRateBps + 5000) / 10000` via `BigInteger`; `F = Math.subtractExact(P, R)` ensuring `0 <= R <= P`, `F >= 0`, `R + F == P` (allowing `F = 0` when `rewardRateBps = 10000`; no hidden 1,000 VND rounding).
   - Target response bounds: `10..100,000` with `Math.multiplyExact` overflow protection (`400 AMOUNT_OVERFLOW`).
2. **Không dùng float cho tiền:**
   - Zero `float`/`Float`/`double`/`Double` across `vn.edu.hcmue.nckh.pricing.*` and DTOs (enforced by reflection test in `PricingEngineTest`).
   - Frontend Admin UI live preview uses `BigInt` strictly.
3. **Đổi cấu hình không đổi cam kết cũ:**
   - `pricing_configs` is append-only and versioned (`version` strictly increasing, single active row via partial unique index `uk_pricing_configs_single_active`).
   - `surveys` stores immutable pricing snapshot columns (`pricing_config_id`, `pricing_config_version`, `pricing_tier`, `reward_rate_bps_snapshot`, `platform_fee_per_response`, `pricing_snapshot_at`).
   - Updates serialize on PostgreSQL transaction-scoped advisory lock (`hcmue_pricing_config_write`) and record `PRICING_CONFIG_UPDATED` in `audit_logs` within the same transaction.
4. **Chưa hỗ trợ `>20` phút nếu chưa có chính sách:**
   - Rejected in `PricingEngine` (`400 DURATION_NOT_SUPPORTED`) and enforced by DB check constraint `tier_l_max_minutes <= 20`.

---

## 2. Schema (`V7__s3_01_pricing_engine.sql`)

- Never modifies applied Flyway migrations `V1`–`V6`.
- Adds `pricing_configs` table seeded with `v1` (`5/10/20`, `5000/10000/20000`, `6000 bps`, `HALF_UP_1_VND`).
- Adds nullable snapshot columns on `surveys` (backfilled for existing rows and kept backward-compatible with pre-existing raw SQL fixtures), plus CHECK constraints for `price_per_response >= reward_per_response >= 0`, `price_per_response = reward_per_response + platform_fee_per_response`, `pricing_tier IN ('S', 'M', 'L')`, and `reward_rate_bps_snapshot BETWEEN 0 AND 10000`.

---

## 3. API & UI Scope

- Authenticated business endpoints (excluding `ROLE_ADMIN_MFA_PENDING`):
  - `GET /api/pricing/active` (returns `PublicPricingConfigResponse` — explicitly omits `createdBy`, `createdByEmail`, and `changeReason`)
  - `POST /api/pricing/quote` (strict integer JSON via `spring.jackson.deserialization.accept-float-as-int: false`, returning `400 INVALID_JSON_PAYLOAD` on fractional numbers)
- Admin endpoints (`ROLE_ADMIN` with MFA, CSRF required for `PUT`):
  - `GET /api/admin/pricing`
  - `PUT /api/admin/pricing`
  - `GET /api/admin/pricing/history`
- `SurveyService.createSurvey` quotes active pricing BEFORE holding wallet budget and persists immutable snapshot fields (`updatable = false` at ORM level); `SurveyResponse` exposes snapshot fields while preserving `secretCompletionCode` redaction.
- Admin UI adds a **Bảng giá** tab in `src/components/AdminManagementPanel.tsx` with `BigInt` live preview and version history table.

---

## 4. Verification Criteria

- Unit tests: `PricingEngineTest` (boundaries, `>20` rejection, target bounds, exact `HALF_UP_1_VND` rounding, `F=0`, overflow guard, zero-float reflection check).
- PostgreSQL 16 ITs: `PricingEnginePostgreSqlIT` (seed v1, RBAC/MFA boundaries, quote `>20` rejection without mutating wallet, snapshot immutability across v1 -> v2, validation errors, `CyclicBarrier` concurrent updates) + `PostgreSqlSmokeIT` (`V6`/`V7` + `pricing_configs`).
- Local gates: `node .agents/skills/verify-gates/scripts/run-gates.mjs --mode=fast` and `npm.cmd run build`.
- Remote CI: `frontend`, `backend`, `infrastructure`, `images` all PASS.
- Clean-context `pr-reviewer` verdict saved under `.agents/runs/s3-01-pricing-engine/verdict.json`.
