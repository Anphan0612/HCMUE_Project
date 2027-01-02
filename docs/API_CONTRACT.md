# REST API — kiểm kê prototype, chưa phải hợp đồng production

> **CẢNH BÁO:** Đây là mô tả code hiện có qua đọc tĩnh, không phải đặc tả an toàn hoàn chỉnh để triển khai production. Tài liệu này không thay thế kiểm tra code/test; nhiều luồng nghiệp vụ khảo sát/sổ cái vẫn là prototype (đợi Sprint 3–5). Swagger chỉ bật ở dev tại `/swagger-ui.html` và `/v3/api-docs`, tắt ở staging/prod và không proxy qua web; annotation có thể mô tả quá mức triển khai.

Baseline đích và các quyết định chưa chốt: [ADR-001](ADR_001_TECHNICAL_BASELINE.md), [ARCHITECTURE.md](ARCHITECTURE.md). Xem [kiểm kê S1-01](REPOSITORY_AUDIT.md) và [runbook](ENVIRONMENTS.md). Swagger chỉ bật ở dev tại `/swagger-ui.html` và `/v3/api-docs`, tắt ở staging/prod và không proxy qua web; annotation có thể mô tả quá mức triển khai, không thay thế kiểm tra code/test.

Các đường dẫn nguồn Java dưới đây tương đối với `server/src/main/java/vn/edu/hcmue/nckh/`.

## 1. Protocol hiện có và ranh giới bảo mật

- *(S2-02)* Backend sử dụng **server-backed opaque session cookie** `HCMUE_SESSION` (`HttpOnly`, `SameSite=Lax`, `Path=/api`, `Secure=true` trên staging/prod; chỉ lưu `HMAC-SHA256` tại bảng PostgreSQL `auth_sessions` với idle TTL 8 giờ / max TTL 24 giờ đánh giá theo `clock_timestamp()`). Không trả token phiên ra JavaScript hay JSON response (`AuthResponse.token = null`).
- *(S2-02)* `config/SecurityConfig.java` bật bảo vệ **CSRF** qua `CookieCsrfTokenRepository` (`XSRF-TOKEN` + header `X-XSRF-TOKEN` với `SpaCsrfTokenRequestHandler`), bật `X-Frame-Options: DENY`, bỏ `/h2-console/**`, bỏ `permitAll` trên `/api/surveys/**` và `/api/wallet/**` (trả JSON `401 UNAUTHORIZED` nếu chưa đăng nhập; `403 CSRF_TOKEN_INVALID` nếu thiếu/sai CSRF token).
- *(S2-02)* Toàn bộ API khảo sát/ví có tham số `userId`/`creatorId`/`studentId` buộc kiểm tra khớp `@AuthenticationPrincipal User` qua `PrincipalAssertions` (`403 ACCESS_DENIED` nếu truy cập chéo); tài khoản bị khóa (`users.account_status = 'LOCKED'`) bị thu hồi toàn bộ phiên tức thì (`401 ACCOUNT_LOCKED`) và chặn đăng nhập lại (`403 ACCOUNT_LOCKED`).
- Frontend `src/App.tsx` khôi phục phiên qua `GET /api/auth/me` (`credentials: 'same-origin'`) khi tải lại trang và tự khởi tạo `XSRF-TOKEN` qua `GET /api/auth/csrf` trước các request `POST`; không dùng `localStorage`/`sessionStorage`. MSAL popup/harness không phải phiên ứng dụng backend.

## 2. Tổng quan endpoint đã có trong controller

“Có” chỉ nghĩa là có handler/service trong source, không nghĩa đã kiểm thử hay hoàn thành FR.

| Method / path | Input hiện có | Hành vi / giới hạn hiện tại | Nguồn |
|---|---|---|---|
| `GET /api/auth/csrf` | Cookie `XSRF-TOKEN` (tùy chọn) | *(S2-02)* Khởi tạo và phát cookie `XSRF-TOKEN` (`SameSite=Lax`, `Path=/`) kèm `{ headerName, token }` để SPA gắn `X-XSRF-TOKEN` vào các request `POST/PUT/PATCH/DELETE`. | `auth/AuthController.java`, `config/SecurityConfig.java` |
| `POST /api/auth/send-otp` | JSON `email` + `X-XSRF-TOKEN` | *(S1-05 + S2-01 + S2-02)* Chuẩn hóa và kiểm tra đúng miền `@student.hcmue.edu.vn` (`StudentEmailValidator`, chặn ký tự điều khiển/Unicode ngoài ASCII); khóa advisory PostgreSQL tuần tự (`GLOBAL → IP → EMAIL`) + partial unique index đảm bảo chỉ 1 mã active; rate limit phân tầng lưu tại `otp_rate_limit_events` (cooldown 60s/email, 5 lần/giờ/email, 15 lần/giờ/IP, 200 lần/giờ toàn hệ thống; dùng `server.forward-headers-strategy=native` chống giả mạo `X-Forwarded-For`); lưu HMAC-SHA256 + nonce theo `clock_timestamp()`; gửi SMTP ngoài transaction và **fail-closed** (`503 MAIL_DELIVERY_FAILED` / `403 RECIPIENT_NOT_ALLOWLISTED`, đánh dấu `invalidated_at` thay vì xóa bản ghi, không log OTP). Trả `SendOtpResponse { email, expiresInSeconds, resendCooldownSeconds }`. | `auth/AuthController.java`, `auth/ClientIpResolver.java`, `auth/OtpService.java`, `auth/OtpAttemptService.java`, `mail/MailService.java` |
| `POST /api/auth/verify-otp` | JSON `email`, `otpCode`, `fullName` tùy chọn + `X-XSRF-TOKEN` | *(S1-05 + S2-01 + S2-02 + S2-03)* Rate limit theo IP (`20 lần/15 phút/IP`, `429 RATE_LIMIT_EXCEEDED`); tiêu thụ OTP một lần nguyên tử theo `clock_timestamp()`, giữ bền bộ đếm sai (`REQUIRES_NEW`, tối đa 3 lần). Toàn bộ lỗi xác minh trả thống nhất **`400 OTP_VERIFICATION_FAILED`**; từ chối `403 ACCOUNT_LOCKED` nếu tài khoản bị khóa. Upsert user nguyên tử qua `ON CONFLICT (email) DO NOTHING` (không suy diễn MSSV/ngành/năm từ email). Tạo phiên trong `auth_sessions`, xoay phiên cũ nếu có, phát cookie `HCMUE_SESSION` (`HttpOnly`, `SameSite=Lax`, `Path=/api`) và trả `AuthResponse` với `token: null`. | `auth/AuthController.java`, `auth/SessionService.java`, `auth/AuthCookieHelper.java`, `auth/OtpService.java`, `user/UserService.java` |
| `POST /api/auth/logout` | Cookie `HCMUE_SESSION` + `X-XSRF-TOKEN` | *(S2-02)* Đánh dấu `revoked_at = clock_timestamp()` cho phiên hiện tại trong `auth_sessions` và xóa cookie `HCMUE_SESSION` (`Max-Age=0`). Mọi request kế tiếp dùng lại cookie cũ trả `401 UNAUTHORIZED`. | `auth/AuthController.java`, `auth/SessionService.java`, `auth/AuthCookieHelper.java` |
| `GET /api/auth/me` | Cookie `HCMUE_SESSION` (`HttpOnly`) | *(S2-02 + S2-03)* Trả `AuthResponse` (`token: null`, kèm `majorName`, `advisorName`, `profileSelfDeclared`) từ `@AuthenticationPrincipal User` nếu phiên hợp lệ và tài khoản `ACTIVE`; trả `401 UNAUTHORIZED` / `401 ACCOUNT_LOCKED` nếu chưa đăng nhập, đã logout, hết hạn hoặc bị khóa. | `auth/AuthController.java`, `config/SessionAuthFilter.java` |
| `GET /api/users/me/profile` | Cookie `HCMUE_SESSION` (`HttpOnly`) | *(S2-03)* Trả `StudentProfileResponse` gắn với principal hiện tại (`profileSelfDeclared = true` và `identityNote` khẳng định thông tin tự khai, không xác nhận từ HCMUE); trả `401 UNAUTHORIZED` nếu chưa đăng nhập. | `user/UserProfileController.java`, `user/UserService.java` |
| `PUT /api/users/me/profile` | Cookie `HCMUE_SESSION` + `X-XSRF-TOKEN` + JSON `UpdateStudentProfileRequest` | *(S2-03)* Cập nhật các trường tự khai (`fullName`, `mssv`, `majorName`, `facultyName`, `academicYear` 1..6, `advisorName`); bỏ qua `email`/`role`/`trustLevel`/`accountStatus` từ client. | `user/UserProfileController.java`, `user/UserService.java` |
| `GET /api/groups` | Cookie `HCMUE_SESSION` (`HttpOnly`) | *(S2-03)* Trả danh sách `ResearchGroupResponse` do principal hiện tại sở hữu (`owner_user_id = principal.id`). | `user/ResearchGroupController.java`, `user/ResearchGroupService.java` |
| `GET /api/groups/{id}` | Path `id` + Cookie `HCMUE_SESSION` | *(S2-03)* Trả `ResearchGroupResponse` nếu tồn tại (`404 GROUP_NOT_FOUND`) và `owner_user_id` khớp principal (`403 ACCESS_DENIED` nếu khác chủ). | `user/ResearchGroupController.java`, `user/ResearchGroupService.java` |
| `POST /api/groups` | Cookie `HCMUE_SESSION` + `X-XSRF-TOKEN` + JSON `UpsertResearchGroupRequest` | *(S2-03)* Tạo nhóm nghiên cứu (`201 Created`) với `owner_user_id` lấy tuyệt đối từ principal (bỏ qua mọi `ownerUserId` từ client). | `user/ResearchGroupController.java`, `user/ResearchGroupService.java` |
| `PUT /api/groups/{id}` | Path `id` + Cookie `HCMUE_SESSION` + `X-XSRF-TOKEN` + JSON `UpsertResearchGroupRequest` | *(S2-03)* Cập nhật nhóm nghiên cứu; chỉ chủ sở hữu mới được phép (`403 ACCESS_DENIED` nếu người khác gọi). | `user/ResearchGroupController.java`, `user/ResearchGroupService.java` |
| `DELETE /api/groups/{id}` | Path `id` + Cookie `HCMUE_SESSION` + `X-XSRF-TOKEN` | *(S2-03)* Xóa nhóm nghiên cứu; chỉ chủ sở hữu mới được phép (`403 ACCESS_DENIED`), trả `{ deleted: true, id }`. | `user/ResearchGroupController.java`, `user/ResearchGroupService.java` |
| `GET /api/surveys` | Cookie `HCMUE_SESSION` | *(S2-02 + S2-04)* Yêu cầu phiên đã xác thực đầy đủ (`STUDENT`/`LECTURER`/`ADMIN`, loại trừ `ROLE_ADMIN_MFA_PENDING`). Trả `List<SurveyResponse>` các khảo sát `ACTIVE`, **ẩn `secretCompletionCode`** với người không phải tác giả hoặc `ADMIN` đã qua MFA. | `survey/SurveyController.java`, `survey/dto/SurveyResponse.java` |
| `GET /api/surveys/{id}` | Path `id` + Cookie `HCMUE_SESSION` | *(S2-02 + S2-04)* Yêu cầu phiên đã xác thực đầy đủ. Trả `SurveyResponse` (ẩn `secretCompletionCode` với người không phải tác giả/`ADMIN` đã qua MFA); khảo sát không `ACTIVE` chỉ hiển thị cho tác giả hoặc `ADMIN` đã qua MFA (`403 ACCESS_DENIED`). | `survey/SurveyController.java`, `survey/dto/SurveyResponse.java` |
| `POST /api/surveys` | JSON `CreateSurveyRequest` (query `creatorId` tùy chọn) + `X-XSRF-TOKEN` | *(S2-02 + S2-04 + S3-01 + S3-03)* Yêu cầu đăng nhập; nếu truyền `creatorId` phải khớp principal (`403 ACCESS_DENIED`). Luôn tạo bản nháp **`DRAFT`** (**`J0`: không tự công khai, chưa tạm giữ tiền ví**), kiểm tra quyền sở hữu `researchGroupId`, validate URL `https://`, tính báo giá hiện hành và tự sinh mã hoàn thành 12 ký tự Base32 CSPRNG nếu để trống. Chi tiết luồng nháp/gửi duyệt ở §8. | `survey/SurveyController.java`, `survey/SurveyService.java`, `pricing/PricingConfigService.java` |
| `POST /api/surveys/{id}/submit` | Query `studentId`, `completionCode`, `durationSeconds` + `X-XSRF-TOKEN` | *(S2-02)* Yêu cầu đăng nhập và `studentId` khớp principal (`403 ACCESS_DENIED` nếu giả mạo). Nghiệm thu nộp mã đầy đủ chờ S4-02. | `survey/SurveyController.java`, `survey/SurveyService.java` |
| `GET /api/wallet/me` | Cookie `HCMUE_SESSION` | *(S3-02)* Trả `WalletSummaryResponse` DTO (`bookCode`, `releaseMode: SIMULATED`, số dư, `activeHolds`, `recentTransactions`); không trả raw entity hoặc thông tin admin. | `wallet/WalletController.java`, `wallet/LedgerService.java` |
| `GET /api/wallet/{userId}` | Path `userId` + Cookie `HCMUE_SESSION` | *(S2-02 + S3-02)* Yêu cầu đăng nhập và `userId` khớp principal (`403 ACCESS_DENIED` nếu truy cập ví người khác). Trả `WalletSummaryResponse` DTO (thay thế entity cũ). | `wallet/WalletController.java`, `wallet/LedgerService.java` |
| `POST /api/wallet/{userId}/topup` | Path `userId` + `X-XSRF-TOKEN` | *(S2-02 + S3-02)* Kiểm tra chủ sở hữu trước (`403 ACCESS_DENIED` nếu IDOR), sau đó **từ chối `403 SELF_TOPUP_DISABLED`**. Tự nạp tiền bị khóa; số dư thử nghiệm chỉ cấp qua công cụ Admin có audit ở §7. | `wallet/WalletController.java` |
| `POST /api/wallet/{userId}/withdraw` | JSON `{ amountVnd, bankInfo, idempotencyKey }` + `X-XSRF-TOKEN` | *(S2-02 + S3-02)* Yêu cầu đăng nhập và `userId` khớp principal (`403 ACCESS_DENIED`). **Không nhận `bankInfo` qua URL query string** (tránh lộ trong proxy/access log); hỗ trợ `idempotencyKey` chống trừ trùng, ghi bút toán kép `WITHDRAWAL_REQUEST` (`available -> pending`), che thông tin ngân hàng trong mô tả, trả `WalletSummaryResponse` DTO. | `wallet/WalletController.java`, `wallet/LedgerService.java` |

## 3. Payload và response hiện có

### Request tạo khảo sát

`survey/dto/CreateSurveyRequest.java` nhận: `title`, `description`, `researchPurpose`, `consentText`, `externalFormUrl`, `durationMinutes`, `targetResponses`, `researchGroupId`, `targetFaculty`, `targetMajor`, `targetAcademicYear`, `targetBatch`, `deadlineAt`, `secretCompletionCode`. Validation đầy đủ chạy ở `SurveyService` sau kiểm tra quyền sở hữu (khớp 1:1 với `src/services/survey/surveyValidation.ts` — chi tiết ở §8). Không suy ra `targetFaculty`/`targetMajor`/`targetAcademicYear`/`targetBatch` là dữ liệu SV đã xác minh.

### Envelope và lỗi đảo `data` / `message`

`common/dto/ApiResponse.java` định nghĩa **`ok(T data, String message)`**, envelope gồm `success`, `message`, `data`, `errorCode`, `timestamp`.

*(Đã cập nhật ở S1-05 / S2-01)* `POST /api/auth/send-otp` trả đúng thứ tự `ApiResponse.ok(SendOtpResponse, message)`:

```json
{
  "success": true,
  "message": "Mã xác thực OTP đã được gửi đến hộp thư sinh viên của bạn.",
  "data": {
    "email": "sv@student.hcmue.edu.vn",
    "expiresInSeconds": 300,
    "resendCooldownSeconds": 60
  },
  "errorCode": null,
  "timestamp": "2026-12-09T00:00:00Z"
}
```

Handler `submit` vẫn còn đảo thứ tự `(data, message)` và sẽ được thay thế ở Sprint 4. Verify/create/withdraw dùng đúng thứ tự `(data, message)`.

### Các response không được diễn giải là chứng thực/an toàn

- *(S2-03)* Verify và me trả `AuthResponse` (`userId`, `email`, `fullName`, `mssv`, `batch`, `academicYear`, `facultyName`, `role`, `trustLevel`, `trustLevelDescription`, `majorName`, `advisorName`, `profileSelfDeclared`) với `token: null`; `StudentEmailParser` cũ đã được gỡ bỏ hoàn toàn — mọi thông tin học thuật đều do sinh viên tự khai qua `/api/users/me/profile` và **không chứng minh tình trạng đang học hay ngành học chính thức từ HCMUE**.
- *(S2-04 + S3-01)* Toàn bộ `GET /api/surveys`, `GET /api/surveys/{id}`, `POST /api/surveys` trả `SurveyResponse` DTO (kèm snapshot `platformFeePerResponse`, `pricingTier`, `pricingConfigVersion`, `rewardRateBpsSnapshot`, `pricingSnapshotAt`) và ẩn `secretCompletionCode` với mọi người dùng không phải tác giả hoặc `ADMIN` đã qua MFA (`Survey.secretCompletionCode` cũng gắn `@JsonIgnore`).
- *(S3-02)* Toàn bộ `/api/wallet/**` trả `WalletSummaryResponse` DTO (không trả raw entity `Wallet`/`Transaction`).
- `ApiResponse.error(message, errorCode)` là envelope lỗi; chưa có xác minh rằng mọi lỗi security/validation/runtime đều đồng nhất. Không coi ví dụ 200 là bảo đảm nhận thư, được kiểm duyệt hay thanh toán thành công.

## 4. Mục tiêu cần triển khai, không phải API đã tồn tại

| Chủ đề | Đích / task tiếp theo |
|---|---|
| Email / OTP | Chỉ chứng minh hộp thư đúng miền; không suy MSSV/khoa/năm, không whitelist trust chính thức. HMAC secret server, ràng buộc email/mục đích/challenge, mã mới vô hiệu mã cũ, một lần nguyên tử; rate limit và không log OTP. Lỗi gửi fail closed. Chờ S1-05/S2-01; code hiện SHA-256, log mã/nuốt lỗi gửi. |
| Phiên / quyền | Buộc tài nguyên vào principal và quyền/trạng thái tài khoản, thu hồi phiên; browser storage/CSRF chờ S2-02. Không tự chuyển bearer sang cookie trong tài liệu này. |
| Kiểm duyệt | *(Đã cập nhật ở S3-03)* Khảo sát mới luôn bắt đầu ở `DRAFT`, gửi duyệt sang `PENDING_APPROVAL` (`J0`, chưa giữ tiền ví). Admin duyệt nguyên tử + giữ ngân sách sang `ACTIVE` chờ `S3-04`. |
| Tham gia / review | Chưa có handler start, review, tự duyệt 72 giờ, khiếu nại hoặc đóng/hoàn dư đầy đủ. Không coi các endpoint ví dụ trong PRD là đã triển khai. Giữ suất/TTL, cạnh tranh, mốc 72 giờ, close và dispute/settlement phải chốt ở S1-03. |
| Tiền | Chỉ số dư/nạp/rút mô phỏng, tiền thật bị chặn theo baseline. Cần ledger/settlement, chống ghi đôi, idempotency và kiểm thử PostgreSQL; chưa có chứng cứ hoàn chỉnh. |

Mọi thay đổi method/path, DTO, status hoặc protocol sau khi chốt phải có code/test và kế hoạch tương thích riêng. ADR này không phê duyệt hoãn P1; việc hoãn vẫn cần chủ dự án chấp thuận. Phạm vi hạ tầng và bằng chứng kiểm thử được ghi riêng trong [runbook](ENVIRONMENTS.md).

## 5. Hợp đồng RBAC, Admin MFA/TOTP & Audit (S2-04)

| Method & Path | Quyền yêu cầu | Mô tả |
|---|---|---|
| `POST /api/admin/auth/login` | Public (CSRF bắt buộc) | Đăng nhập admin bằng email/mật khẩu (provision từ env server `APP_ADMIN_BOOTSTRAP_*`); phát phiên `ROLE_ADMIN_MFA_PENDING` (`mfa_verified_at = NULL`). Chặn brute-force theo tài khoản (`5/15m`) và theo IP (`20/15m`, không ghi spam vào `audit_logs`) -> `429 ADMIN_LOGIN_RATE_LIMITED`. Bộ đếm tự reset về `1` sau khi hết hạn khóa 15 phút. |
| `POST /api/admin/mfa/setup` | `ROLE_ADMIN_MFA_PENDING` / `ROLE_ADMIN` | Khởi tạo secret TOTP Base32 160-bit (lưu AES-256-GCM gắn AAD `userId`). Chặn `409 MFA_ALREADY_ENROLLED` nếu đã bật. |
| `POST /api/admin/mfa/confirm` | `ROLE_ADMIN_MFA_PENDING` / `ROLE_ADMIN` | Xác nhận mã TOTP lần đầu, phát **8 mã khôi phục một lần** (lưu HMAC-SHA256) và xoay phiên nguyên tử trong cùng transaction sang `ROLE_ADMIN` (`ROTATED_ON_MFA`). |
| `POST /api/admin/mfa/verify` | `ROLE_ADMIN_MFA_PENDING` / `ROLE_ADMIN` | Xác minh mã TOTP RFC 6238 (±1 bước 30s), chống replay trong cùng bước (`401 MFA_CODE_REPLAYED`), xoay phiên nguyên tử sang `ROLE_ADMIN`. |
| `POST /api/admin/mfa/recover` | `ROLE_ADMIN_MFA_PENDING` / `ROLE_ADMIN` | Tiêu thụ nguyên tử 1 mã khôi phục dùng một lần (`401 INVALID_RECOVERY_CODE`), ghi `ADMIN_MFA_RECOVERY_USED`, xoay phiên nguyên tử sang `ROLE_ADMIN` (rollback mã nếu gặp khóa MFA đồng thời). |
| `POST /api/admin/mfa/recovery-codes/regenerate` | `ROLE_ADMIN` (đã qua MFA) | Xác minh TOTP mới, vô hiệu toàn bộ mã khôi phục cũ và phát 8 mã mới. |
| `GET /api/admin/users` | `ROLE_ADMIN` (đã qua MFA) | Danh sách người dùng phân trang (`size <= 100`, `search` tối đa 200 ký tự, escape LIKE wildcard `% _ \`), trả `AdminUserSummaryResponse`. |
| `POST /api/admin/users/{userId}/lock` | `ROLE_ADMIN` (đã qua MFA) | Khóa tài khoản (`reason` 3..500 ký tự), thu hồi toàn bộ `auth_sessions` tức thì, ghi `ACCOUNT_LOCKED`. Chặn tự khóa (`400 CANNOT_LOCK_SELF`) và khóa admin khác (`403 CANNOT_LOCK_ADMIN`). |
| `POST /api/admin/users/{userId}/unlock` | `ROLE_ADMIN` (đã qua MFA) | Mở khóa tài khoản (`reason` 3..500 ký tự) và ghi `ACCOUNT_UNLOCKED`. |
| `GET /api/admin/audit-logs` | `ROLE_ADMIN` (đã qua MFA) | Xem nhật ký kiểm toán bảo mật bất biến (phân trang `size <= 100`, lọc `targetUserId`/`action`). |

- Tài khoản `ADMIN` bị chặn ở `/api/auth/verify-otp` (`403 ADMIN_LOGIN_REQUIRED`) để không thể bỏ qua MFA.
- Phiên `ROLE_ADMIN_MFA_PENDING` **chỉ** được phép gọi `GET /api/auth/me`, `POST /api/auth/logout`, `GET /api/auth/csrf`, và `/api/admin/mfa/{setup,confirm,verify,recover}`; mọi route nghiệp vụ và quản trị khác trả `403 MFA_REQUIRED`. Sinh viên gọi `/api/admin/**` nhận `403 ACCESS_DENIED`.
- **Vận hành bắt buộc khi cấp phát admin mới:** hoàn tất đăng ký MFA/TOTP lần đầu ngay sau khi bootstrap (không để trống `enrolled_at`), và luôn cấu hình riêng `APP_MFA_ENCRYPTION_KEY` + `APP_MFA_RECOVERY_HMAC_SECRET` trên `staging`/`prod`.
- `GET /api/surveys`, `GET /api/surveys/{id}` trả `SurveyResponse` (ẩn `secretCompletionCode` với non-creator/non-verified-admin); khảo sát không `ACTIVE` chỉ hiển thị cho tác giả hoặc `ADMIN` đã qua MFA (`403 ACCESS_DENIED`).

## 6. Hợp đồng Engine giá & Cấu hình Admin (S3-01)

Toàn bộ phép tính tiền sử dụng **số nguyên VND (`BIGINT`/`long`)** và tỷ lệ **basis points (`0..10000`, `int`)** — tuyệt đối không dùng `float`/`double`. Quy tắc làm tròn: `HALF_UP_1_VND` (`R = (P * rewardRateBps + 5000) / 10000` qua `BigInteger`), phí nền tảng `F = Math.subtractExact(P, R)` (bảo đảm `0 <= R <= P`, `F >= 0`, `R + F == P`, cho phép `F = 0`). Chế độ phát hành hiện hành là `SIMULATED` (Gate B tiền thật đang đóng).

| Method & Path | Quyền yêu cầu | Mô tả |
|---|---|---|
| `GET /api/pricing/active` | `STUDENT` / `LECTURER` / `ADMIN` (đã qua MFA) | Xem cấu hình bảng giá S/M/L hiện hành qua `PublicPricingConfigResponse` (kèm `reward`/`platformFee` tính sẵn theo từng bậc; **không trả** `createdBy`, `createdByEmail`, `changeReason` của admin). |
| `POST /api/pricing/quote` | `STUDENT` / `LECTURER` / `ADMIN` (đã qua MFA, CSRF bắt buộc) | Báo giá `{ durationMinutes, targetResponses }`; trả `PricingQuoteResponse` gồm snapshot phiên bản, bậc `S`/`M`/`L`, `P`/`R`/`F` và tổng ngân sách. |
| `GET /api/admin/pricing` | `ROLE_ADMIN` (đã qua MFA) | Xem đầy đủ cấu hình bảng giá hiện hành (`PricingConfigResponse`) phục vụ quản trị. |
| `PUT /api/admin/pricing` | `ROLE_ADMIN` (đã qua MFA, CSRF bắt buộc) | Phát hành phiên bản bảng giá mới (append-only, khóa `pg_advisory_xact_lock`, ghi `PRICING_CONFIG_UPDATED` vào `audit_logs`). Không làm đổi snapshot giá của các khảo sát cũ đã tạo. |
| `GET /api/admin/pricing/history` | `ROLE_ADMIN` (đã qua MFA) | Lịch sử các phiên bản bảng giá phân trang (`size <= 100`, mới nhất trước). |

- **Mã lỗi chính:** `DURATION_NOT_SUPPORTED` (`400`, thời lượng hoặc `tierLMaxMinutes > 20`, hoặc vượt ngưỡng `tierLMaxMinutes` hiện hành), `INVALID_DURATION` (`400`, `< 1`), `INVALID_TARGET_RESPONSES` (`400`, `< 10`), `TARGET_RESPONSES_EXCEEDS_LIMIT` (`400`, `> 100000`), `INVALID_PRICING_CONFIG` (`400`, vi phạm `S <= M <= L`, giá ngoài `1..10.000.000đ`, bps ngoài `0..10000`, mốc thời lượng không hợp lệ), `INVALID_JSON_PAYLOAD` (`400`, JSON không hợp lệ hoặc truyền số thập phân vào trường số nguyên khi đã tắt `accept-float-as-int`), `AMOUNT_OVERFLOW` (`400`, tràn số học `long`), `VALIDATION_ERROR` (`400`, lý do `< 3` hoặc `> 500` ký tự).

## 7. Hợp đồng Sổ cái bất biến, Wallet/Hold & Cấp số dư test (S3-02)

Sổ cái sử dụng bút toán kép bằng **số nguyên VND (`BIGINT`/`long`)** cân bằng `SUM(DEBIT) == SUM(CREDIT)`. Trigger PostgreSQL `BEFORE UPDATE OR DELETE` trên `ledger_journals`, `ledger_entries`, và `transactions` chặn cứng mọi thao tác sửa/xóa (`LEDGER_IMMUTABLE`); mọi điều chỉnh sai sót thực hiện bằng **bút toán bù (`COMPENSATING_REVERSAL`)**. Thứ tự khóa chuẩn: `IDEM -> REV -> wallets (id ASC) -> wallet_holds`. Chế độ `SIMULATED` fail-closed (Gate B tiền thật đang đóng; `app.wallet.test-credit-enabled` mặc định **`false`** ở `application.yml`, `application-prod.yml`, `LedgerService.java` và `docker-compose.yml`; chỉ bật ở profile `dev`/`staging` mô phỏng). *(Ghi chú migration trước khi mở Gate B: đổi `wallets` từ `UNIQUE(user_id)` sang `UNIQUE(user_id, book_code)` để cách ly ví `REAL` khỏi `SIMULATED`.)*

| Method & Path | Quyền yêu cầu | Mô tả |
|---|---|---|
| `POST /api/admin/wallet/test-credit` | `ROLE_ADMIN` (đã qua MFA, CSRF bắt buộc) | Cấp số dư thử nghiệm (`{ targetUserId, amountVnd, reason, idempotencyKey }`, `1..100.000.000đ`), chỉ chạy khi `releaseMode=SIMULATED` và `testCreditEnabled=true`; idempotent theo `(book_code, idempotency_key)` và ghi `TEST_BALANCE_GRANTED` vào `audit_logs`. |
| `GET /api/admin/ledger/journals` | `ROLE_ADMIN` (đã qua MFA) | Tra cứu nhật ký bút toán kép bất biến phân trang (`size <= 100`, lọc `userId`/`eventType`/`referenceCode`). |
| `POST /api/admin/ledger/journals/{journalId}/reverse` | `ROLE_ADMIN` (đã qua MFA, CSRF bắt buộc) | Sửa sai bằng bút toán bù đảo chiều `DEBIT`↔`CREDIT` (`{ reason, idempotencyKey }`), ghi `LEDGER_JOURNAL_REVERSED` vào `audit_logs`. Chặn đảo 2 lần (`409 JOURNAL_ALREADY_REVERSED`), đảo bút toán bù (`409 CANNOT_REVERSE_REVERSAL`), đảo làm âm ví (`409 INSUFFICIENT_FUNDS_FOR_REVERSAL`), và **chặn đảo trực tiếp bút toán `EVENT_REWARD` gắn tạm giữ khảo sát** (`409 HOLD_REWARD_NOT_REVERSIBLE`, cần quy trình hoàn/tranh chấp Sprint 4). |

- **Mã lỗi chính:** `SIMULATED_MODE_REQUIRED` (`403`), `TEST_CREDIT_DISABLED` (`403`), `SELF_TOPUP_DISABLED` (`403`), `IDEMPOTENCY_CONFLICT` (`409`), `JOURNAL_NOT_FOUND` (`404`), `JOURNAL_ALREADY_REVERSED` (`409`), `CANNOT_REVERSE_REVERSAL` (`409`), `HOLD_NOT_REVERSIBLE` (`409`), `HOLD_REWARD_NOT_REVERSIBLE` (`409`), `INSUFFICIENT_FUNDS_FOR_REVERSAL` (`409`), `INVALID_AMOUNT` (`400`), `AMOUNT_OVERFLOW` (`400`).

## 8. Hợp đồng Bản nháp, Báo giá & Gửi duyệt khảo sát (S3-03)

Khảo sát mới **luôn bắt đầu ở `DRAFT`** (`J0`: chưa công khai và **chưa tạm giữ tiền ví**). Việc tạm giữ ngân sách nguyên tử + chuyển `ACTIVE` thuộc quyền duyệt độc lập của Admin ở `S3-04` (§9). Trigger PostgreSQL `trg_surveys_immutable_pricing_after_draft` khóa `creator_id`, chặn quay ngược về `DRAFT`, và khóa bất biến 9 cột snapshot giá, `duration_minutes`, `target_responses`, `external_form_url`, `research_purpose`, `consent_text`, `submitted_at`, `quote_confirmed_at`, và `quote_confirmed_budget_vnd` ngay khi khảo sát rời `DRAFT` (`SURVEY_PRICING_IMMUTABLE`).

| Method & Path | Quyền yêu cầu | Mô tả |
|---|---|---|
| `GET /api/surveys` | `STUDENT` / `LECTURER` / `ADMIN` (đã qua MFA) | Chỉ trả khảo sát `ACTIVE`; khảo sát `DRAFT`/`PENDING_APPROVAL` không bao giờ tự công khai. |
| `GET /api/surveys/mine` | `STUDENT` / `LECTURER` / `ADMIN` (đã qua MFA) | Trả toàn bộ khảo sát của chính người đăng (đủ trạng thái, kèm `secretCompletionCode`). |
| `POST /api/surveys` | Đã xác thực (CSRF bắt buộc) | Tạo bản nháp **`DRAFT`** (`J0`). Tham số query `creatorId` tùy chọn (nếu truyền phải khớp principal). Kiểm tra quyền sở hữu `researchGroupId` nếu chọn; tự sinh mã hoàn thành **12 ký tự Base32 CSPRNG** nếu để trống (không ghi mã vào `audit_logs`). Ghi `SURVEY_DRAFT_CREATED`. |
| `PUT /api/surveys/{id}` | Chỉ chủ sở hữu (CSRF bắt buộc) | Chỉ sửa được khi đang `DRAFT` (`409 SURVEY_NOT_EDITABLE`; người khác kể cả `ADMIN` nhận `403 ACCESS_DENIED`). Tự tính lại báo giá theo bảng giá hiện hành và ghi `SURVEY_DRAFT_UPDATED`. |
| `POST /api/surveys/{id}/submit-for-approval` | Chỉ chủ sở hữu (CSRF bắt buộc) | Xác nhận `{ confirmedPricingConfigVersion, confirmedTotalBudgetVnd, consentDisclaimerConfirmed: true }`. Bắt buộc đủ `researchPurpose` (`20..2000`), `consentText` (`20..2000`), URL `https://` hợp lệ, và hạn chót tương lai (nếu đặt). Nếu bảng giá đã thay đổi so với xác nhận, trả **`409 QUOTE_CHANGED`**. Thành công chuyển `DRAFT -> PENDING_APPROVAL` (`J0`) và ghi `SURVEY_SUBMITTED_FOR_APPROVAL`. |
| `POST /api/surveys/{id}/cancel` | Chỉ chủ sở hữu (CSRF bắt buộc) | Chỉ hủy khi đang `DRAFT` hoặc `PENDING_APPROVAL` (`409 SURVEY_CANNOT_BE_CANCELLED`). Chuyển sang `CANCELLED` và ghi `SURVEY_CANCELLED`. |

- **Validation thống nhất FE (`src/services/survey/surveyValidation.ts`) ↔ BE (`SurveyValidationRules` + `ExternalFormUrlValidator`):**
  - `title`: `5..250` ký tự; `description`/`researchPurpose`/`consentText`: tối đa `2000` ký tự (`researchPurpose` & `consentText` bắt buộc tối thiểu `20` ký tự khi gửi duyệt).
  - `externalFormUrl`: bắt buộc `https://`, độ dài `<= 1000`, cấm khoảng trắng/ký tự điều khiển, cấm `user:pass@`, chỉ cho phép cổng mặc định `443`, cấm `localhost`/`.localhost`/`.local`/`.internal`/`.home.arpa`, cấm địa chỉ IPv4/IPv6/số nguyên, yêu cầu nhãn DNS hợp lệ và TLD chữ cái.
  - `durationMinutes`: `1..20`; `targetResponses`: `10..100000`; `targetAcademicYear`: `1..6`; `deadlineAt`: sau hiện tại tối thiểu `1 giờ` và tối đa `180 ngày`.
- **Mã lỗi chính:** `INVALID_EXTERNAL_FORM_URL` (`400`), `INVALID_SURVEY_TITLE` (`400`), `INVALID_SURVEY_DESCRIPTION` (`400`), `MISSING_RESEARCH_PURPOSE` (`400`), `MISSING_CONSENT_TEXT` (`400`), `CONSENT_CONFIRMATION_REQUIRED` (`400`), `INVALID_TARGET_FIELD` (`400`), `INVALID_TARGET_ACADEMIC_YEAR` (`400`), `INVALID_TARGET_BATCH` (`400`), `INVALID_COMPLETION_CODE_FORMAT` (`400`), `INVALID_DEADLINE` (`400`), `DURATION_NOT_SUPPORTED` (`400`), `INVALID_TARGET_RESPONSES` (`400`), `TARGET_RESPONSES_EXCEEDS_LIMIT` (`400`), `QUOTE_CHANGED` (`409`), `SURVEY_NOT_EDITABLE` (`409`), `SURVEY_NOT_DRAFT` (`409`), `SURVEY_CANNOT_BE_CANCELLED` (`409`), `GROUP_NOT_FOUND` (`404`).

## 9. Hợp đồng Kiểm duyệt Admin & Tạm giữ ngân sách nguyên tử (S3-04)

Toàn bộ API `/api/admin/surveys/**` yêu cầu `ROLE_ADMIN` đã qua MFA (`403 MFA_REQUIRED` nếu pending, `403 ACCESS_DENIED` với sinh viên) và CSRF token hợp lệ cho mọi mutation. Quyết định duyệt/từ chối được khóa bất biến ở tầng DB bởi trigger `trg_surveys_immutable_moderation_decision` (`SURVEY_MODERATION_IMMUTABLE`) và partial unique index `uk_wallet_holds_active_survey` chống giữ tiền 2 lần.

| Method & Path | Quyền yêu cầu | Mô tả |
|---|---|---|
| `GET /api/admin/surveys` | `ROLE_ADMIN` (đã qua MFA) | Hàng chờ kiểm duyệt phân trang (`size <= 100`, `status` mặc định `PENDING_APPROVAL`, hỗ trợ `search` escape LIKE). Kèm số dư ví khả dụng (`SIMULATED`), cờ `knownFormProvider`/`punycodeHost`, **không trả `secretCompletionCode`**. |
| `POST /api/admin/surveys/{id}/approve` | `ROLE_ADMIN` (đã qua MFA, CSRF) | Body `{ idempotencyKey, note? }`. Chặn tự duyệt (`403 CANNOT_MODERATE_OWN_SURVEY`), quá hạn (`409 SURVEY_DEADLINE_PASSED`). Trong **1 transaction nguyên tử** theo thứ tự khóa `survey_approve_idem → surveys → ledger_idem → ledger_rev → wallets (id ASC) → wallet_holds`: gọi `LedgerService.holdBudgetForSurveyApproval(...)` (`DEBIT creator_available` / `CREDIT survey_free`, business key hệ thống cô lập **`sys:survey-approval-hold:<id>`**) → `PENDING_APPROVAL -> ACTIVE` → ghi `SURVEY_APPROVED`. Thiếu tiền (`400 INSUFFICIENT_FUNDS`) hoặc lỗi bất kỳ đều rollback toàn bộ ví/hold/journal/status và ghi riêng `SURVEY_APPROVAL_FAILED` (`REQUIRES_NEW`). Duyệt lặp cùng key/cùng admin trả idempotent `200`; tái sử dụng key bởi admin khác hoặc trên khảo sát khác trả `409 IDEMPOTENCY_CONFLICT`; duyệt đồng thời khác key trả `409 SURVEY_NOT_PENDING_APPROVAL`. |
| `POST /api/admin/surveys/{id}/reject` | `ROLE_ADMIN` (đã qua MFA, CSRF) | Body `{ reason }` (bắt buộc `10..500` ký tự). Chặn tự từ chối (`403 CANNOT_MODERATE_OWN_SURVEY`), chỉ từ `PENDING_APPROVAL`, chuyển `REJECTED` (`J0`, không chạm ví) và ghi `SURVEY_REJECTED`. |

- **Mã lỗi chính:** `CANNOT_MODERATE_OWN_SURVEY` (`403`), `SURVEY_NOT_PENDING_APPROVAL` (`409`), `SURVEY_DEADLINE_PASSED` (`409`), `INVALID_SURVEY_QUOTE_STATE` (`409`), `SURVEY_ACTIVE_HOLD_NOT_REVERSIBLE` (`409`), `RESERVED_IDEMPOTENCY_KEY` (`400`), `SIMULATED_MODE_REQUIRED` (`403`), `SURVEY_NOT_FOUND` (`404`), `INSUFFICIENT_FUNDS` (`400`), `INVALID_AMOUNT` (`400`), `AMOUNT_OVERFLOW` (`400`), `IDEMPOTENCY_CONFLICT` (`409`), `HOLD_NOT_REVERSIBLE` (`409`), `VALIDATION_ERROR` (`400`).

## 10. Hợp đồng Danh mục khảo sát có lọc/phân trang & Dashboard người đăng (S3-05)

Toàn bộ API yêu cầu phiên xác thực đầy đủ (`401 UNAUTHORIZED` với khách, `403 MFA_REQUIRED` với `ROLE_ADMIN_MFA_PENDING`). Điều kiện ngành/năm/khoa/khóa được đối chiếu với **hồ sơ tự khai** của sinh viên (`S2-03`, chuẩn hóa Unicode NFC + gộp khoảng trắng + không phân biệt hoa thường), không phải dữ liệu xác nhận chính thức từ HCMUE. Chế độ hiện hành: `SIMULATED`.

| Method & Path | Quyền yêu cầu | Mô tả |
|---|---|---|
| `GET /api/surveys/catalog` | Đã xác thực đầy đủ | Danh sách phân trang (`size <= 50`) **chỉ trả khảo sát `ACTIVE`**. Hỗ trợ lọc `search` (escape LIKE `% _ \`), `faculty`, `major`, `academicYear` (`1..6`), `pricingTier` (`S/M/L`), `maxDurationMinutes` (`1..20`), `minRewardVnd` (`>= 0`), `eligibleOnly` (`boolean`), `sort` (`newest`, `reward_desc`, `duration_asc`, `deadline_asc`). Trả thưởng (`VND`), thời lượng, hạn, suất còn lại, điều kiện ngành/năm và trạng thái `acceptingParticipation`; **không trả `secretCompletionCode`, email tác giả hay ghi chú kiểm duyệt nội bộ**. |
| `GET /api/surveys/{id}` | Đã xác thực đầy đủ | Giữ tương thích ngược `SurveyResponse` và bổ sung các trường `remainingSlots`, `deadlinePassed`, `ownSurvey`, `eligibleByProfile`, `eligibilityReasons`, `acceptingParticipation`, `participationBlockReason`, `creatorDisplayName`, `researchGroupName`, `researchGroupAdvisor`. Khảo sát không `ACTIVE` trả `403 ACCESS_DENIED` với người không phải tác giả/admin MFA. |
| `GET /api/surveys/creator/dashboard` | **Chỉ chủ sở hữu** | KPI tổng hợp (`totalSurveys`, đếm theo 8 trạng thái, tổng mẫu công khai), số dư ví `SIMULATED`, tổng ngân sách đang tạm giữ trong `wallet_holds`, và danh sách khảo sát phân trang (`size <= 50`, lọc `status`, `search`). Giả mạo `?creatorId` khác principal trả `403 ACCESS_DENIED`. |
| `GET /api/surveys/creator/surveys/{id}` | **Chỉ chủ sở hữu** | Chi tiết vận hành riêng của người đăng (snapshot giá `P`/`R`/`F`, trạng thái/số dư hold, ghi chú duyệt, lý do từ chối, `secretCompletionCode`). Mọi người dùng khác — kể cả `ADMIN` hoặc khi khảo sát đang `ACTIVE` — đều nhận `403 ACCESS_DENIED`. |
| `GET /api/surveys/mine` | **Chỉ chủ sở hữu** | Giữ tương thích ngược `List<SurveyResponse>`; bổ sung kiểm tra `?creatorId` (khác principal trả `403 ACCESS_DENIED`). |
| `POST /api/surveys/{id}/submit` | Đã xác thực + `studentId == principal` | Khóa dòng `FOR UPDATE`, cưỡng chế `ACTIVE` (`409 SURVEY_NOT_ACTIVE`), chưa quá hạn (`409 SURVEY_DEADLINE_PASSED`), còn suất (`409 SURVEY_FULL`), không phải tác giả (`403 CREATOR_CANNOT_PARTICIPATE`), khớp điều kiện hồ sơ tự khai (`403 PROFILE_INCOMPLETE_FOR_TARGETING` / `403 TARGET_CRITERIA_NOT_MET`), chống làm ẩu (`400 SPEEDING_DETECTED`), **fail-closed nếu thiếu mã hoàn thành** (`409 COMPLETION_CODE_NOT_CONFIGURED`, sai/trống/`> 100` ký tự -> `400 INVALID_COMPLETION_CODE`, so sánh constant-time `MessageDigest.isEqual`) hoặc **thiếu/không đủ hold hợp lệ** (`409 SURVEY_HOLD_NOT_CONFIGURED` / `409 SURVEY_HOLD_NOT_ACTIVE` / `409 INSUFFICIENT_SURVEY_HOLD`). Chống nộp trùng nguyên tử qua `submissions (uk_survey_student)` (`409 ALREADY_SUBMITTED`, lưu `[VERIFIED]`) và quyết toán bút toán kép qua `LedgerService.settleSurveySubmissionFromHold(...)` (`DEBIT survey_free(creator) P = CREDIT student_available R + CREDIT platform_revenue F`, trừ đồng thời `wallets.pending_balance` và `wallet_holds.remaining_vnd` theo `P`, chuyển `SETTLED` khi `0`; thứ tự khóa `surveys -> wallets [id ASC] -> wallet_holds`). *(Ghi chú tương thích cũ: response vẫn giữ thứ tự `ApiResponse.ok(data, message)` lịch sử chờ thay thế ở S4-02.)* |

## 11. Hợp đồng Tạm dừng, Mở lại & Gia hạn khảo sát (S3-06)

Toàn bộ API yêu cầu **chủ sở hữu** khảo sát (`403 ACCESS_DENIED` cho mọi người dùng khác kể cả `ADMIN`), phiên xác thực đầy đủ (`401 UNAUTHORIZED` với khách, `403 MFA_REQUIRED` với `ROLE_ADMIN_MFA_PENDING`) và CSRF token hợp lệ. Toàn bộ thao tác ở chế độ **`J0`** (không thay đổi snapshot giá `P`/`R`/`F`, `targetResponses`, ví hay ngân sách tạm giữ trong `wallet_holds`).

| Method & Path | Quyền & Ràng buộc | Mô tả |
|---|---|---|
| `POST /api/surveys/{id}/pause` | Chỉ chủ sở hữu (CSRF) | Khóa `FOR UPDATE`, chuyển `ACTIVE -> PAUSED` khi chưa quá hạn (`409 SURVEY_NOT_ACTIVE` / `409 SURVEY_DEADLINE_PASSED`). Ghi `paused_at`, audit `SURVEY_PAUSED`. Khảo sát `PAUSED` lập tức ẩn khỏi `/api/surveys` và `/api/surveys/catalog`, chặn nộp mới (`409 SURVEY_NOT_ACTIVE`). |
| `POST /api/surveys/{id}/resume` | Chỉ chủ sở hữu (CSRF) | Khóa `FOR UPDATE`, chuyển `PAUSED -> ACTIVE` khi chưa quá hạn (`409 SURVEY_DEADLINE_PASSED`), còn suất (`409 SURVEY_FULL`), và hold `ACTIVE` còn đủ `remaining_vnd >= price_per_response` (`409 SURVEY_HOLD_NOT_CONFIGURED` / `409 SURVEY_HOLD_NOT_ACTIVE` / `409 INSUFFICIENT_SURVEY_HOLD`). Ghi `resumed_at`, audit `SURVEY_RESUMED`. |
| `POST /api/surveys/{id}/extend-deadline` | Chỉ chủ sở hữu (CSRF) | Body nghiêm ngặt `{ newDeadlineAt, reason? }` (`@JsonAnySetter` — mọi trường lạ như `targetResponses`, `totalBudget`, `pricePerResponse` bị từ chối **`400 UNSUPPORTED_FIELD`**). Chỉ áp dụng cho `ACTIVE`/`PAUSED` (`409 SURVEY_NOT_EXTENDABLE`), chưa quá hạn và chưa đầy mẫu. Bắt buộc `newDeadlineAt > deadline_at` (chuẩn hóa `ChronoUnit.MICROS`, `400 NEW_DEADLINE_MUST_BE_LATER`) và nằm trong `[opNow + 1h, opNow + 180d]` (`400 INVALID_DEADLINE`). Giữ nguyên snapshot giá cũ, số mẫu và hold; tăng `deadline_extension_count`, ghi `deadline_extended_at` và audit `SURVEY_DEADLINE_EXTENDED`. |

## 12. Participation, Attempt & TTL Slot Reservation (`S4-01`, `SIMULATED`)

Mọi mốc thời gian lấy từ PostgreSQL `clock_timestamp()` (chuẩn hóa `ChronoUnit.MICROS`) sau khi khóa. Chính sách mặc định: TTL `max(2 * duration_minutes, 15 phút)` cắt theo `survey.deadline_at` (yêu cầu còn `> 60s`), tối đa **2** lượt `ATT_STARTED` đồng thời/SV, **10** lượt bắt đầu/ngày (`Asia/Ho_Chi_Minh`), **3** lượt bắt đầu/(SV, khảo sát)/24h. Hết hạn hoặc tự hủy **không** reset quota.

| Endpoint | Quyền | Mô tả & mã lỗi chính |
|---|---|---|
| `POST /api/surveys/{id}/attempts/start` | SV đăng nhập (CSRF) | Body tùy chọn `{ idempotencyKey? }` (`@JsonAnySetter` từ chối trường lạ với `400 UNSUPPORTED_FIELD`). Tự giải phóng lượt quá hạn trước khi khóa; kiểm tra `ACTIVE`, không phải chủ khảo sát/nhóm (`403 CREATOR_CANNOT_PARTICIPATE`), chưa quá hạn, chưa nộp (`409 ALREADY_SUBMITTED`), chưa khóa mã (`403 PARTICIPATION_CODE_LOCKED`), chưa có lượt đang mở (`409 ACTIVE_ATTEMPT_ALREADY_EXISTS`), đủ điều kiện hồ sơ tự khai (`403 TARGET_CRITERIA_NOT_MET` / `PROFILE_INCOMPLETE_FOR_TARGETING`), còn suất trống thực (`409 SURVEY_FULL`), hạn mức đồng thời (`409 MAX_CONCURRENT_ATTEMPTS_REACHED`), hạn mức ngày (`429 DAILY_PARTICIPATION_LIMIT_REACHED`), hạn mức 24h theo khảo sát (`429 SURVEY_RETRY_LIMIT_REACHED`), hạn chót đủ xa (`409 SURVEY_DEADLINE_TOO_CLOSE`). Ghi sổ kép `ATTEMPT_RESERVE` (`DEBIT survey_free P / CREDIT attempt_reserved P`), giảm `wallet_holds.remaining_vnd` (giữ `status = ACTIVE`). |
| `GET /api/surveys/{id}/attempts/active` | SV đăng nhập | Trả đối tượng không null `{ hasActiveAttempt, attempt, serverNow, dailyStartsUsed, dailyStartsLimit, concurrentActiveCount, concurrentActiveLimit }` sau khi hết hạn inline các lượt quá hạn của chính SV. |
| `POST /api/surveys/{id}/attempts/{attemptId}/abandon` | Chính chủ lượt làm (CSRF) | Hủy lượt `ATT_STARTED` còn hạn (`ATT_ABANDONED`), ghi sổ kép `ATTEMPT_RELEASE` (`DEBIT attempt_reserved P / CREDIT survey_free P`), cộng trả `wallet_holds.remaining_vnd`; người khác gọi nhận `403 ACCESS_DENIED`; đã quá hạn nhận `409 ATTEMPT_EXPIRED`. Không reset quota ngày/24h. |
| `GET /api/participations/me` | SV đăng nhập | Lịch sử tối đa 50 lượt gần nhất của chính SV kèm `serverNow` và thống kê hạn mức ngày/đồng thời. |

## 13. Attempt-Backed Completion Code Submission (`S4-02`, `SIMULATED`)

Mã xác nhận hoàn thành đặt ở trang xác nhận cuối biểu mẫu ngoài — **không phải** mã OTP 6 số gửi qua email khi đăng nhập.

| Endpoint | Quyền | Mô tả & mã lỗi chính |
|---|---|---|
| `POST /api/surveys/{id}/attempts/{attemptId}/submit` | Chính chủ lượt làm (CSRF) | Body nghiêm ngặt `{ completionCode, idempotencyKey? }` (`@JsonAnySetter` từ chối trường lạ `400 UNSUPPORTED_FIELD`). Tiền kiểm định dạng `^[A-Za-z0-9_-]{6,100}$` (`400 INVALID_CODE_FORMAT`, **không** trừ lượt thử). Hỗ trợ `idempotencyKey` kèm HMAC-SHA256 fingerprint (`409 IDEMPOTENCY_CONFLICT` nếu khác mã). Chỉ nhận lượt `ATT_STARTED` còn hạn trên khảo sát `ACTIVE` hoặc `PAUSED` (`409 ATTEMPT_EXPIRED`, `403 PARTICIPATION_CODE_LOCKED`, `409 ALREADY_SUBMITTED`, `403 ACCESS_DENIED`). Sai mã đúng định dạng trừ bền vững 1 lượt trên ngân sách 5 lần (không reset qua abandon/retry); lần sai thứ 5 chuyển `ATT_CODE_LOCKED`, khóa `participations`, hoàn `attempt_reserved -> survey_free` và trả `403 PARTICIPATION_CODE_LOCKED`. Đúng mã: tính `elapsedSeconds` theo giờ server; `< min_duration_seconds` → `MANUAL_REVIEW` (`too_fast_flag=true`, `auto_approve_due_at=NULL`), ngược lại → `PENDING` (`auto_approve_due_at = opNow + 72h`). Ghi sổ kép `ATTEMPT_SUBMIT` (`JP`): `DEBIT attempt_reserved P = CREDIT student_pending R + CREDIT deferred_fee F`. Lưu `submissions.completion_code = '[VERIFIED]'`; không bao giờ trả `secretCompletionCode` trong API danh sách/chi tiết/nộp bài hoặc `audit_logs`. |

## 14. Submission Review, Independent Manual Review & Student History (`S4-03`, `SIMULATED`)

Thứ tự khóa chuẩn: `surveys FOR UPDATE` → `submissions FOR UPDATE` → `wallets (id ASC) FOR UPDATE` → `wallet_holds FOR UPDATE`. Mọi thao tác duyệt/từ chối dùng HMAC-SHA256 fingerprint với prefix miền `SUBMISSION-REVIEW-V1|`, fail-closed khi ngoài chế độ `SIMULATED` (`403 SIMULATED_MODE_REQUIRED`). Không bao giờ lưu câu trả lời biểu mẫu ngoài hoặc lộ `secretCompletionCode`.

| Endpoint | Quyền | Mô tả & mã lỗi chính |
|---|---|---|
| `GET /api/surveys/{surveyId}/submissions` | Chủ khảo sát hoặc Admin đã MFA | Danh sách phản hồi phân trang (mặc định ưu tiên `PENDING`/`MANUAL_REVIEW`), lọc `status`, tìm kiếm `search` (`attemptRef`/tên/MSSV), trả thống kê `pendingCount`, `manualReviewCount`, `approvedCount`, `rejectedCount`. Email sinh viên được che bớt; trả `attemptRef` để đối chiếu biểu mẫu ngoài. |
| `POST /api/surveys/{surveyId}/submissions/{submissionId}/approve` | Chủ khảo sát (CSRF) | Body `{ reviewNote?, idempotencyKey? }` (`@JsonAnySetter` chặn trường lạ). Chỉ duyệt `PENDING` (`403 MANUAL_REVIEW_ADMIN_ONLY` cho `MANUAL_REVIEW`, `409 SUBMISSION_ALREADY_REVIEWED` nếu đã xử lý). Idempotent replay `200 OK` cùng key + payload; `409 IDEMPOTENCY_CONFLICT` nếu lệch nội dung. Ghi sổ kép `SUBMISSION_APPROVE` (`JA`): `DEBIT student_pending R + DEBIT deferred_fee F = CREDIT student_available R + CREDIT platform_revenue F`, tăng `surveys.current_responses` thêm `1`. |
| `POST /api/surveys/{surveyId}/submissions/{submissionId}/reject` | Chủ khảo sát (CSRF) | Body `{ reasonCode, reason, idempotencyKey? }`. `reasonCode` thuộc `MISSING_EXTERNAL_RESPONSE`, `FAILED_ATTENTION_CHECK`, `DUPLICATE_OR_LOW_EFFORT`, `SUSPECTED_FRAUD`, `OTHER`; `reason` bắt buộc 10–500 ký tự. Ghi sổ kép `SUBMISSION_REJECT` (`JR`): `DEBIT student_pending R + DEBIT deferred_fee F = CREDIT rejection_reserve P` — **không** ghi thưởng khả dụng, **không** thu phí, giữ nguyên suất và `wallet_holds.status = ACTIVE` trong **3 ngày làm việc** (`Asia/Ho_Chi_Minh`, bỏ T7/CN). |
| `GET /api/admin/submissions` | Admin đã MFA | Hàng chờ kiểm duyệt phản hồi (mặc định `MANUAL_REVIEW`, hỗ trợ `PENDING`/`APPROVED`/`REJECTED`/`ALL`), lọc theo `surveyId`/`search`. |
| `POST /api/admin/submissions/{submissionId}/approve` | Admin độc lập đã MFA (CSRF) | Chỉ duyệt `MANUAL_REVIEW` (`409 SUBMISSION_NOT_IN_MANUAL_REVIEW` cho `PENDING`). Chặn xung đột lợi ích (`403 ADMIN_CONFLICT_OF_INTEREST`) nếu admin là `creator_id`, `student_id`, hoặc chủ nhóm nghiên cứu. |
| `POST /api/admin/submissions/{submissionId}/reject` | Admin độc lập đã MFA (CSRF) | Từ chối `MANUAL_REVIEW` với `reasonCode` + `reason` (10–500 ký tự), bút toán `JR` giữ `rejection_reserve` và cửa sổ khiếu nại 3 ngày làm việc. |
| `GET /api/submissions/me` | SV đăng nhập | Lịch sử phản hồi của chính SV kèm snapshot ví `walletAvailableVnd`, `walletPendingVnd` (chưa được rút), `walletTotalEarnedVnd`, `releaseMode`, lý do từ chối và `appealDeadlineAt`. Không lộ `secretCompletionCode`. |

## 15. Atomic Settlement Hardening, Separated Pending Buckets & Ledger Reconciliation (`S4-04`, `SIMULATED`)

Migration `V17` bổ sung cột `ledger_journals.submission_id` và partial unique index `uk_ledger_journals_submission_final_decision` (chặn tuyệt đối quyết toán duyệt/từ chối lần hai ở tầng PostgreSQL). Các xung đột unique index đồng thời (`uk_submissions_review_actor_idem`, `uk_ledger_journals_submission_final_decision`) được ánh xạ sang `409 IDEMPOTENCY_CONFLICT` / `409 SUBMISSION_ALREADY_REVIEWED`.

- `WalletSummaryResponse` (`GET /api/wallet/me`, `GET /api/wallet/{userId}`) và `StudentSubmissionHistoryResponse` (`GET /api/submissions/me`) bổ sung 3 trường tách bạch từ sổ cái `SIMULATED`:
  - `studentPendingRewardVnd` (`student_pending` — thưởng chờ duyệt, **không được rút**)
  - `studentWithdrawingVnd` (`student_withdrawing` — đang giữ chờ chi trả)
  - `creatorSurveyEscrowVnd` (`survey_free + attempt_reserved` — ngân sách khảo sát đang tạm giữ)
- `POST /api/wallet/{userId}/withdraw` kiểm tra `assertSimulatedBookOnly(releaseMode)` fail-closed trước mọi xử lý và chặn rút tiền đang chờ duyệt (`400 INSUFFICIENT_BALANCE`).

| Endpoint | Quyền | Mô tả |
|---|---|---|
| `GET /api/admin/ledger/reconciliation` | Admin đã MFA | Chỉ đọc (`@Transactional(readOnly = true)`), trả tổng `totalDebitVnd`, `totalCreditVnd`, `balanced`, `unbalancedJournalCount`, số dư ròng từng tài khoản sổ cái (`accountNetBalancesVnd`), đối chiếu chéo với `SUM(wallets.available_balance)`, `SUM(wallets.pending_balance)`, `SUM(wallet_holds.remaining_vnd WHERE status='ACTIVE')` và cờ tổng `allInvariantsMatch`. |
