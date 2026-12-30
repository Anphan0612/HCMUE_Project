# PLAN: S2-05 Responsive Public Portal, 8-Item Navigation, Auth-Gated Surveys & Non-Official Disclaimer (`s2-05-public-portal-a11y`)

- **Status:** Approved by Owner — 2026-12-30
- **Backlog Item:** [S2-05 #21](https://github.com/Anphan0612/HCMUE_Project/issues/21) (Epic [E07 #7](https://github.com/Anphan0612/HCMUE_Project/issues/7), Sprint 2, Milestone M1, Priority P0)
- **Target Branch:** `feature/S2-05-public-portal-a11y` (branched from `develop` @ `f56bfa4`, integrating a11y/view-transition work from `wip/s2-05-ui-a11y` @ `9cc2d61`)
- **Tier L Trigger:** Frontend change spanning `>5` files (~13 frontend/docs files; zero backend, Flyway, or Docker edits).

---

## 1. Acceptance Criteria Mapping

1. **AC 1 — Guests can browse public content:**
   - Unauthenticated guests can freely browse all 7 public portal pages (`Trang chủ`, `Hoạt động`, `Văn bản`, `Tuyên dương`, `Thư viện`, `Tin tức`, `Liên hệ`) and read public survey summaries on `Khảo sát`.
   - Public demo entries are clearly labeled as illustrative sample data.
   - Dev auth test harness button (`Test Xác Thực SV`) is strictly gated behind `import.meta.env.DEV` so it never appears in staging/prod builds.
2. **AC 2 — Surveys require authentication:**
   - Clicking *"Đăng Khảo Sát"*, *"Đăng Bài Khảo Sát Cho Nhóm NCKH"*, or *"Làm Khảo Sát Trực Tiếp"* while unauthenticated opens the Student OTP Login modal (`@student.hcmue.edu.vn`) instead of opening survey modals.
   - Pending-MFA admin sessions are routed to the Admin MFA modal.
   - Submit handlers re-check authentication and modals close automatically on logout/session expiry.
   - Clear UI note explains that current survey interaction is simulated sample UI pending Sprint 3–4 backend workflows.
3. **AC 3 — Basic keyboard navigation & accessibility:**
   - Integrates `wip/s2-05-ui-a11y` skip link, `:focus-visible` outlines, per-page `document.title`, reduced-motion-safe `startViewTransition`, focus return to `#main-content`, and `aria-live="polite"` search result announcements.
   - Semantic `<nav aria-label="...">` landmarks, `aria-current="page"` paired with non-color visual indicators (`border-b-2`/`border-l-4`), mobile menu `aria-expanded`/`aria-controls` + `Escape` dismissal returning focus to toggle button.
   - Native `<dialog>` (`showModal()`, `closedby="any"` + pointer fallback for `QuickSearchModal`, `overscroll-behavior: contain`) for `QuickSearchModal` and both `SurveysPage` modals.
   - Semantic `<button type="button">` for `HomePage` 8 gateway cards and summary cards, `aria-expanded`/`aria-controls` for `ContactPage` FAQ accordion, and `useId()`-linked `<label htmlFor>` + `autoComplete` on form inputs.
4. **AC 4 — Explicit non-official personal project disclaimer:**
   - Removes all official claims and fake institutional contacts (`"Cổng NCKH SV Chính Thức"`, `"Bản quyền thuộc về Trường ĐH Sư phạm"`, `ISO 9001`/`AUN-QA`, `@edu-univ.vn`, `(024) 3754.7892`, `0988.245.890`, `https://dspace.edu-univ.vn`).
   - Adds prominent personal-project / non-official disclaimers in `index.html`, `Header`, `HomePage`, `Footer`, `ContactPage`, `LibraryPage`, and `NewsPage`, using `@example.invalid` placeholders and real open educational links (`ERIC`, `DOAJ`).

---

## 2. Verification Criteria

- `node .agents/skills/verify-gates/scripts/run-gates.mjs --mode=fast` (`fe-typecheck`) -> `PASS`
- `npm.cmd run build` -> `PASS`
- Static scan confirming zero residual official claims / `@edu-univ.vn` / fake phone numbers in `src/`
- Live browser verification (desktop + mobile, keyboard navigation, auth-gated survey flows, zero console errors) saved to `.agents/runs/s2-05-public-portal-a11y/evidence/runtime-verification.md`
- GitHub Actions CI (`frontend`, `backend`, `infrastructure`, `images`) -> `PASS`
- Clean-context `pr-reviewer` verdict saved to `.agents/runs/s2-05-public-portal-a11y/verdict.json`.
