# ADR-001 — Baseline kỹ thuật và ranh giới MVP mô phỏng

- **Phạm vi:** E01 / S1-02, hoàn thành một phần ở mức tài liệu; không thay đổi hành vi code.
- **Trạng thái:** chọn baseline kỹ thuật theo stack hiện có; các mục tiêu bảo mật chưa được triển khai, các quyết định nghiệp vụ mở chưa được phê duyệt bởi ADR này.
- **Liên quan:** [Kiến trúc](ARCHITECTURE.md), [API prototype](API_CONTRACT.md), [kế hoạch sprint](AGILE_SPRINT_PLAN.md). [Kiểm kê repo](REPOSITORY_AUDIT.md) là baseline S1-01; [runbook](ENVIRONMENTS.md) ghi phần hạ tầng đã triển khai và bằng chứng kiểm thử; [state machine revision 2](WORKFLOW_STATE_MACHINE.md), [bảng chuyển trạng thái](WORKFLOW_TRANSITIONS.md), [chart of accounts](LEDGER_ACCOUNTING_MODEL.md) và [gate form/tiền](GATES_EXTERNAL_FORM_MONEY.md) ở dạng đề xuất sau review, chưa được phê duyệt làm hợp đồng S4/S5.

## 1. Bối cảnh và quyết định stack

PRD §7 còn nêu Angular/ASP.NET Core (Java là phương án thay thế), trong khi roadmap S1 và repo đã theo React/Java. Giữ stack hiện có, không mở migration framework trong S1-02:

| Thành phần | Baseline được chọn | Bằng chứng hiện có / giới hạn |
|---|---|---|
| Frontend | React 19, TypeScript, Vite; Tailwind | `../package.json`, `../src/main.tsx`, `../vite.config.ts`. Điều hướng bằng state, dữ liệu fixture; chưa tích hợp API nghiệp vụ. |
| Backend | Java 21, Spring Boot 3.4, REST, modular monolith | `../server/pom.xml` khai báo Java 21 / Spring Boot 3.4.3; package theo feature, chưa tuân thủ đầy đủ ranh giới module. |
| Database | PostgreSQL 16 qua Docker, schema qua Flyway | `../docker-compose.yml`, `../server/src/main/resources/db/migration/`. Smoke test PostgreSQL 16.13/Flyway/Hibernate đã chạy local qua Docker; chưa có deploy staging. |
| H2 | Chỉ cho unit test cô lập nếu cần DB; không dùng cho dev/staging hoặc kiểm chứng transaction PostgreSQL | Dependency đã giới hạn scope `test`; trước thay đổi, `application-dev.yml` dùng H2/create-drop và tắt Flyway. Dev hiện dùng PostgreSQL/Flyway/validate như staging. |

PRD không được sửa trong thay đổi này. Việc đồng bộ văn bản PRD cần chủ tài liệu xử lý riêng; không tuyên bố S1-02 đã hoàn tất.

## 2. Mô hình module đích, không phải mô tả đã đạt

Một backend modular monolith, chia Identity (`auth`, `user`), Survey, Wallet/Ledger, Moderation, CMS; `mail` là adapter gửi thư, `config`/`common` là hỗ trợ kỹ thuật. Moderation/CMS là module đích, không khẳng định đã có triển khai.

- Mỗi module sở hữu entity, repository và transaction nghiệp vụ của nó. Giao tiếp liên module qua service contract và DTO, không lộ entity/repository nội bộ; controller trả response DTO có chủ đích.
- Hiện `AuthController`, `JwtService`, `JwtAuthFilter`, `TrustEngineService` dùng trực tiếp `user.User`; `SurveyController` trả entity `Survey` có getter của `secretCompletionCode`; `WalletController` trả entity ở topup. Các ví dụ này **vi phạm mục tiêu**, chưa được refactor trong ADR.
- Sổ cái bất biến, settlement đồng thời, chống ghi đôi và kiểm thử tranh chấp ngân sách vẫn là yêu cầu đích, không được suy ra chỉ từ `@Transactional` hoặc bảng `transactions`.

## 3. Danh tính và quyền truy cập đích

OTP chỉ chứng minh quyền truy cập hộp thư tại thời điểm xác thực. Backend phải phân tích địa chỉ, chuẩn hóa thống nhất và kiểm tra miền chính xác `student.hcmue.edu.vn`; không suy ra MSSV, ngành/khoa, khóa, năm học hay tình trạng SV chính thức từ local-part.

MSSV/ngành/năm học là dữ liệu tự khai báo và phải được ghi nhận đúng mức tin cậy. Không dùng whitelist mẫu hoặc cơ chế trust level để tuyên bố trường xác nhận tình trạng đang học. Không mặc định quyền đăng khảo sát/admin từ email; admin được cấp riêng và cần MFA theo PRD. Microsoft SSO chỉ là mở rộng tùy điều kiện, không là phụ thuộc ra mắt MVP; ứng dụng không thu mật khẩu Microsoft.

**Hiện trạng chưa đổi:** `UserService` gọi `StudentEmailParser` để suy ra hồ sơ; `TrustEngineService` nâng mức theo whitelist; frontend còn harness mô phỏng. Cần thay đổi và kiểm thử riêng, không diễn giải các trường API hiện tại là thông tin đã xác minh.

## 4. OTP an toàn — mục tiêu S1-05 / S2-01

Chưa triển khai trong thay đổi tài liệu này:

- Sinh mã bằng CSPRNG; lưu HMAC bằng khóa bí mật server, gắn email chuẩn hóa, mục đích và challenge; hạn dùng ngắn theo PRD (đề xuất 5 phút), mã mới vô hiệu mã cũ.
- Tiêu thụ OTP **một lần nguyên tử** bằng khóa/conditional update và transaction phù hợp; hai request đồng thời không được cùng thành công. Chốt cơ chế cụ thể cùng kiểm thử concurrency ở task triển khai.
- Giới hạn gửi/thử theo email/IP và tổng lưu lượng; số lần thử sai phải được lưu bền vững ngay cả khi trả lỗi. Phản hồi không tiết lộ tài khoản tồn tại.
- Gửi thư lỗi hoặc thiếu cấu hình phải **fail closed**: không báo đã gửi thành công, không để challenge lỗi có thể dùng, không bypass xác thực. Không ghi OTP vào log ở bất kỳ môi trường nào.

**Lệch hiện có:** `OtpService` hash SHA-256 không khóa, đọc bản ghi rồi đánh dấu verified mà chưa có cơ chế tiêu thụ nguyên tử; chưa vô hiệu rõ mã cũ. `MailService` log OTP và nuốt lỗi SMTP. `BusinessException` là runtime exception nên cần kiểm thử nguy cơ rollback số lần thử sai trong transaction. Không xem các giới hạn ghi trong code là đã kiểm chứng hiệu lực.

## 5. Phiên và protocol chuyển tiếp — còn mở S2-02

Giữ ghi nhận **bearer JWT** hiện có (`Authorization: Bearer ...`) làm protocol chuyển tiếp, không tự chuyển sang cookie trong tài liệu này. `JwtService` phát token có hạn; `JwtAuthFilter` xác thực chữ ký/hạn và tìm user. Điều đó chưa đáp ứng thu hồi phiên, khóa tài khoản và phân quyền từng tài nguyên.

S2-02 phải chốt cơ chế thu hồi/refresh/logout, thời hạn, kiểm tra trạng thái tài khoản, quyền sở hữu tài nguyên; đồng thời quyết định nơi giữ token trên trình duyệt và mô hình CSRF theo cách truyền credential được chọn. Không phê duyệt localStorage/sessionStorage cho token ứng dụng. MSAL sessionStorage hiện có không phải phiên backend. **Không có bằng chứng HttpOnly/Secure/SameSite hoặc chống CSRF đã hoàn tất**; `SecurityConfig` hiện tắt CSRF và permitAll các API auth/survey/wallet. Cookie nếu được chọn cần thiết kế bảo vệ và kiểm thử riêng.

## 6. Khảo sát và tiền mô phỏng

- Chỉ vận hành số dư/nạp/rút **mô phỏng** có thông báo rõ; tiền thật bị chặn cho đến khi đạt gate pháp lý, chủ thể vận hành, thanh toán, đối soát và bảo mật. ADR không chứng nhận code đã cưỡng chế simulation mode.
- Đích theo FR-40: khảo sát mới **chờ kiểm duyệt**, không tự `ACTIVE`; chỉ hiển thị sau khi được duyệt và đạt điều kiện ngân sách. S1-03 revision 2 đề xuất prefix SUR_/ATT_/SUB_/WD_/REC_, HOLD khi admin duyệt thành công, có bảng chuyển đầy đủ; còn chờ chủ dự án phê duyệt.
- Hiện `SurveyService.createSurvey()` giữ ngân sách ngay rồi đặt `ACTIVE`; submit cộng thưởng vào available ngay. Chưa có luồng duyệt phản hồi/settlement đầy đủ. Topup chỉ tăng số dư; withdraw chỉ trừ số dư và ghi transaction, không chứng minh có hàng đợi hay lô chi trả.

## 7. Môi trường và trách nhiệm tiếp theo

Đích: dev/staging tách Compose project, network/volume, database, user và secret; không dùng chung dữ liệu/credential với production. Cả dev/staging dùng PostgreSQL 16 và migration; DB staging/prod không public. Production mới là thiết kế chuẩn bị, **không được phép launch từ ADR này**.

Phần hạ tầng của thay đổi E01 đã bỏ tên container cố định, credential fallback và cổng DB host; bổ sung override dev/staging, yêu cầu secret riêng, Actuator và CI. Cấu hình dùng PostgreSQL/Flyway/validate, không còn H2 dev. Xem [runbook](ENVIRONMENTS.md): chưa deploy staging, chưa có HTTPS/access control hoặc remote CI xanh; vẫn cần restore rehearsal, artifact và approval. Các blocker API/OTP/tiền trong ADR này chưa được sửa.

## 8. Quyết định còn mở, không tự chốt phạm vi

| Chủ đề | Việc cần chốt |
|---|---|
| Giữ suất / cạnh tranh mẫu | Thời điểm giữ, TTL, mất kết nối, giải phóng, giới hạn số lượt và chống nộp trùng; kiểm thử concurrency. |
| Tự duyệt 72 giờ | Mốc bắt đầu, scheduler/retry, tính nguyên tử khi admin/người đăng xử lý đồng thời. PRD có yêu cầu 72 giờ; chưa có triển khai. |
| Đóng / hết hạn | Phản hồi đang làm/chờ duyệt được xử lý thế nào; thời điểm hoàn dư và tránh hoàn trùng. |
| Khiếu nại | Bằng chứng tối thiểu, quyền quyết định, thời hạn 3 ngày làm việc theo PRD và tác động settlement/hoàn tiền. |
| P1 | **Đề xuất, cần chủ dự án chấp thuận:** hoãn FR-16 uy tín/huy hiệu, ví điện tử nếu đã có ngân hàng, trình bày nâng cao và realtime sang release sau. Không mặc định đã được hoãn; không loại khỏi PRD. |
| Phiên và gửi email | Chốt S2-02 như trên; chọn nhà cung cấp gửi từ tên miền chủ dự án, cấu hình SPF/DKIM/DMARC, thử nhận OTP thật có đồng ý. Không phụ thuộc tài khoản gửi thư hay admin consent của trường. |

## 9. Hệ quả và mức hoàn thành

Giữ stack giúp tránh chuyển framework, nhưng cần sửa code/config, DTO, test và quy trình vận hành trước khi dùng với dữ liệu thật. S1-02 hiện **Partial**: baseline và lệch đã được ghi nhận; không có API nào đổi hành vi, không có xác nhận an toàn production hoặc hoàn thành PRD. Việc phê duyệt phạm vi P1 và các quyết định mở phải được ghi nhận riêng bởi chủ dự án.
