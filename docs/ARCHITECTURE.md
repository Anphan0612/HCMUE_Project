# Kiến trúc — hiện trạng prototype và mô hình đích

> **S1-02 Partial, chỉ cập nhật tài liệu.** Các luồng đích bên dưới chưa được triển khai đầy đủ. Không dùng tài liệu này làm bằng chứng hệ thống an toàn hoặc đã sẵn sàng production.

Baseline và quyết định còn mở: [ADR-001](ADR_001_TECHNICAL_BASELINE.md). API hiện có: [API_CONTRACT.md](API_CONTRACT.md). Xem [kiểm kê S1-01](REPOSITORY_AUDIT.md), [môi trường và bằng chứng local](ENVIRONMENTS.md). PRD và sprint tracking không được sửa trong thay đổi này.

## 1. Stack và cấu trúc hiện có

- React 19 / TypeScript / Vite / Tailwind (`../package.json`); tám trang điều hướng bằng state, fixtures và thao tác in-memory (`../src/App.tsx`), chưa nối API nghiệp vụ.
- Java 21 / Spring Boot 3.4.3 (`../server/pom.xml`), REST, JPA; package theo feature trong `server/src/main/java/vn/edu/hcmue/nckh/`:

```text
auth/    OTP, JWT, controller và DTO xác thực
user/    Hồ sơ và parser suy đoán dữ liệu từ email (cần thay đổi)
trust/   Whitelist/trust level prototype (không là chứng cứ SV chính thức)
survey/  Entity, service, repository, controller và DTO tạo khảo sát
wallet/  Số dư và transaction prototype
mail/    Adapter gửi thư hiện tại
config/  Security, CORS, JWT filter, OpenAPI
common/  ApiResponse và exception
```

- PostgreSQL 16 Docker + Flyway cho dev/staging; cấu hình chung dùng Hibernate `validate`, Flyway bật và H2 console tắt. Trước thay đổi, profile **dev** dùng H2/create-drop/Flyway tắt, còn prod đã dùng PostgreSQL. H2 hiện chỉ là test dependency. Compose yêu cầu chọn profile và project riêng, không hardcode prod. Xem runbook để chạy và kiểm chứng.

## 2. Ranh giới module đích và vi phạm hiện tại

Modular monolith gồm Identity (`auth`, `user`), Survey, Wallet/Ledger, Moderation, CMS; mail là adapter. Moderation/CMS chưa được khẳng định đã triển khai.

**Quy tắc đích:** module sở hữu entity/repository của mình; liên module chỉ qua service contract/DTO. Controller trả response DTO, không expose entity hay secret. Đây là mục tiêu refactor, không phải quy tắc đã được cưỡng chế.

**Hiện trạng:** `AuthController`, `JwtService`, `JwtAuthFilter`, `TrustEngineService` dùng trực tiếp entity `user.User`; `SurveyController` trả `Survey` có `secretCompletionCode`; topup trả entity `Wallet`. `SurveyService` đã gọi `WalletService` nhưng điều này không chứng minh toàn bộ module đã tách đúng hoặc sổ cái đã bất biến.

## 3. Xác thực — hiện trạng chưa an toàn

Nguồn: `auth/OtpService.java`, `auth/AuthController.java`, `mail/MailService.java`, `user/UserService.java`, `trust/TrustEngineService.java` dưới package gốc nêu trên.

Hiện OTP dùng SecureRandom và SHA-256 không khóa, đọc challenge chưa verified rồi đánh dấu bằng save; chưa có tiêu thụ một lần nguyên tử/vô hiệu mã cũ rõ ràng. Mail log mã và nuốt lỗi SMTP. Tạo user suy ra MSSV/khóa/năm/khoa từ email rồi đánh giá whitelist trước khi cấp JWT. Đây là **prototype cần thay**, không phải luồng bảo mật được duyệt.

### Luồng OTP đích — chờ S1-05 / S2-01

```mermaid
sequenceDiagram
    actor SV as Người dùng
    participant FE as React
    participant Identity as Identity
    participant Mail as Adapter email
    participant DB as PostgreSQL
    SV->>FE: Nhập email trường
    FE->>Identity: Yêu cầu OTP
    Identity->>Identity: Parse email, đúng miền, rate limit
    Identity->>DB: Challenge HMAC, hạn dùng, vô hiệu mã cũ
    Identity->>Mail: Gửi từ tên miền chủ dự án
    alt Gửi thất bại
        Identity->>DB: Vô hiệu challenge lỗi
        Identity-->>FE: Không báo gửi thành công, không bypass
    else Nhà cung cấp chấp nhận gửi
        Identity-->>FE: Phản hồi không tiết lộ tài khoản tồn tại
        SV->>FE: Nhập mã nhận trong hộp thư
        FE->>Identity: Xác minh mã
        Identity->>DB: Kiểm tra và tiêu thụ một lần nguyên tử
        Identity-->>FE: Chỉ cấp phiên khi xác thực thành công
    end
```

Diagram biểu diễn yêu cầu đích, không chốt thứ tự commit/gửi hoặc cơ chế lock cụ thể; task triển khai phải bảo đảm fail closed và kiểm thử concurrency/lỗi gửi. Không ghi OTP vào log; HMAC gắn email chuẩn hóa, mục đích/challenge và dùng secret server. Cần giới hạn email/IP/tổng lưu lượng và lưu bền số lần thử sai dù trả lỗi.

Email chỉ chứng minh quyền truy cập hộp thư, không xác nhận đang học, khoa/ngành/năm học hay quyền đăng/admin. Hồ sơ do người dùng khai báo, không dùng whitelist để tự nhận chứng thực từ trường. Microsoft SSO là tùy chọn, không phụ thuộc ra mắt.

### Phiên — protocol chuyển tiếp, S2-02 chưa chốt

Backend hiện dùng bearer JWT, `JwtAuthFilter` đọc `Authorization`, `SecurityConfig` stateless, tắt CSRF và permitAll các API auth/survey/wallet. `/auth/me` tự trả 401 nếu thiếu principal, không đồng nghĩa các API khác đã được bảo vệ. Chưa có cơ chế thu hồi phiên hoàn chỉnh.

Giữ bearer JWT như hiện trạng chuyển tiếp, không tuyên bố đã có cookie HttpOnly. S2-02 phải chốt lưu credential trên trình duyệt, refresh/logout/thu hồi khi khóa tài khoản, quyền sở hữu tài nguyên và chiến lược CSRF theo transport; chưa chọn localStorage/sessionStorage hay cookie làm giải pháp đích. SessionStorage MSAL của frontend không phải phiên backend. Admin cần cấp quyền riêng và MFA theo PRD, chưa là tính năng hoàn tất.

## 4. Khảo sát và ví — phân biệt prototype với đích

| Luồng | Hiện trạng | Đích / việc chưa chốt |
|---|---|---|
| Tạo khảo sát | `SurveyService.createSurvey()` báo giá hardcode, giữ tiền ngay, đặt `ACTIVE`; entity cũng mặc định `ACTIVE` | Chờ kiểm duyệt trước hiển thị (FR-40), không autoACTIVE; tên trạng thái và thứ tự giữ tiền chờ S1-03. |
| Nộp phản hồi | Tin `studentId`/thời gian client, so mã, tăng counter và cộng available ngay | Server kiểm quyền/giữ suất/thời gian, chống trùng, duyệt/từ chối và settlement; quy tắc cạnh tranh còn mở. |
| Nạp/rút | Topup cộng số dư; withdraw trừ số dư và ghi transaction | Chỉ mô phỏng; chưa chứng minh webhook thật, idempotency, lô thứ Sáu hay đối soát. |

**Chỉ mô phỏng; tiền thật bị chặn bởi baseline**, chưa khẳng định code có công tắc cưỡng chế. Transaction hiện có không chứng minh an toàn tranh chấp, settlement cân bằng hay ledger bất biến. Không giữ lại diagram autoACTIVE/escrow như mô tả luồng đúng.

[Workflow revision 2](WORKFLOW_STATE_MACHINE.md), [bảng chuyển trạng thái](WORKFLOW_TRANSITIONS.md) và [chart of accounts](LEDGER_ACCOUNTING_MODEL.md) đã đề xuất participation/attempt/submission, giữ cả suất/P tới khiếu nại cuối, không đếm đôi pending và recovery có nguồn. Đây là bản sửa sau review, **chưa được duyệt hoặc triển khai**; không dùng tài liệu cũ làm hợp đồng S4/S5 đã chốt. Các ngoại lệ 72 giờ/FR-06 và chính sách tài chính còn cần chủ dự án/kế toán/pháp lý xác nhận.

## 5. Môi trường và phạm vi công việc còn lại

Compose dev/staging đã có project/network/volume riêng theo tên môi trường, DB/user/secret bắt buộc, PostgreSQL/migration và không publish DB lên host. Script kiểm tra config và smoke local đã chạy; chưa có staging HTTPS hạn chế truy cập được triển khai. Production chỉ ở bước thiết kế, không có quyết định launch.

[Runbook](ENVIRONMENTS.md) ghi thay đổi hạ tầng, lệnh tái lập và giới hạn evidence; [spike PostgreSQL](POSTGRES_TRANSACTION_SPIKE.md) không thay thế ledger hoàn chỉnh. Backup/restore, CI remote và staging chưa được nghiệm thu. P1 (FR-16, ví điện tử nếu đã có ngân hàng, trình bày nâng cao/realtime) chỉ là đề xuất hoãn cần chủ dự án chấp thuận, không tự loại khỏi PRD.
