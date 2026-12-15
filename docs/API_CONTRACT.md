# REST API — kiểm kê prototype, chưa phải hợp đồng production

> **CẢNH BÁO:** Đây là mô tả code hiện có qua đọc tĩnh, không phải đặc tả an toàn để triển khai production. Các API khảo sát/ví đang `permitAll`, nhận ID từ client và có nguy cơ lộ dữ liệu/secret. Không dùng với tiền thật, dữ liệu cá nhân thật hoặc mở Internet. Smoke local mới kiểm `/api/auth/me` không token (401), `/api/surveys` (200) và management paths qua nginx (404); các luồng ghi tiền/OTP chưa được kiểm chứng. Cập nhật tài liệu này không đổi API hay sửa lỗi code.

Baseline đích và các quyết định chưa chốt: [ADR-001](ADR_001_TECHNICAL_BASELINE.md), [ARCHITECTURE.md](ARCHITECTURE.md). Xem [kiểm kê S1-01](REPOSITORY_AUDIT.md) và [runbook](ENVIRONMENTS.md). Swagger chỉ bật ở dev tại `/swagger-ui.html` và `/v3/api-docs`, tắt ở staging/prod và không proxy qua web; annotation có thể mô tả quá mức triển khai, không thay thế kiểm tra code/test.

Các đường dẫn nguồn Java dưới đây tương đối với `server/src/main/java/vn/edu/hcmue/nckh/`.

## 1. Protocol hiện có và ranh giới bảo mật

- Backend phát bearer JWT sau verify OTP; request có thể gửi `Authorization: Bearer <token>`. `auth/JwtService.java` và `config/JwtAuthFilter.java` xử lý chữ ký/hạn token và tìm user theo email.
- `config/SecurityConfig.java` permitAll `/api/auth/**`, `/api/surveys/**`, `/api/wallet/**`, Swagger, H2 console và riêng health/probes của Actuator (không phải mọi management endpoint); tắt CSRF và frame options. PermitAll không bảo đảm mọi request thành công, nhưng **không có hàng rào xác thực/ownership chung** cho các API này.
- `/api/auth/me` tự kiểm principal. Các ID `creatorId`, `studentId`, `userId` ở API khác không được controller buộc khớp principal; không được coi query/path ID là danh tính đã xác thực.
- Frontend `src/App.tsx` hiện dùng fixtures/in-memory, chưa tích hợp các endpoint dưới đây. MSAL popup/harness không phải phiên ứng dụng backend.
- Giữ bearer JWT là protocol chuyển tiếp. Thu hồi phiên, trạng thái khóa tài khoản, refresh/logout, nơi lưu credential trên trình duyệt và CSRF còn mở ở S2-02. Không khẳng định HttpOnly/Secure/SameSite hoặc bảo vệ CSRF đã có.

## 2. Tổng quan endpoint đã có trong controller

“Có” chỉ nghĩa là có handler/service trong source, không nghĩa đã kiểm thử hay hoàn thành FR.

| Method / path | Input hiện có | Hành vi / giới hạn hiện tại | Nguồn |
|---|---|---|---|
| `POST /api/auth/send-otp` | JSON `email` | *(S1-05 + S2-01)* Chuẩn hóa và kiểm tra đúng miền `@student.hcmue.edu.vn` (`StudentEmailValidator`, chặn ký tự điều khiển/Unicode ngoài ASCII); khóa advisory PostgreSQL tuần tự (`GLOBAL → IP → EMAIL`) + partial unique index đảm bảo chỉ 1 mã active; rate limit phân tầng lưu tại `otp_rate_limit_events` (cooldown 60s/email, 5 lần/giờ/email, 15 lần/giờ/IP, 200 lần/giờ toàn hệ thống; dùng `server.forward-headers-strategy=native` chống giả mạo `X-Forwarded-For`); lưu HMAC-SHA256 + nonce theo `clock_timestamp()`; gửi SMTP ngoài transaction và **fail-closed** (`503 MAIL_DELIVERY_FAILED` / `403 RECIPIENT_NOT_ALLOWLISTED`, đánh dấu `invalidated_at` thay vì xóa bản ghi, không log OTP). Trả `SendOtpResponse { email, expiresInSeconds, resendCooldownSeconds }`. | `auth/AuthController.java`, `auth/ClientIpResolver.java`, `auth/OtpService.java`, `auth/OtpAttemptService.java`, `mail/MailService.java` |
| `POST /api/auth/verify-otp` | JSON `email`, `otpCode`, `fullName` tùy chọn | *(S1-05 + S2-01)* Rate limit theo IP (`20 lần/15 phút/IP`, `429 RATE_LIMIT_EXCEEDED`); tiêu thụ OTP một lần nguyên tử theo `clock_timestamp()`, giữ bền bộ đếm sai (`REQUIRES_NEW`, tối đa 3 lần). Toàn bộ lỗi xác minh (không tìm thấy, hết hạn, sai mã, vượt số lần, đã dùng) trả thống nhất **`400 OTP_VERIFICATION_FAILED`** kèm so sánh HMAC giả thời gian hằng khi thiếu challenge để không lộ tồn tại tài khoản/challenge. Tạo/lấy user chỉ theo email chuẩn hóa (**không** tự suy MSSV/khoa/năm hay nâng trust whitelist); cấp JWT chuyển tiếp (`trustLevel = 1`). | `auth/AuthController.java`, `auth/ClientIpResolver.java`, `auth/OtpService.java`, `auth/OtpAttemptService.java`, `user/UserService.java` |
| `GET /api/auth/me` | Bearer JWT | Trả `AuthResponse`, `token: null`; controller trả 401 nếu principal null. FE giữ JWT trong bộ nhớ RAM (`src/services/auth/authApi.ts`), chưa dùng cookie/thu hồi phiên (chờ S2-02). | `auth/AuthController.java` |
| `GET /api/surveys` | Không có filter/pagination trong handler | Danh sách entity có status `ACTIVE`; không phải danh sách đã kiểm duyệt. | `survey/SurveyController.java`, `survey/SurveyService.java` |
| `GET /api/surveys/{id}` | Path `id` | Trả entity theo ID, không lọc visibility/ownership; entity có getter `secretCompletionCode`. | `survey/SurveyController.java`, `survey/Survey.java` |
| `POST /api/surveys` | Query `creatorId`, JSON `CreateSurveyRequest` | Giá hardcode, giữ ngân sách ngay, tự `ACTIVE`, trả entity. Không có bước phê duyệt. | `survey/SurveyController.java`, `survey/SurveyService.java` |
| `POST /api/surveys/{id}/submit` | Query `studentId`, `completionCode`, `durationSeconds` | So trạng thái/counter/thời gian client/mã; tăng mẫu và cộng thưởng available ngay. Chưa có submission/review/uniqueness đầy đủ. | `survey/SurveyController.java`, `survey/SurveyService.java` |
| `GET /api/wallet/{userId}` | Path `userId` | Lấy **hoặc tạo** ví rồi trả số dư và transactions; GET có side effect, chưa kiểm ownership. | `wallet/WalletController.java`, `wallet/WalletService.java` |
| `POST /api/wallet/{userId}/topup` | Query `amount`; `referenceCode`, `description` tùy chọn | **Mô phỏng:** cộng số dư và ghi transaction. Không phải webhook đã xác thực/idempotent hay nạp tiền thật. | `wallet/WalletController.java`, `wallet/WalletService.java` |
| `POST /api/wallet/{userId}/withdraw` | Query `amount`, `bankInfo` | Kiểm mức tối thiểu 30.000/số dư, trừ available, ghi transaction. Thông báo “thứ Sáu” không chứng minh có queue/batch chi trả. | `wallet/WalletController.java`, `wallet/WalletService.java` |

## 3. Payload và response hiện có

### Request tạo khảo sát

`survey/dto/CreateSurveyRequest.java` nhận: `title`, `description`, `externalFormUrl`, `durationMinutes`, `targetResponses`, `targetFaculty`, `targetBatch`, `secretCompletionCode`. Validation hiện có yêu cầu title/form URL không rỗng, thời lượng >= 1, số mẫu >= 10; không coi đây là kiểm tra URL/eligibility đầy đủ. Không suy ra targetFaculty/targetBatch là dữ liệu SV đã xác minh.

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

Hai handler `submit` và `withdraw` vẫn còn đảo thứ tự `(data, message)` và sẽ được thay thế ở Sprint 4–5. Verify/create/topup dùng đúng thứ tự `(data, message)`.

### Các response không được diễn giải là chứng thực/an toàn

- Verify và me trả `AuthResponse` có các trường `userId`, `email`, `fullName`, `mssv`, `batch`, `academicYear`, `facultyName`, `role`, `trustLevel`, `trustLevelDescription`; verify thêm token, me đặt token null. Các trường hồ sơ/trust hiện dựa parser/whitelist; **không chứng minh SV chính thức**. Target phải bỏ suy đoán/chứng thực sai, chưa chốt response DTO thay thế.
- Survey trả entity trực tiếp, bao gồm getter của `secretCompletionCode`; không dùng response này làm DTO công khai. Cần response DTO loại secret và kiểm quyền trước khi tích hợp thật.
- Wallet GET trả `walletId`, `userId`, `availableBalance`, `pendingBalance`, `totalEarned`, `recentTransactions` theo `wallet/dto/WalletResponse.java`; topup trả entity Wallet. Tên trường không chứng minh ledger bất biến hoặc settlement cân bằng.
- `ApiResponse.error(message, errorCode)` là envelope lỗi; chưa có xác minh rằng mọi lỗi security/validation/runtime đều đồng nhất. Không coi ví dụ 200 là bảo đảm nhận thư, được kiểm duyệt hay thanh toán thành công.

## 4. Mục tiêu cần triển khai, không phải API đã tồn tại

| Chủ đề | Đích / task tiếp theo |
|---|---|
| Email / OTP | Chỉ chứng minh hộp thư đúng miền; không suy MSSV/khoa/năm, không whitelist trust chính thức. HMAC secret server, ràng buộc email/mục đích/challenge, mã mới vô hiệu mã cũ, một lần nguyên tử; rate limit và không log OTP. Lỗi gửi fail closed. Chờ S1-05/S2-01; code hiện SHA-256, log mã/nuốt lỗi gửi. |
| Phiên / quyền | Buộc tài nguyên vào principal và quyền/trạng thái tài khoản, thu hồi phiên; browser storage/CSRF chờ S2-02. Không tự chuyển bearer sang cookie trong tài liệu này. |
| Kiểm duyệt | Khảo sát mới chờ duyệt, không tự ACTIVE; tên trạng thái, thứ tự giữ ngân sách và endpoint duyệt chờ thiết kế. Hành vi code hiện giữ tiền/ACTIVE không thay đổi. |
| Tham gia / review | Chưa có handler start, review, tự duyệt 72 giờ, khiếu nại hoặc đóng/hoàn dư đầy đủ. Không coi các endpoint ví dụ trong PRD là đã triển khai. Giữ suất/TTL, cạnh tranh, mốc 72 giờ, close và dispute/settlement phải chốt ở S1-03. |
| Tiền | Chỉ số dư/nạp/rút mô phỏng, tiền thật bị chặn theo baseline. Cần ledger/settlement, chống ghi đôi, idempotency và kiểm thử PostgreSQL; chưa có chứng cứ hoàn chỉnh. |

Mọi thay đổi method/path, DTO, status hoặc protocol sau khi chốt phải có code/test và kế hoạch tương thích riêng. ADR này không phê duyệt hoãn P1; việc hoãn vẫn cần chủ dự án chấp thuận. Phạm vi hạ tầng và bằng chứng kiểm thử được ghi riêng trong [runbook](ENVIRONMENTS.md).
