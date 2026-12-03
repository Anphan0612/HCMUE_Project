# Kế hoạch Agile — Nền tảng khảo sát NCKH HCMUE

Phiên bản kế hoạch: 1.1 — baseline đã nhập lên [GitHub Projects](https://github.com/users/Anphan0612/projects/5): 8 epic, 47 task, 7 sprint dự kiến. Xem [hướng dẫn tracking](GITHUB_TRACKING.md) và `github-tracking.json` để tra issue/milestone. Đã tạo board và issue, chưa triển khai hạ tầng hoặc đặt ngày bắt đầu sprint.

## 1. Mục tiêu và giả định

- Nguồn yêu cầu: PRD hiện tại, gồm phạm vi sinh viên HCMUE và đăng nhập OTP gửi đến đúng miền `student.hcmue.edu.vn`.
- Đây là dự án cá nhân, không đại diện Khoa/Trường; không phụ thuộc CNTT trường, dữ liệu sinh viên chính thức hoặc Microsoft admin consent.
- Kế hoạch dự kiến: **7 sprint, mỗi sprint 2 tuần, tổng 14 tuần**. Đây là forecast, không phải cam kết tiến độ cho một sinh viên làm bán thời gian. Sau Sprint 1–2 phải điều chỉnh theo năng lực thực tế.
- Chưa có ngày bắt đầu, nên dùng tuần tương đối thay vì tự đặt lịch.
- Mỗi sprint có một increment chạy được và demo được trên staging; không chia toàn bộ frontend, backend và kiểm thử thành các giai đoạn riêng.
- Repo đã có React/Vite, backend Maven và tài liệu kiến trúc/API. Chưa audit toàn bộ code hoặc chạy kiểm thử trong hoạt động lập kế hoạch này; mọi task bên dưới là backlog đề xuất, **không phải báo cáo tính năng đã hoàn thành**.
- Stack đã thống nhất: **React + TypeScript + Vite; Java 21 + Spring Boot; PostgreSQL chạy Docker; backend modular monolith**. Sprint 1 kiểm kê và đồng bộ tài liệu với stack này, không lập task đổi framework.
- Ba môi trường: **development (dev), staging, production (prod)**. Không dùng tên `product` cho môi trường. Sprint 1 thiết kế cả ba và dựng dev/staging; hạ tầng production được chuẩn bị trước release, không bắt buộc thuê ngay khi làm POC.

### Hai mức phát hành

1. **MVP mô phỏng:** OTP/email thực, quy trình khảo sát thực, nhưng nạp/thưởng/rút là số dư thử nghiệm, hiển thị rõ không quy đổi tiền. Đây là đích phát hành mặc định nếu điều kiện tiền thật chưa rõ.
2. **MVP tiền thật có điều kiện:** chỉ bật sau khi xác định chủ thể vận hành, điều kiện pháp lý/thuế, nhà cung cấp thanh toán, quy trình chi trả và đối soát. Hoàn thành code không tự động cho phép mở tiền thật.

Môi trường/dữ liệu mô phỏng phải tách biệt tiền thật; không được chuyển số dư thử nghiệm thành số dư có thể rút.

### Giai đoạn sản phẩm và milestone

POC/MVP/pilot là mức trưởng thành sản phẩm; dev/staging/prod là môi trường. Một MVP có thể chạy production. Không tạo môi trường tên POC hoặc dùng staging làm nơi phục vụ lâu dài cho người dùng thật.

| Milestone | Thời điểm dự kiến | Điều kiện kết thúc |
|---|---|---|
| M0 — POC khả thi | Cuối S1 | OTP vào hộp thư trường thật; thử nghiệm form ngoài có kết luận; spike transaction PostgreSQL chứng minh rollback/chống cập nhật đồng thời theo kịch bản; dev/staging tách biệt |
| M1 — Core MVP nội bộ | Cuối S5 | Luồng khảo sát và vòng đời số dư mô phỏng xuyên suốt trên staging, có kiểm thử và đối soát; chưa công khai |
| M2 — Release candidate | Cuối S6 | Đủ phạm vi nội dung/quản trị, production readiness đã diễn tập, có bản image bất biến để UAT; không còn blocker đã biết |
| M3 — MVP pilot trên production | Trong S7, sau UAT và gate | Deploy bản được duyệt, smoke test rồi mới mời nhóm giới hạn; nếu không đủ điều kiện thì No-Go |
| M4 — Vận hành/mở rộng | Sau S7, chưa timebox | Review kết quả pilot, xử lý lỗi và đánh giá lại gate trước khi mở rộng; không tự động mở đại trà vào cuối tuần 14 |

### Ma trận môi trường và dữ liệu

| Hạng mục | Dev | Staging | Production |
|---|---|---|---|
| Nơi chạy | Máy cá nhân, Docker Compose | Hạ tầng test, hạn chế truy cập | Hạ tầng phục vụ người dùng |
| PostgreSQL | Container/volume riêng, dữ liệu giả | Container/volume riêng, dữ liệu test có kiểm soát | Container/volume riêng, dữ liệu thật; không public cổng DB |
| Email | Mock/mail catcher mặc định | Provider thật, chỉ danh sách người thử đồng ý | Provider thật, hạn mức và cảnh báo |
| Thanh toán | Mock | Mock/sandbox | Mô phỏng rõ ràng hoặc tiền thật nếu đạt Gate B |
| Secret và danh tính | Khóa riêng | Khóa riêng | Khóa riêng; phiên dev/staging không có giá trị ở prod |
| Backup | Có thể reset theo tài liệu | Backup và diễn tập restore | Tự động hằng ngày, bản sao ngoài máy chủ, kiểm thử restore |
| Triển khai | Dev server phục vụ lập trình | React build tĩnh + proxy HTTPS + Spring Boot | Cùng mô hình và artifact đã được duyệt ở staging |

- Tách Compose project/network/volume, database user, JWT/phiên, tài khoản/khóa email và thanh toán theo môi trường; quyền triển khai staging không được đọc secret production. Không sao chép dữ liệu cá nhân production sang môi trường thấp hơn nếu chưa có quy trình ẩn danh phù hợp.
- Ưu tiên prod khác VPS với staging khi có người dùng thật. Nếu tạm cùng VPS phải ghi rủi ro, giới hạn tài nguyên và quyền; container không phải cách ly hoàn toàn khỏi sự cố host.
- Docker quản lý vòng đời database, không thay backup. Volume không phải backup. Cấm thao tác reset hoặc `down -v` trên prod ngoài quy trình hủy dữ liệu được phê duyệt.
- Database ứng dụng dùng tài khoản tối thiểu quyền; migration dùng quyền riêng phù hợp. Công cụ xem DB truy cập qua SSH tunnel/VPN khi cần, không mở PostgreSQL/pgAdmin công khai.
- CI tạo image/artifact gắn commit và digest/version bất biến. Promote đúng artifact staging → prod, không build lại từ mã khác; FE dùng `/api` tương đối hoặc runtime config, không chứa secret trong `VITE_*`.
- Thay đổi schema bằng Flyway, diễn tập staging trước; ưu tiên migration tương thích phiên bản trước. Rollback app không đồng nghĩa rollback schema; phải có forward-fix/restore plan.

## 2. Phạm vi và ưu tiên backlog

| Epic | Nội dung | Tham chiếu |
|---|---|---|
| E01 | Nền tảng kỹ thuật, Docker, dev/staging/prod, CI/CD, quyết định nghiệp vụ | PRD §6–8, §10 |
| E02 | OTP, hồ sơ, phiên, phân quyền, quản trị tài khoản | FR-01, 10, 32, 41 |
| E03 | Tạo khảo sát, báo giá, kiểm duyệt, tìm kiếm | FR-02–05, 11, 40 |
| E04 | Tham gia, xác nhận, duyệt và kiểm soát chất lượng | FR-06, 12–13, 30–33 |
| E05 | Sổ cái, tạm giữ, thưởng, hoàn, nạp/rút, đối soát | FR-04, 07, 14–15, 20–22 |
| E06 | Khiếu nại, cấu hình, dashboard, uy tín cơ bản | FR-16, 34, 41, 43 |
| E07 | Nội dung công khai, CMS, media, liên hệ | FR-42, PRD §3 |
| E08 | Bảo mật, hiệu năng, UAT, vận hành và phát hành | PRD §6, §8, §10 |

- **P0:** bắt buộc để phát hành đúng mức MVP đã chọn; không được bỏ qua kiểm soát an toàn tiền, xác thực hoặc phân quyền để kịp lịch.
- **P1:** vẫn thuộc backlog PRD nhưng có thể thương lượng sang release tiếp theo; việc chuyển phải được ghi nhận, không tuyên bố đã hoàn thành toàn bộ PRD.
- **P2:** ngoài MVP hoặc mở rộng tùy chọn.
- Mọi task mặc định P0, trừ khi ghi P1/P2.

**P1 đề xuất:** uy tín/huy hiệu FR-16, thanh toán ví điện tử nếu đã có ngân hàng, phần trình bày nâng cao và thông báo thời gian thực. Cần chốt việc hoãn FR-16 ở Sprint 1.

**P2:** Microsoft SSO, form builder, app native, thanh toán quốc tế, ML chống gian lận, referral, thưởng chuyên cần, ưu tiên hiển thị, khuyến mãi nhiều điều kiện và liên kết thành tích với thư viện. Không đưa vào sprint nếu chưa đánh đổi phạm vi.

## 3. Cách vận hành Agile cho dự án cá nhân

### Vai trò

- **Product Owner:** chủ dự án, chốt ưu tiên và tiêu chí nghiệm thu.
- **Developer/QA/DevOps:** chủ dự án có thể kiêm nhiệm; mỗi task vẫn phải có người chịu trách nhiệm nếu có cộng tác viên.
- **Người phản hồi:** mời 1–2 nhóm NCKH và sinh viên thử nghiệm; họ không mặc định là đại diện chính thức của trường.
- **Điều phối:** chủ dự án duy trì board và xử lý blocker; không cần lập đủ chức danh Scrum cho một người.

### Nhịp làm việc mỗi sprint

| Hoạt động | Thời điểm | Kết quả |
|---|---|---|
| Sprint Planning | Đầu sprint, 45–60 phút | Một Sprint Goal, story đủ rõ, thứ tự và capacity thực tế |
| Daily self-check | Mỗi ngày, 5–10 phút | Đã làm gì, làm tiếp gì, đang bị chặn ở đâu |
| Backlog Refinement | Giữa sprint, 30–45 phút | Làm rõ story của sprint kế tiếp, tách task lớn |
| Sprint Review | Cuối sprint, 30–45 phút | Demo trên staging và ghi phản hồi/nghiệm thu |
| Retrospective | Sau review, 15–30 phút | Chọn 1–2 cải tiến cụ thể cho sprint sau |

Board: `Backlog → Ready → In Progress → Review/Test → Done`; thêm nhãn `Blocked` và lý do. Với một người, chỉ làm **một story chính cùng lúc**. Story chưa đạt Definition of Done phải trả về backlog và lập kế hoạch lại, không tự coi là xong cuối sprint.

### Ước lượng và capacity

- Ước lượng tương đối theo Story Point 1, 2, 3, 5, 8 sau refinement; không đồng nhất một point với một ngày.
- Story lớn hơn 8 point hoặc khó hoàn thành trong sprint cần tách; subtask kỹ thuật nên khoảng nửa ngày đến hai ngày làm việc.
- Sprint đầu dựa trên giờ thực sự có thể dành cho dự án; dự phòng khoảng 20–30% cho lỗi, tích hợp và việc học.
- Sau hai sprint dùng throughput/velocity thực tế để dự báo. Không tự đặt điểm cho tất cả story khi chưa kiểm kê code và làm rõ AC.
- Nếu quá tải: ưu tiên giữ Sprint Goal, kéo dài forecast hoặc thương lượng P1; không bỏ kiểm thử/an toàn để giữ mốc 14 tuần.

### Definition of Ready (DoR)

Story chỉ vào sprint khi có: vai trò và giá trị, AC đo được, dependency rõ, thiết kế/API tối thiểu, dữ liệu test và cách demo; không còn blocker khiến story không thể hoàn tất.

### Definition of Done (DoD)

- UI/API/CSDL cần thiết được tích hợp thành một luồng chạy được, có migration nếu đổi schema.
- Kiểm thử logic mới và các trường hợp lỗi quan trọng chạy đạt; build/type-check hoặc kiểm tra tương đương phù hợp stack đạt.
- Kiểm tra phân quyền tại backend, không lộ secret/OTP/thông tin ngân hàng trong log hoặc response.
- Review diff; nếu làm một mình thì tự review bằng checklist, ghi kết quả.
- Cập nhật API/tài liệu liên quan, triển khai staging và demo đạt AC. Spike/enabler hạ tầng được nghiệm thu bằng báo cáo/kịch bản tái lập thay vì bắt buộc có UI.
- Thay đổi hạ tầng phải kiểm tra không dùng chéo secret/database/volume giữa môi trường. Thay đổi schema phải có kết quả chạy migration trên staging và kế hoạch tương thích/khôi phục.
- Merge PR hoặc đóng issue không tự đồng nghĩa Done: phải có evidence kiểm thử/demo theo DoD; phát hành production cần gate riêng.
- Không còn lỗi nghiêm trọng liên quan story. Bug chưa chặn được ghi backlog, không giấu bằng cách đánh dấu Done.

## 4. Roadmap 7 sprint

| Sprint | Thời gian | Sprint Goal | Increment/demo cuối sprint |
|---|---|---|---|
| S1 | Tuần 1–2 | POC và nền tảng môi trường | M0: dev/staging riêng; OTP thật, form ngoài và spike transaction có kết quả; thiết kế prod |
| S2 | Tuần 3–4 | Sinh viên đăng nhập an toàn và quản lý hồ sơ | OTP hoàn chỉnh, phiên/khóa tài khoản, admin MFA; nội dung công khai mẫu |
| S3 | Tuần 5–6 | Nhóm NCKH đăng khảo sát và được duyệt với ngân sách thử nghiệm | Tạo → báo giá → cấp số dư test → kiểm duyệt/tạm giữ → hiển thị |
| S4 | Tuần 7–8 | Sinh viên tham gia và nhận thưởng được duyệt | Bắt đầu → nộp mã → duyệt/từ chối → chuyển số dư; tự duyệt an toàn |
| S5 | Tuần 9–10 | Hoàn chỉnh core MVP và vòng đời tiền mô phỏng | M1: đóng/hoàn dư, khiếu nại, rút/lô thứ Sáu, đối soát; rehearsal migration/recovery |
| S6 | Tuần 11–12 | Release candidate và production readiness | M2: đủ CMS/dashboard; artifact được version; hạ tầng prod chưa mở người dùng; diễn tập release |
| S7 | Tuần 13–14 | UAT → Go/No-Go → deploy → pilot giới hạn | M3 nếu đạt gate: đúng artifact lên prod, smoke test, pilot và theo dõi; không tự mở rộng đại trà |

Thứ tự có thể thay đổi sau review, nhưng không mở khảo sát nhận phản hồi trước khi cơ chế giữ ngân sách hoạt động, và không mở rút tiền trước khi sổ cái/đối soát được kiểm thử.

## 5. Sprint backlog chi tiết

Mỗi dòng là một backlog item (story, enabler hoặc spike) có ID để tạo issue. Khi đưa vào sprint, viết story nghiệp vụ theo mẫu “Là ..., tôi muốn ..., để ...” và tách công việc thành checklist. ID `Sx-yy` được giữ ổn định sau khi tạo issue, dù item chuyển sprint; field Iteration/Sprint mới là lịch thực tế. Chưa ước lượng/đủ DoR thì để Backlog, không coi toàn bộ roadmap đã được cam kết.

S1 bổ sung hai spike và S5/S6/S7 bổ sung mỗi sprint một enabler vận hành, nên capacity cần refinement lại; giữ 14 tuần chỉ là forecast. Timebox spike S1-07 và S1-08 tối đa một ngày làm việc mỗi item; kết quả là bằng chứng/quyết định, không yêu cầu làm hoàn chỉnh tính năng.

### Sprint 1 — Nền tảng và kiểm chứng rủi ro

**Sprint Goal:** có một lát cắt OTP chạy được trên staging và quyết định rõ các rủi ro có thể chặn MVP.

| ID | Story/enabler và task triển khai | Acceptance criteria | Phụ thuộc |
|---|---|---|---|
| S1-01 | Kiểm kê repo: FE, BE, schema, endpoint, cấu hình, test, tính năng mock/thật; đối chiếu PRD | Có bảng Done/Partial/Missing kèm bằng chứng; không đánh dấu Done chỉ vì có màn hình | Không |
| S1-02 | Đồng bộ stack đã chọn, ranh giới module, email, phiên; rà PRD, `ARCHITECTURE.md`, `API_CONTRACT.md` | Ghi ADR React/Java/PostgreSQL Docker/modular monolith; xử lý suy đoán hồ sơ từ email, auto-active, OTP hash; chốt mode mô phỏng, P1 và ma trận dev/staging/prod | S1-01 |
| S1-03 | Chốt workflow/state machine, wireframe 5 màn chính và threat model tối thiểu | Có trạng thái khảo sát/phản hồi/rút; quy tắc giữ suất, 72 giờ, khiếu nại, đóng khảo sát; không mâu thuẫn nghiệp vụ tiền | S1-01 |
| S1-04 | Chuẩn hóa Docker Compose dev/staging, thiết kế prod; migration, CI và deploy staging | Dev/staging dùng project/network/volume/user/secret riêng; staging HTTPS hạn chế truy cập, DB không public; health check, Flyway PostgreSQL và CI FE/BE đạt; image có version; FE dùng `/api`/runtime config; hướng dẫn chạy/reset dev, không reset prod | S1-02 |
| S1-05 | Lát cắt OTP tối thiểu: form email → backend → gửi thư → xác minh → phiên; cấu hình nhà cung cấp gửi | Nhận và dùng được OTP tại hộp thư trường thật với chủ hộp thư đồng ý; miền khác bị chặn; mã có hạn, chống dùng lại và giới hạn thử/gửi; nếu gửi thất bại ghi blocker, không bypass | S1-02, S1-04 |
| S1-06 | Chốt giới hạn form ngoài và gate tiền thật; tạo backlog test và dữ liệu giả | Có hướng dẫn đặt mã/cuối form, cách đối chiếu lượt nộp; ghi rõ mã không chứng minh chắc chắn hoàn thành; checklist tiền thật và rủi ro chưa giải quyết | S1-03 |
| S1-07 | Spike form ngoài: đặt mã, đối chiếu một lượt nộp, thử chia sẻ mã và luồng mất kết nối | Có mẫu form/test giả, kết quả khả thi và giới hạn chống gian lận; chốt có đủ bằng chứng để pilot hay cần đổi workflow; không lưu câu trả lời thật không cần thiết | S1-06 |
| S1-08 | Spike transaction trên PostgreSQL Docker: rollback và hai request cùng dùng ngân sách | Test tái lập rollback và chiến lược lock/conditional update; không âm số dư trong kịch bản; ghi quyết định cho S3-02, không gọi spike là sổ cái hoàn chỉnh | S1-04 |

**Demo/Gate M0:** đăng nhập staging bằng email trường; minh họa dev/staging tách dữ liệu, form ngoài và kết quả spike transaction. Nếu OTP chưa nhận được hoặc POC form/transaction còn blocker, chưa đạt M0; ưu tiên giải quyết trước story phụ thuộc, không bypass bảo mật.

### Sprint 2 — Danh tính và truy cập an toàn

**Sprint Goal:** SV dùng tài khoản email đã xác thực, admin kiểm soát quyền mà không dựa vào CNTT trường.

| ID | Story/enabler và task triển khai | Acceptance criteria | Phụ thuộc |
|---|---|---|---|
| S2-01 | Hoàn thiện OTP: chuẩn hóa địa chỉ, HMAC, mã mới thay mã cũ, rate limit phân tầng, thông báo lỗi an toàn | Test hết hạn/sai/replay/gửi đồng thời đạt; không lộ tồn tại tài khoản, không ghi OTP vào log; thao tác dùng mã là atomic | S1-05 |
| S2-02 | Hoàn thiện đăng nhập/đăng xuất, thời hạn phiên, thu hồi và bảo vệ CSRF theo cơ chế đã chọn | Đăng xuất/khóa làm mất quyền ở API; người chưa đăng nhập không xem dữ liệu khảo sát/ví; cookie/token được bảo vệ đúng ADR | S2-01 |
| S2-03 | Hồ sơ SV và nhóm: tên, mã SV tự khai, ngành, năm, giảng viên; unique email tại DB | Không tự suy ra trạng thái đang học/ngành từ email; unique email chịu được request đồng thời; nhóm chỉ do chủ sở hữu sửa | S2-02 |
| S2-04 | RBAC và tài khoản admin: cấp quyền riêng, MFA/TOTP, recovery an toàn, audit khóa tài khoản | SV không tự nâng quyền; admin bắt buộc MFA; khóa thu hồi phiên; API chống truy cập dữ liệu người khác | S2-02 |
| S2-05 | Layout responsive, điều hướng 8 mục, trang công khai mẫu và thông báo dự án cá nhân | Khách xem được nội dung công khai; khảo sát yêu cầu đăng nhập; điều hướng bàn phím cơ bản; không nhận là website chính thức | S1-04 |
| S2-06 | Regression auth/hồ sơ và kiểm tra giới hạn phiên trên staging | Có test tự động chính và biên bản test hộp thư thật; không cần tải giấy tờ cá nhân hàng loạt để tạo tài khoản | S2-01–05 |

**Demo:** đăng nhập → hoàn tất hồ sơ → admin khóa → phiên bị từ chối; SV thử truy cập API admin không thành công.

### Sprint 3 — Đăng khảo sát, báo giá và giữ ngân sách

**Sprint Goal:** người đăng xuất bản được khảo sát sau khi admin duyệt và đủ ngân sách thử nghiệm.

| ID | Story/enabler và task triển khai | Acceptance criteria | Phụ thuộc |
|---|---|---|---|
| S3-01 | Engine giá và cấu hình admin: S/M/L, tỷ lệ thưởng; snapshot giá cho khảo sát | Test mốc thời lượng, số mẫu, làm tròn VND; không dùng float cho tiền; đổi cấu hình không đổi cam kết cũ; chưa hỗ trợ >20 phút nếu chưa có chính sách | S1-02, S2-04 |
| S3-02 | Sổ cái bất biến, wallet/hold, transaction, mã tham chiếu; công cụ cấp số dư test có audit | Không sửa/xóa bút toán; sửa sai bằng bút toán bù; không âm số dư; test concurrency trên PostgreSQL; cấp test chỉ ở mode mô phỏng, có kiểm soát quyền | S1-03, S1-08, S2-04 |
| S3-03 | Tạo/sửa bản nháp, báo giá, gửi duyệt; nội dung mục đích/đồng ý, HTTPS form ngoài | Validation FE/BE thống nhất; chỉ chủ sở hữu sửa; số tiền cần giữ hiển thị trước xác nhận; không tự công khai khi tạo | S2-03, S3-01 |
| S3-04 | Admin duyệt/từ chối; giữ ngân sách và chuyển ACTIVE trong cùng nghiệp vụ nguyên tử | Thiếu tiền không ACTIVE; duyệt lặp không giữ tiền hai lần; lỗi rollback; từ chối có lý do; mọi thao tác có audit | S3-02, S3-03 |
| S3-05 | Danh sách/chi tiết có lọc, phân trang, điều kiện ngành/năm; dashboard người đăng cơ bản | Chỉ ACTIVE mới nhận tham gia; API giới hạn quyền; hiển thị thưởng, thời lượng, hạn, suất; test truy cập chéo người đăng | S3-04 |
| S3-06 | Pause/resume, gia hạn và test tích hợp từ tạo đến công khai | Pause chặn lượt bắt đầu mới; gia hạn không làm đổi giá cũ; không đổi số mẫu/ngân sách đang giữ nếu chưa có quy tắc bổ sung; test transaction đạt | S3-04, S3-05 |

**Demo:** số dư test → tạo khảo sát → admin duyệt → ngân sách được giữ → SV nhìn thấy khảo sát; duyệt lại không trừ thêm.

### Sprint 4 — Tham gia, duyệt phản hồi và trả thưởng

**Sprint Goal:** hoàn thành luồng khảo sát đến ghi thưởng, không vượt suất hoặc trả trùng.

| ID | Story/enabler và task triển khai | Acceptance criteria | Phụ thuộc |
|---|---|---|---|
| S4-01 | Bắt đầu lượt làm: thời điểm server, kiểm tra đối tượng, giữ suất có TTL, giới hạn ngày, chống trùng | Request đồng thời không vượt quota; một tài khoản không tạo nhiều lượt hợp lệ cho cùng khảo sát; lượt bỏ dở được giải phóng theo chính sách | S3-05, S1-03 |
| S4-02 | Mở form ngoài, nhập mã, nộp xác nhận; hướng dẫn người đăng đối chiếu/attention check | Chỉ nộp trên lượt hợp lệ; retry không tạo thêm submission; mã không lộ trong API danh sách/chi tiết; phân biệt mã OTP đăng nhập và mã hoàn thành | S4-01, S1-06 |
| S4-03 | Danh sách phản hồi và duyệt/từ chối có lý do; lịch sử cho SV | Chỉ người có quyền review; không duyệt hai lần; từ chối không ghi thưởng/thu phí; có tham chiếu lượt để người đăng đối chiếu mà không nhập toàn bộ câu trả lời vào hệ thống | S4-02 |
| S4-04 | Settlement nguyên tử: phân bổ ngân sách P, ghi thưởng R và phần nền tảng P−R; số dư pending/available | Test lỗi giữa giao dịch và review đồng thời đạt; không thu/chi hai lần; chờ duyệt không được rút; tổng bút toán khớp | S4-03, S3-02 |
| S4-05 | Job tự duyệt sau 72 giờ, chống chạy trùng; cờ quá nhanh <50%, >20% từ chối | Test bằng clock giả; response rủi ro chờ thủ công theo quy tắc đã chốt, không bị auto-approve; admin có hàng đợi xử lý và audit | S4-04 |
| S4-06 | Dashboard tiến độ và regression E2E khảo sát → thưởng | Đếm nhận/duyệt/từ chối đúng; tiền hiển thị khớp sổ cái; test nộp/duyệt lặp, hết suất, hết hạn, pause và lệch quyền đạt | S4-01–05 |

**Demo:** SV làm → nhập mã → người đăng duyệt → thưởng khả dụng; SV khác bị từ chối có lý do; auto-approve demo bằng clock thử nghiệm, không chờ thật 72 giờ.

### Sprint 5 — Hoàn ngân sách, rút theo lô và khiếu nại

**Sprint Goal:** khép kín vòng đời khảo sát và vận hành sổ cái/chi trả mô phỏng có đối soát.

| ID | Story/enabler và task triển khai | Acceptance criteria | Phụ thuộc |
|---|---|---|---|
| S5-01 | Đóng/hết hạn khảo sát, xử lý suất và phản hồi đang chờ, hoàn phần chưa cam kết | Không hoàn cả phần cần bảo đảm cho phản hồi/khiếu nại đang mở; job chạy lặp không hoàn trùng; test đóng đồng thời review đạt | S4-04, S1-03 |
| S5-02 | Khiếu nại, admin quyết định, theo dõi hạn 3 ngày làm việc; bút toán bù khi quyết định thay đổi | Không sửa lịch sử; tiền trả bổ sung có nguồn theo chính sách S1; chỉ đúng bên xem hồ sơ; xử lý lặp không trả trùng; định nghĩa lịch ngày làm việc | S5-01, S2-04 |
| S5-03 | Yêu cầu rút ngân hàng: tối thiểu 30.000đ, giữ tiền, bảo vệ thông tin nhận | Không rút pending/vượt số dư; request đồng thời không chi quá số dư; thông tin ngân hàng mã hóa và che trên UI/log | S4-04 |
| S5-04 | Tạo lô thứ Sáu theo múi giờ Asia/Ho_Chi_Minh; trạng thái xử lý/thành công/thất bại | Mỗi yêu cầu chỉ thuộc một lô đang xử lý; mode mock không chuyển tiền; timeout/không rõ kết quả phải đối soát, không retry mù hoặc hoàn sớm | S5-03 |
| S5-05 | Đối soát ngày/tuần/tháng, phát hiện lệch và xuất Excel an toàn | Báo cáo khớp nạp/hold/thưởng/hoàn/phí/rút; cảnh báo lệch; không lộ tài khoản ngân hàng đầy đủ; xử lý dữ liệu có thể gây formula injection | S5-01–04 |
| S5-06 | Integration/concurrency test toàn vòng đời; runbook lỗi settlement/payout | Có bằng chứng rollback, idempotency, failure recovery và bút toán bù; mọi chênh lệch được giải thích trước Done | S5-01–05 |
| S5-07 | Rehearsal migration, backup/restore và lỗi job trên staging | Backup ra nơi tách volume DB; restore vào DB cô lập và đối chiếu sổ cái; migration chạy từ schema trước lên bản mới; có recovery plan, không làm mất dữ liệu staging đang dùng | S5-06, S1-04 |

**Demo/Gate M1:** đóng khảo sát → giữ nghĩa vụ chưa xử lý → hoàn dư đúng → rút mô phỏng → báo cáo khớp; khiếu nại được chấp nhận; trình bày restore và migration rehearsal. Core MVP chỉ chạy nội bộ staging, chưa mời người dùng công khai.

### Sprint 6 — CMS, dashboard và tích hợp thanh toán có điều kiện

**Sprint Goal:** có release candidate đủ nội dung/quản trị và hạ tầng production sẵn sàng nhưng chưa mở pilot trước UAT/gate.

| ID | Story/enabler và task triển khai | Acceptance criteria | Phụ thuộc |
|---|---|---|---|
| S6-01 | CMS chung: nội dung Trang chủ, Hoạt động, Tin tức, Liên hệ; draft/publish, tag, form liên hệ | Admin cập nhật và khách thấy bản published; có validation/sanitize, chống spam liên hệ; không gửi nội dung cá nhân vào log | S2-04, S2-05 |
| S6-02 | Văn bản/PDF, Tuyên dương/album, Thư viện theo năm/chủ đề; media storage | Đủ 8 mục gồm sàn khảo sát; lọc/tìm hoạt động; giới hạn kích thước/loại file, kiểm tra nội dung phù hợp và quyền upload; chặn file thực thi | S6-01 |
| S6-03 | Dashboard admin FR-43 và báo cáo người đăng, xuất danh sách lượt phản hồi | Có định nghĩa chỉ số doanh thu/thưởng/biên/valid/active; số liệu đối chiếu sổ cái; không xuất câu trả lời từ form ngoài hoặc dữ liệu không cần thiết | S5-05 |
| S6-04 | Adapter nạp QR/webhook và chi trả có điều kiện: sandbox, feature flag fail-closed | Nếu provider sandbox khả dụng: test chữ ký, amount/currency/reference, replay và webhook trùng; nếu chưa có provider giữ mock và ghi deferred, không chặn release mô phỏng; Gate B chỉ bắt buộc khi bật tiền thật | S5-06; sandbox cần provider |
| S6-05 | FR-16 uy tín/huy hiệu cơ bản **P1**, chỉ đưa vào nếu đã chốt quy tắc/capacity | Nếu thực hiện: quy tắc minh bạch, tính lại không cộng trùng, không đồng nghĩa xác minh chính thức; nếu hoãn ghi rõ phạm vi chưa đạt | S4-06, quyết định S1 |
| S6-06 | UX mobile, empty/loading/error, khả năng truy cập nội dung và privacy review | Các luồng chính dùng được trên điện thoại; form có label, focus/contrast đạt mục tiêu đã chốt; có điều khoản/đồng ý và hướng dẫn dữ liệu tối thiểu | S6-01–04 |
| S6-07 | Chuẩn bị prod: VPS/hosting, domain/HTTPS, reverse proxy, PostgreSQL Docker riêng, release pipeline và secrets | Có prod stack hạn chế truy cập, chưa mời người dùng; DB không public, user tối thiểu quyền, volume riêng; FE build tĩnh, không Vite dev server; image promote theo digest, approval thủ công, backup ngoài host, alert và kill switch được cấu hình; smoke/release/rollback rehearsal dùng dữ liệu giả đạt | S1-04, S5-07 |

**Demo/Gate M2:** đủ CMS/dashboard; release candidate có commit/image digest và bằng chứng staging; minh họa prod không dùng DB/secret staging và diễn tập release/rollback. Chỉ demo sandbox nếu có tích hợp; chưa đủ production readiness thì chưa đạt M2.

### Sprint 7 — Hardening, pilot và release

**Sprint Goal:** đưa ra quyết định phát hành dựa trên bằng chứng, không dựa vào việc hết tuần 14.

| ID | Story/enabler và task triển khai | Acceptance criteria | Phụ thuộc |
|---|---|---|---|
| S7-01 | Regression/E2E cả luồng thành công/lỗi, audit phân quyền, dependency/secret scan | Không còn lỗi critical/high chưa xử lý; test khóa tài khoản, OTP abuse, IDOR, upload, review/payout lặp đạt; hạn chế đã biết có ghi nhận | S2–S6 |
| S7-02 | Test tải và đo hiệu năng theo cấu hình/mix API/network đã chốt | Báo cáo API p95, lỗi, throughput, danh sách trên cấu hình mạng cụ thể; đối chiếu mục tiêu p95 <500 ms và tải trang <2s; 5.000 concurrent cần kịch bản/hạ tầng đo riêng, chưa test thì không tuyên bố đạt | S1-02, S7-01 |
| S7-03 | Xác nhận vận hành prod: backup tự động ngoài host, restore, alert và rollback | Dùng dữ liệu giả trước release để restore cô lập từ backup prod và đối chiếu; có retention, lịch restore drill, người xử lý; test alert; rollback/forward-fix tương thích schema, không xóa sổ cái | S5-07, S6-07 |
| S7-04 | UAT trên staging với 1–2 nhóm NCKH và khoảng 30 SV đồng ý tham gia | Có danh sách được phép, dữ liệu test, kịch bản, đồng ý tham gia, kết quả và lỗi; mô phỏng thông báo không có tiền thật; ghi số người thực tế, không coi đây là pilot production | S7-01, S6-06 |
| S7-05 | Sửa lỗi chặn UAT, hướng dẫn SV/người đăng/admin, release checklist | Lỗi blocker được test lại; release notes chỉ rõ phạm vi đạt/chưa đạt; hướng dẫn email lỗi/khiếu nại/rút/đối soát dùng được | S7-04 |
| S7-06 | Go/No-Go → promote release candidate → deploy prod → smoke test | Gate A và readiness đạt; Gate B thêm nếu tiền thật; phê duyệt có version/digest, đúng artifact staging, migration theo runbook; smoke test đạt trước mời người dùng; No-Go nếu còn blocker | S7-02, S7-03, S7-05 |
| S7-07 | Pilot production giới hạn 3–5 nhóm nếu tuyển đủ; giám sát và review | Chỉ bắt đầu sau S7-06; ghi mode tiền, số người thực, lỗi và phản hồi; có hỗ trợ/rollback/kill switch; đặt cửa sổ quan sát trong release checklist, nếu vượt sprint thì theo dõi sang sprint sau; review để quyết định mở rộng, không tự chuyển sang đại trà | S7-06 |

## 6. Các quyết định nghiệp vụ phải chốt trong Sprint 1

1. **Form ngoài:** mã hoàn thành được tạo/cài thế nào, người đăng đối chiếu lượt nộp với dữ liệu form bằng tham chiếu nào; giảm lộ danh tính và không tuyên bố mã dùng chung chống gian lận hoàn toàn.
2. **Suất:** lúc bắt đầu giữ bao lâu, retry/tiếp tục lượt cũ thế nào, giải phóng suất khi bỏ dở hoặc từ chối.
3. **72 giờ:** tính từ lúc nào; phản hồi rủi ro/khiếu nại có được miễn auto-approve; ai xử lý và SLA cho hàng đợi thủ công.
4. **Đóng khảo sát:** phản hồi đang chờ duyệt và khoảng thời gian khiếu nại cần giữ lại bao nhiêu ngân sách; không hoàn hết rồi mới phát hiện thiếu tiền.
5. **Khiếu nại:** hạn gửi, bằng chứng tối thiểu, lịch ngày làm việc, nguồn trả thưởng khi quyết định đảo ngược.
6. **Giá:** snapshot P/R/phụ phí, làm tròn, khoảng thời lượng hỗ trợ; ưu đãi chưa chốt không tự thêm.
7. **Danh tính:** email chỉ chứng minh quyền dùng hộp thư; không tự gán “SV chính thức”, khoa/ngành/năm từ chuỗi email. Sinh viên tự khai báo, admin xét khi có dấu hiệu.
8. **Rút tiền:** ngân hàng trước, ví điện tử P1; cutoff thứ Sáu, phí, thay đổi thông tin nhận, pending/unknown và xử lý thủ công có audit.
9. **Thông tin công khai:** nội dung/logo/ảnh được phép sử dụng; luôn phân biệt dự án cá nhân với website chính thức.

## 7. Release gate

### Gate môi trường — bắt buộc trước pilot production

- M0/M1/M2 có bằng chứng hoặc ngoại lệ giảm phạm vi được ghi rõ; không miễn kiểm soát xác thực/tiền.
- Dev/staging/prod tách DB, volume, tài khoản, khóa phiên, email và thanh toán; xác nhận không có kết nối chéo và không bê số dư test sang prod.
- Prod HTTPS, DB không public, admin MFA, secret không ở Git/frontend; H2 console/debug tắt; Swagger được tắt hoặc bảo vệ theo quyết định.
- Có commit + digest/version release candidate, test staging/UAT đạt; promote đúng artifact, phê duyệt thủ công và smoke test sau deploy.
- Migration/backup ngoài host/restore/rollback hoặc forward-fix đã diễn tập; có log không lộ dữ liệu, alert, người xử lý và cách dừng giao dịch.
- Tối thiểu phải có kế hoạch hạn mức/người dùng/cửa sổ quan sát pilot, tiêu chí dừng và tiêu chí đánh giá lại trước mở rộng.

### Gate A — MVP mô phỏng

- OTP nhận được tại email trường, có chống lạm dụng; phân quyền và MFA admin đạt test.
- Luồng khảo sát → giữ ngân sách test → thưởng → hoàn/rút mô phỏng → đối soát chạy xuyên suốt và không ghi trùng.
- Có 8 mục nội dung và CMS theo phạm vi, hoặc ghi rõ và phê duyệt phần chưa hoàn thành trước khi gọi là release giảm phạm vi.
- Mã xác nhận form ngoài và giới hạn xác minh SV được thông báo rõ.
- Không có endpoint/cấu hình vô tình kích hoạt tiền thật; số dư thử nghiệm không thể rút tiền thật.
- Backup/restore, log, giám sát, kiểm thử và UAT có bằng chứng. Các mục tiêu tải chưa đạt được ghi thành giới hạn, không tự bỏ yêu cầu PRD.

### Gate B — Bật tiền thật (bổ sung, không thay Gate A)

- Làm rõ chủ thể vận hành, điều kiện pháp lý/thuế và điều khoản chi trả; không cần CNTT trường nhưng vẫn cần cơ sở phù hợp cho giao dịch tiền thật.
- Có provider/tài khoản hợp lệ và kiểm thử chữ ký webhook, idempotency, lỗi/timeout, đối soát, chi trả thất bại và bút toán bù.
- Có người chịu trách nhiệm duyệt lô, xử lý tranh chấp/sai lệch, bảo vệ thông tin ngân hàng; có MFA và audit thao tác đặc quyền.
- Đã thử giao dịch giá trị nhỏ theo điều kiện provider và đối chiếu được chứng từ, không sử dụng số dư mock.
- Có nút/tùy chọn dừng nhận nạp/chi khi sự cố, runbook và hạn mức pilot.

## 8. Chuẩn bị tracking và mẫu issue

### Công cụ và cấu trúc tracking

Đã dùng **GitHub Issues + GitHub Projects** tại [Project 5](https://github.com/users/Anphan0612/projects/5). Có Kanban, Sprint 1, Product Backlog, Sprint Forecast, Blocked, Release Readiness và Epics. Kanban là cách hiển thị workflow, không thay Sprint Planning/Review. Cấu hình thực tế và giới hạn kiểm chứng được ghi trong [GITHUB_TRACKING.md](GITHUB_TRACKING.md).

- Epic E01–E08: issue cha hoặc trường Epic. Dòng backlog là issue con; công việc FE/BE/test nhỏ dùng checklist, không nhân bản cùng một story thành nhiều issue không có giá trị nghiệm thu riêng.
- Iteration: S1–S7, hai tuần, chỉ gắn ngày khi có ngày bắt đầu thực tế. Milestone M0–M4 dùng để theo dõi kết quả sản phẩm, không thay cho Iteration.
- Status: `Backlog`, `Ready`, `In Progress`, `Review/Test`, `Done`; `Blocked` là label/field kèm lý do, owner gỡ chặn và ngày kiểm tra lại. Không đóng item đang blocked.
- Fields tối thiểu: Backlog ID, Epic, Type (Story/Enabler/Spike/Bug), Priority, Status, Iteration, Target Milestone, Assignee, Estimate; issue body ghi Dependencies, Target Environment, AC, Evidence và Release Mode.
- Ngày/estimate/owner chưa xác định để trống hoặc TBD có chủ đích; không tạo dữ liệu giả để board trông hoàn chỉnh. Target Environment có thể có nhiều giá trị; môi trường không phải trạng thái tiến độ.
- View đề xuất: Product Backlog theo priority; Current Sprint theo status; Roadmap theo iteration/milestone; Blocked; Release Readiness.
- Chỉ tự động link PR/CI và đưa vào Review/Test nếu phù hợp. Không tự chuyển Done khi merge nếu chưa có staging evidence/AC; production phải có approval riêng, không auto-deploy từ mọi branch/PR.
- Các issue nghiệp vụ gắn epic theo bảng §2; hạ tầng môi trường thuộc E01, kiểm tra readiness/pilot thuộc E08. Một issue có epic chính, liên kết epic khác nếu cần.

### Quy tắc baseline trước import

1. Mỗi Backlog ID duy nhất; giữ ID khi đổi sprint, không tạo issue mới cho cùng item.
2. Kiểm kê code không đồng nghĩa Done; chỉ đánh dấu hoàn thành khi có evidence đạt DoD.
3. Dependencies dùng ID thực; khi tạo issue đổi thành liên kết issue tương ứng. Các nhóm `S2–S6`/`S4-01–05` phải được mở thành danh sách dependency cụ thể khi refinement, tránh link một chuỗi mơ hồ.
4. Mặc định mọi item ở Backlog. Chỉ item đủ DoR và vừa capacity mới vào sprint hiện hành; S2–S7 là forecast.
5. P1 và sandbox tùy chọn phải ghi điều kiện; không để chúng chặn bản mô phỏng ngoài ý muốn. Không bỏ một item bảo mật P0 bằng cách đổi nhãn.
6. Baseline này đã được tạo trên GitHub: 8 epic + 47 task và milestone M0–M4. Mọi item ở Backlog khi import; không tự khởi động sprint. Không import lại thành issue mới; tra mapping trong `github-tracking.json`.

### Mẫu issue

```text
Backlog ID / Epic / Type:
Iteration dự kiến / Target Milestone:
Target Environment: dev / staging / prod [có thể nhiều giá trị]
Release Mode: simulated / real-money-conditional / not-applicable
Tiêu đề:
User story: Là [vai trò], tôi muốn [hành động], để [giá trị].
Priority: P0 / P1 / P2
Estimate: [ước lượng sau refinement]
Owner:
Dependencies: [ID, sau import thay bằng issue link]
Blocked reason / người gỡ chặn / ngày kiểm tra lại:
Acceptance criteria: [Given / When / Then hoặc checklist đo được]
Subtasks:
- API + validation + quyền
- Schema/migration + transaction nếu cần
- UI + loading/empty/error
- Unit/integration/E2E phù hợp
- Docs + staging + demo
Evidence: [test run, staging demo, PR/diff, commit/image digest nếu có]
Release/rollback notes: [nếu ảnh hưởng deploy/schema/dữ liệu]
```

Theo dõi mỗi sprint: Sprint Goal đạt/chưa đạt, story Done, story bị chặn và lý do, lỗi thoát ra UAT, kết quả CI, dữ liệu đối soát. Không dùng số dòng code làm thước đo tiến độ. Các KPI 20 nhóm, 500 SV, 3.000 phản hồi/tháng và biên lợi nhuận thuộc giai đoạn sau ra mắt, không thay cho nghiệm thu phần mềm.

## 9. Bước thực hiện tiếp theo

1. Mở [Kanban](https://github.com/users/Anphan0612/projects/5/views/2), xác định ngày bắt đầu, capacity và ngân sách staging/prod; chưa coi forecast là cam kết.
2. Dùng epic/task đã tạo và mapping trong `github-tracking.json`; field Sprint S1–S7 đang là single-select chưa có ngày, estimate/assignee chưa chốt. Không tạo lại backlog.
3. Bắt đầu refinement [S1-01 (#9)](https://github.com/Anphan0612/HCMUE_Project/issues/9) để xác định phần tái sử dụng/cần sửa; tách item lớn, điền estimate/owner/AC và kéo lượng công việc đủ DoR, vừa capacity vào Ready.
4. Sau mỗi review cập nhật forecast và bằng chứng milestone; nếu không đạt M0/readiness thì điều chỉnh lịch, không bỏ qua gate.
5. Chỉ mở pilot sau UAT → approval → deploy prod → smoke test; sau pilot mới quyết định kế hoạch vận hành/mở rộng.
