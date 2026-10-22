# Kiến Trúc Hệ Thống (Package-by-Feature Architecture)

## 1. Nguyên Tắc Thiết Kế (Package-by-Feature)

Dự án tuân thủ mô hình **Package-by-Feature (Đóng gói theo tính năng nghiệp vụ)**:

```text
vn.edu.hcmue.nckh/
├── auth/    -> Quản lý xác thực: Controller, OtpService, JwtService, OtpEntity, DTOs
├── user/    -> Hồ sơ sinh viên: User Entity, StudentEmailParser, NameNormalizer, UserService
├── trust/   -> Động cơ phân cấp tin cậy Cấp 0 - 3, Whitelist Khoa KHGD
├── survey/  -> Sàn khảo sát hai phía: Survey Entity, Pricing Calculator, SurveyService
├── wallet/  -> Ví tiền & Sổ cái bất biến (Immutable Ledger): Wallet, Transaction, Escrow
├── mail/    -> Dịch vụ gửi email (SMTP Outlook)
├── config/  -> Cấu hình Security, CORS, JWT Filter, Swagger OpenAPI
└── common/  -> DTO dùng chung (ApiResponse), Global Exception Handler
```

### Quy tắc giao tiếp liên module (Inter-feature Communication Rule):
1. Mỗi feature tự chứa `Controller`, `Service`, `Entity`, `Repository`, và `DTO` của riêng nó.
2. Một feature **CHỈ ĐƯỢC PHÉP gọi Service của feature khác**, tuyệt đối **KHÔNG chạm vào Repository hoặc Entity nội bộ của feature khác**.
   * *Ví dụ:* `SurveyService` khi cần tạm giữ tiền khảo sát sẽ gọi `WalletService.holdBudget()`, không truy vấn trực tiếp `WalletRepository`.

---

## 2. Luồng Nghiệp Vụ Chính (Core Workflows)

### Luồng 1: Xác thực OTP qua Outlook (Option B)
```mermaid
sequenceDiagram
    autonumber
    actor SV as Sinh viên
    participant FE as Frontend React
    participant Auth as AuthController
    participant OTP as OtpService
    participant Mail as MailService
    participant User as UserService

    SV->>FE: Nhập email 49.01.104.056@student.hcmue.edu.vn
    FE->>Auth: POST /api/auth/send-otp
    Auth->>OTP: generateAndSendOtp(email)
    OTP->>OTP: Kiểm tra regex MSSV & Domain trường
    OTP->>OTP: Sinh mã 6 số & Lưu hash SHA-256 (hạn 5p)
    OTP->>Mail: sendOtpMail(email, otpCode)
    Mail-->>SV: Gửi email vào hộp thư Outlook
    SV->>FE: Nhập mã 6 số (ví dụ: 849201)
    FE->>Auth: POST /api/auth/verify-otp
    Auth->>OTP: verifyOtp(email, otpCode)
    Auth->>User: getOrCreateStudentUser(email)
    Auth-->>FE: Cấp JWT Token + Hồ sơ SV (Cấp 1 hoặc Cấp 2)
```

### Luồng 2: Tạo Khảo Sát & Tạm Giữ Ngân Sách (Escrow)
```mermaid
sequenceDiagram
    autonumber
    actor Creator as Nhóm NCKH
    participant Survey as SurveyService
    participant Wallet as WalletService
    participant DB as Sổ Cái Bất Biến (Ledger)

    Creator->>Survey: Tạo khảo sát: 200 mẫu, 5 phút
    Survey->>Survey: Tính giá: 200 mẫu * 5.000đ = 1.000.000đ
    Survey->>Wallet: holdBudget(creatorId, 1.000.000đ)
    Wallet->>Wallet: Trừ số dư khả dụng, cộng số dư tạm giữ
    Wallet->>DB: Ghi giao dịch HOLD_BUDGET vào Transactions
    Survey->>DB: Lưu Survey ở trạng thái ACTIVE
```
