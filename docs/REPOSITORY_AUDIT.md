# Kiểm kê repository — S1-01

- Tracking: **S1-01 #9**, thuộc **E01 #1**; đối chiếu `docs/AGILE_SPRINT_PLAN.md` và `docs/GITHUB_TRACKING.md`.
- Ma trận bên dưới là **baseline trước thay đổi hạ tầng E01**. §8 ghi kết quả sau triển khai; không nhầm các thiếu sót baseline đã sửa với blocker còn tồn tại.
- Phạm vi: frontend, backend, hợp đồng API, schema, cấu hình và bằng chứng kiểm thử; không triển khai hạ tầng trong kiểm kê này.
- Phương pháp: đọc/tìm kiếm mã nguồn; chạy build/typecheck frontend và kiểm thử Docker/PostgreSQL tại local. Không có nghiệm thu staging hoặc test hộp thư thật.
- Quy ước: **Done** = artifact/hành vi giới hạn đã có trong nguồn, không đồng nghĩa đạt nghiệm thu; **Partial** = có nhưng thiếu yêu cầu quan trọng; **Missing** = chưa thấy triển khai trong phạm vi kiểm tra.
- Đường dẫn tính từ root repo. Viết tắt **J/** = `server/src/main/java/vn/edu/hcmue/nckh/`, **T/** = `server/src/test/java/vn/edu/hcmue/nckh/`, **R/** = `server/src/main/resources/`.

## 1. Kết luận baseline

Frontend là demo React dùng fixtures/state cục bộ, **chưa nối backend**. Backend Spring Boot có controller/service/JPA thật nhưng chỉ là prototype: chưa có workflow phản hồi, kiểm duyệt và sổ cái bảo toàn tiền đầy đủ. **Không đủ điều kiện pilot có tiền thật**; có màn hình, endpoint hoặc bảng không có nghĩa nghiệp vụ đã hoàn thành.

## 2. Ma trận Done / Partial / Missing

| Hạng mục | Mức | Bằng chứng và giới hạn |
|---|---|---|
| Khung frontend, 8 trang | Done — khung UI | `src/App.tsx`, `src/pages/`: Home, Activities, Surveys, Documents, Commendations, Library, News, Contact. |
| Dữ liệu và thao tác frontend | Partial — demo | `src/App.tsx:31–38,61–91`, `src/data/initialData.ts`: fixtures vào `useState`; thêm/sửa bộ đếm chỉ trong bộ nhớ. Không tìm thấy `fetch`, `axios`, `/api/` trong `src`. |
| OTP/trust frontend | Partial — demo | `src/services/auth/trustEngine.ts:96–128`: chấp nhận chuỗi bất kỳ dài 6 ký tự sau trim; whitelist và quyền là dữ liệu/logic client, không phải xác thực server. |
| Microsoft SSO | Partial — chưa kiểm chứng | `src/services/auth/microsoftAuthService.ts`, `src/services/auth/msalConfig.ts`: có MSAL; chưa có bằng chứng đăng nhập tài khoản trường thật hoặc đổi token thành phiên backend. |
| Tham gia khảo sát frontend | Partial — demo | `src/pages/SurveysPage.tsx`, `src/App.tsx:69–75`: tăng bộ đếm/chứng nhận cục bộ; không chứng minh hoàn thành hay ghi nhận thưởng. |
| Liên hệ, tải tài liệu | Partial — demo | `src/pages/ContactPage.tsx`: ticket ngẫu nhiên/state cục bộ; `src/pages/DocumentsPage.tsx`, `src/pages/LibraryPage.tsx`: tải nội dung text mô phỏng, không phải pipeline PDF thật. |
| Ví/admin/CMS frontend | Missing — nghiệp vụ thật | Không có luồng ví, quản trị hoặc CMS kết nối backend trong `src/App.tsx` và `src/pages/`. |
| Khung backend | Done — scaffold | `server/pom.xml`: Java 21, Boot 3.4.3, Web/Security/JPA/Validation/Mail, Flyway, PostgreSQL/H2, JJWT, springdoc, test dependencies; `J/NckhApplication.java`. Chưa build. |
| OTP/email backend | Partial | `J/auth/OtpService.java:46–117`: mã ngẫu nhiên, hash, hạn 5 phút, đếm gửi/thử; `J/mail/MailService.java:35–48`: log mã và nuốt lỗi SMTP. Chưa chứng minh nhận email thật. |
| Phiên và hồ sơ | Partial | `J/auth/JwtService.java`, `J/config/JwtAuthFilter.java`, `J/user/UserService.java`: JWT có hạn và lookup user; thiếu thu hồi phiên/khóa tài khoản/MFA; hồ sơ suy ra từ email. |
| Trust/whitelist backend | Partial | `J/trust/TrustEngineService.java:28–64`: đánh giá whitelist/tên ngân hàng; withdrawal không gọi kiểm tra này. Không phải bằng chứng quyền rút tiền. |
| Danh sách/chi tiết khảo sát | Partial | `J/survey/SurveyController.java:24–33`: có đọc DB; thiếu lọc/phân trang/điều kiện đối tượng; trả entity chứa mã hoàn thành. |
| Tạo khảo sát/báo giá/hold | Partial | `J/survey/SurveyService.java:36–80`: giá cố định, tính ngân sách và hold; tự ACTIVE, thiếu báo giá xác nhận riêng, deadline, mục đích/đồng ý và duyệt. |
| Nộp bài/nhận thưởng | Partial — không an toàn | `J/survey/SurveyService.java:83–118`: kiểm mã/thời gian client, tăng số lượt, thưởng ngay; không lưu submission, chống nộp lặp hoặc duyệt. |
| Bắt đầu/duyệt/từ chối/72 giờ | Missing | Chưa có entity/repository/controller submission hoặc job tương ứng trong `server/src`; `@EnableScheduling` không chứng minh có job. |
| Ví và lịch sử | Partial | `J/wallet/WalletService.java`, `J/wallet/Wallet.java`: có số dư, transaction, optimistic version; lịch sử không phân trang; GET có thể tạo ví. |
| Nạp/rút/settlement | Partial — mô phỏng | `J/wallet/WalletController.java:40–60`, `J/wallet/WalletService.java:31–129`: nạp trực tiếp, rút chỉ debit/ghi dòng; không provider, hàng đợi chi trả, đối soát hoặc hoàn tiền. |
| Kiểm duyệt/khiếu nại/báo cáo/CMS | Missing | Không có module/route tương ứng trong `server/src`; chưa đáp ứng phần lớn FR-05–07, 16, 22, 31–34, 40–43. |
| Schema/migration | Partial | `R/db/migration/V1__init.sql`: 7 bảng; dev không chạy migration, submissions chỉ có SQL. |
| Kiểm thử tự động | Partial | `scripts/test-auth-logic.ts`: 25 check demo, chưa gắn npm script; `T/user/*Test.java`: 8 unit test; thiếu integration/security/financial tests. |

## 3. Endpoint thực tế và hợp đồng API

Nguồn: `J/auth/AuthController.java`, `J/survey/SurveyController.java`, `J/wallet/WalletController.java`; so với `docs/API_CONTRACT.md`.

| Method / endpoint | Input/hành vi | Đối chiếu hợp đồng |
|---|---|---|
| `POST /api/auth/send-otp` | JSON `email` | Có §1.1; đảo `data`/`message`. |
| `POST /api/auth/verify-otp` | JSON `email`, `otpCode`, `fullName` tùy chọn; cấp JWT | Có §1.2; DTO khớp cấu trúc, không chứng minh an toàn OTP. |
| `GET /api/auth/me` | Bearer; tự trả 401 nếu không có principal | Chưa ghi trong hợp đồng. |
| `GET /api/surveys` | Mọi khảo sát ACTIVE, không lọc/phân trang | Có §2.1; thực tế trả thêm trường entity, gồm secret. |
| `GET /api/surveys/{id}` | Đọc theo ID, không giới hạn trạng thái | Chưa ghi trong hợp đồng; lộ secret. |
| `POST /api/surveys?creatorId=…` | JSON tạo khảo sát; hold và ACTIVE ngay | Có §2.2; còn nhận `description`; chưa đặc tả response. |
| `POST /api/surveys/{id}/submit` | Query `studentId`, `completionCode`, `durationSeconds` | Có §2.3; không lưu submission; đảo `data`/`message`. |
| `GET /api/wallet/{userId}` | Ví và toàn bộ lịch sử; tạo ví nếu thiếu | Có §3.1; tham số là user ID, không phải wallet ID. |
| `POST /api/wallet/{userId}/topup` | Query `amount`, `referenceCode`/`description` tùy chọn | Chưa ghi trong hợp đồng; endpoint nạp mô phỏng. |
| `POST /api/wallet/{userId}/withdraw` | Query `amount`, `bankInfo`; trừ tiền ngay | Có §3.2; chưa có queue chi trả; đảo `data`/`message`. |

- `J/config/SecurityConfig.java:30–41` cho phép anonymous toàn bộ `/api/auth/**`, `/api/surveys/**`, `/api/wallet/**`; chỉ `/me` tự kiểm principal.
- `J/common/dto/ApiResponse.java:24–25` nhận `(data, message)`; send-otp/submit/withdraw truyền ngược nên JSON khác ví dụ hợp đồng.
- Thiếu API start/review, pause/close/refund, payment webhook, admin và CMS; thiếu đặc tả lỗi, ownership, idempotency và giới hạn simulation.
- `J/config/OpenApiConfig.java:26–33` khai báo Bearer toàn cục nhưng không phản ánh quyền truy cập thực tế.

## 4. Schema: 7 bảng

Nguồn duy nhất ở baseline: `R/db/migration/V1__init.sql`.

| Bảng / dòng | Trường/ràng buộc chính | Mức sử dụng |
|---|---|---|
| `users` / 6–21 | PK `id`; unique `email`; MSSV, khóa/năm/khoa, role, trust, timestamps | Có JPA/service; MSSV chỉ index, thiếu trạng thái khóa và phiên. |
| `otps` / 24–35 | Email/hash, attempts/max_attempts, expires_at, verified, created_at | Có sử dụng; thiếu atomic consume/version và trạng thái thay thế. |
| `whitelist_students` / 38–50 | Unique MSSV; tên, khoa/ngành, trạng thái/năm, notes | Có lookup trust; demo seed ở 121–128 không có chặn theo môi trường. |
| `wallets` / 53–62 | Unique FK user; available/pending/earned BIGINT; version | Có sử dụng; không CHECK số dư không âm; pending chủ yếu là hold của creator. |
| `transactions` / 65–78 | FK wallet; type/amount/balance_after; unique reference; status | Có sử dụng; không liên kết survey/submission, không enforce bất biến hay bút toán cân bằng. |
| `surveys` / 81–102 | FK creator; nội dung/URL, counters, P/R/budget, targeting, secret | Có sử dụng; SQL mặc định PENDING_APPROVAL nhưng entity/service ACTIVE; không version/deadline. |
| `submissions` / 105–119 | FK survey/student; code/time/status/reason/review; unique `(survey_id, student_id)` | Chỉ SQL; submit không insert nên constraint không chống thưởng lặp. |

- `R/application-dev.yml:2–20`: H2 memory, JPA create-drop, Flyway tắt; không tạo submissions SQL-only hoặc chạy seed V1 bằng cấu hình này.
- `R/application-prod.yml:2–13`: PostgreSQL, JPA validate, Flyway bật; startup/migration PostgreSQL chưa được kiểm chứng.
- Baseline không có resource profile staging/test; comment dev nói có seed nhưng chưa thấy runner/resource nạp seed.

## 5. Blocker bảo mật và tiền

1. **P0 — quyền truy cập:** anonymous + ID do client chọn cho phép đọc ví, nạp/rút, tạo khảo sát và chỉ định người nhận thưởng; thiếu ownership/role checks (`J/config/SecurityConfig.java`, các controller).
2. **P0 — lộ đáp án/thưởng lặp:** trả `Survey` với `getSecretCompletionCode()` (`J/survey/Survey.java:87–88`); submit không ghi uniqueness, thời gian do client tự khai, không start/audience/self-participation check (`J/survey/SurveyService.java:83–118`).
3. **P0 — không bảo toàn tiền:** hold tăng pending creator; reward chỉ cộng ví SV, không trừ escrow giá P/ghi phần P−R; không refund/settlement (`J/wallet/WalletService.java:58–101`). Không thể gọi đây là sổ cái hoàn chỉnh.
4. **P0 — nạp/rút giả:** topup cộng tiền không bằng chứng thanh toán; withdrawal debit rồi ghi transaction mặc định COMPLETED dù thông báo đã xếp hàng; thiếu batch/provider/failure recovery, kiểm chủ tài khoản và gate simulation (`J/wallet/WalletService.java`, `J/wallet/Transaction.java:31–47`).
5. **P0 — giới hạn thử OTP bị rollback:** `verifyOtp()` transactional lưu attempts rồi ném `BusinessException extends RuntimeException`; theo rollback mặc định Spring, lần sai không được giữ (`J/auth/OtpService.java:74–111`, `J/common/exception/BusinessException.java:5`).
6. **P0 — OTP replay/gửi thư:** mã mới không vô hiệu mã cũ; query latest-unverified có thể chọn lại mã cũ; không atomic consume. Hash SHA-256 không phải keyed HMAC; log plaintext OTP ở INFO, lỗi SMTP vẫn thành công (`J/auth/otp/OtpRepository.java`, `J/mail/MailService.java:35–48`).
7. **P1 — cạnh tranh/idempotency:** ví có `@Version` và transaction là nền tảng hữu ích, nhưng survey không lock/version; unique reference không thay thế replay-safe request/payment idempotency (`J/wallet/Wallet.java:26–27`, `J/survey/Survey.java`).
8. **P1 — danh tính/phiên:** OTP chuẩn hóa email nhưng tạo user dùng raw request; có nguy cơ tài khoản khác nhau theo hoa/thường. Suy MSSV/khoa/năm từ email, năm tham chiếu cố định, chỉ nâng trust; trái FR-10/32; thiếu khóa/thu hồi phiên (`J/user/UserService.java`, `J/user/StudentEmailParser.java`, `J/auth/AuthController.java`).
9. **P1 — dữ liệu/cấu hình:** bankInfo nằm ở query và description plaintext; lỗi tổng quát trả exception message; có fallback secret/DB credential cho môi trường chưa cấu hình (`J/common/exception/GlobalExceptionHandler.java:35–39`, `R/application*.yml`). Không sao chép giá trị nhạy cảm vào báo cáo.
10. **Workflow sai PRD:** tự ACTIVE thay vì duyệt; trả thưởng khả dụng ngay; speeding bị từ chối thay vì chờ duyệt; thiếu 72 giờ/khiếu nại/hoàn ngân sách. `docs/ARCHITECTURE.md` vẫn mô tả auto-active/immutable ledger, cần đồng bộ với PRD.

## 6. Bằng chứng kiểm thử, build và môi trường

| Kiểm tra baseline | Kết quả / nguồn bằng chứng |
|---|---|
| `npm run build` | **PASS local**, có cảnh báo chunk lớn; không phải bằng chứng type-check hoặc nghiệp vụ end-to-end. |
| `npm run lint` | **FAIL local**: 2 lỗi TS2353 tại `src/services/auth/msalConfig.ts:31,35`, `navigateToLoginRequestUrl` và `storeAuthStateInCookie` không hợp lệ với MSAL hiện tại. `package.json` định nghĩa lint là `tsc --noEmit`. |
| Check demo FE | `scripts/test-auth-logic.ts`: 25 check logic giả lập; `package.json` chưa có script test nối tới file này; không tuyên bố đã chạy/pass. |
| Unit BE | `T/user/StudentEmailParserTest.java`: 4 test; `T/user/NameNormalizerTest.java`: 4 test. Không có kết quả chạy; parser tests còn khóa hành vi suy hồ sơ trái PRD. |
| Thiếu coverage | OTP sai/hết hạn/replay/thay thế/rollback/gửi lỗi; quyền API; tạo user đồng thời; pricing; submission uniqueness; PostgreSQL migration/rollback/concurrency; escrow/settlement; webhook và withdrawal recovery; E2E/load/UAT. |
| Môi trường | **Node 24/npm 11**, Java chưa có trong PATH; Docker Engine 29.9.2 đã hoạt động. Backend được build/test bằng Java 21 trong container; xem §8. |

Ở baseline chưa chạy Java; build/startup sau thay đổi đã đạt, xem §8. `R/application.yml` khai báo cấu hình OTP nhưng service hardcode hạn/lần thử và 5 lượt gửi **mỗi giờ**, khác tên daily-limit. Matcher `/actuator/**` không chứng minh có health endpoint vì baseline POM chưa có Actuator.

## 7. Ánh xạ follow-up Sprint 1

| Item | Đầu việc tiếp theo / bằng chứng cần có |
|---|---|
| **S1-01 #9** | Dùng kiểm kê làm baseline; cập nhật evidence sau thay đổi, không nâng Done chỉ vì có UI/route. |
| **S1-02 #10** | Chốt ADR React/Java/PostgreSQL, ranh giới module, email/phiên và simulation; sửa mâu thuẫn PRD/API/architecture, suy hồ sơ, OTP hash và auto-active. |
| **S1-03 #11** | Chốt state machine survey/submission/withdrawal, giữ suất, review/72 giờ/khiếu nại/close/refund và threat model. |
| **S1-04 #12** | Hạ tầng: môi trường tách biệt, PostgreSQL/Flyway, health, CI FE/BE, cấu hình `/api`, secrets và hướng dẫn vận hành; kiểm chứng lại build/lint/MSAL. |
| **S1-05 #13** | Lát cắt FE→BE→SMTP→verify→phiên thật; chặn demo bypass, sửa attempt persistence/replay, rate limit email/IP; thử nhận thư trường có đồng ý. |
| **S1-06 #14** | Ghi giới hạn mã form ngoài và gate tiền thật; checklist bảo mật/đối soát/pháp lý, backlog test và dữ liệu giả. |
| **S1-07 #15** | Spike form ngoài: một lượt đối chiếu, chia sẻ mã, mất kết nối; ghi mức bằng chứng và quyết định pilot, không gọi mã đúng là chứng minh hoàn thành. |
| **S1-08 #16** | Spike transaction PostgreSQL: rollback và hai request cùng ngân sách; chọn lock/conditional update, chứng minh không âm số dư; không gọi spike là ledger hoàn chỉnh. |

## 8. Delta sau triển khai E01 — 2026-11-08

- Đã có [ADR-001](ADR_001_TECHNICAL_BASELINE.md), tài liệu kiến trúc/API phân biệt prototype với mục tiêu; không tự sửa PRD đang có thay đổi của chủ dự án.
- Dev đã chuyển H2/create-drop sang PostgreSQL/Flyway/validate; H2 giới hạn test scope. Bỏ fallback JWT/DB credential, thêm profile staging và tắt Swagger ở staging/prod; H2 console tắt.
- Compose yêu cầu project riêng, DB/user/secret/image tag; bỏ tên container cố định và publish DB; network/volume theo project, cổng dịch vụ loopback. Thêm image FE/nginx `/api`, runtime FE/BE non-root, health/readiness và CI.
- **PASS local:** build hai image; 8 unit + 5 integration trên PostgreSQL 16.13; kiểm tra config isolation/thiếu secret; smoke stack thực tế và proxy `/api`. Chi tiết/lệnh tái lập trong [runbook](ENVIRONMENTS.md).
- [Spike S1-08](POSTGRES_TRANSACTION_SPIKE.md): rollback ngân sách + posting, hai request chỉ một chi thành công, số dư không âm. Không thay `WalletService`, không chứng minh ledger hoàn chỉnh.
- Typecheck FE đã đạt sau khi gỡ hai option MSAL không còn hợp lệ (`src/services/auth/msalConfig.ts`); build vẫn PASS.
- Đã thêm [state machine/wireframe/threat model](WORKFLOW_STATE_MACHINE.md) (S1-03) và [giới hạn form ngoài/gate tiền thật](GATES_EXTERNAL_FORM_MONEY.md) (S1-06), ở dạng đề xuất chờ chủ dự án duyệt.
- **Còn nguyên:** FE mock; các blocker API/OTP/danh tính/ledger trong §5. CI remote, staging HTTPS/access control, hộp thư thật, backup/restore và review chưa đạt. Không tuyên bố epic/M0 hoặc các issue con đã Done.

## 9. Phạm vi epic #1 sau lượt triển khai

| Issue con | Kết quả local / phần còn lại |
|---|---|
| #9 S1-01 | Đã có kiểm kê, bằng chứng và hướng dẫn tái lập; chờ review, không tự đóng issue |
| #10 S1-02 | ADR/architecture/API đã đồng bộ theo baseline; quyết định phiên/P1 và sửa hành vi sai còn mở |
| #11 S1-03 | Đã có bản đề xuất state machine/wireframe/threat model; tham số nghiệp vụ chờ chủ dự án duyệt |
| #12 S1-04 | Khung Docker/CI, typecheck/build/test local đạt; chưa chạy CI remote, chưa deploy/HTTPS staging |
| #14 S1-06 | Đã có hướng dẫn, giới hạn mã, checklist tiền thật và backlog test; chờ duyệt, Gate B vẫn đóng |
| #15 S1-07 | Chưa thử form ngoài thực tế/đối chiếu/chia sẻ mã/mất mạng |
| #16 S1-08 | Spike rollback/concurrency và báo cáo local đạt; chưa review/đạt dependency staging |
| #41 S5-07 | Chưa rehearsal migration/backup/restore/job trên staging; phụ thuộc vòng đời ledger |
| #48 S6-07 | Chỉ có thiết kế prod ở runbook; chưa VPS/domain/HTTPS/prod stack/promote/alert/kill switch |

### Checklist đầu ra đã hoàn thành

- [x] #9: kiểm kê Done/Partial/Missing, phân biệt mock/thật và evidence.
- [x] #10: ADR baseline và tài liệu architecture/API phân biệt hiện trạng với mục tiêu.
- [x] #12: khung Docker dev/staging, PostgreSQL/Flyway/health, proxy `/api`, image version và runbook local.
- [x] #12: hai image build và smoke isolation/non-root/proxy đạt local; đã thêm workflow CI.
- [x] #16: spike rollback/concurrency không âm và quyết định cho S3-02.
- [ ] Phê duyệt P1/phiên, sửa hành vi auth/OTP/ledger còn sai baseline.
- [x] Sửa typecheck MSAL; lint/build FE đạt local.
- [ ] Remote CI xanh, staging HTTPS/access control được nghiệm thu.
- [x] #11/#14: sửa đề xuất sau review — participation/attempt, reserve khiếu nại, [bảng chuyển](WORKFLOW_TRANSITIONS.md), [chart of accounts](LEDGER_ACCOUNTING_MODEL.md), jobs, abuse/privacy và màn vận hành.
- [ ] Chủ dự án/reviewer/kế toán/pháp lý duyệt bộ thiết kế revision 2; chưa có triển khai code/tests cho các chuyển trạng thái mới.
- [ ] Commit/push artifact, review và evidence DoD đầy đủ trước khi đóng task.

Đã cập nhật và đọc lại xác minh checklist/evidence trên GitHub #1, #9, #10, #12, #16 ngày 2026-11-08. Checkbox tổng issue con trong epic vẫn để trống vì chưa đủ DoD. Không đổi trạng thái Open/Project, không commit/push hoặc deploy; kết quả local không được diễn giải là nghiệm thu staging/remote.
