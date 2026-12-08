# Giới hạn form ngoài, gate tiền thật, backlog test — S1-06

- Task: [S1-06 #14](https://github.com/Anphan0612/HCMUE_Project/issues/14), epic [E01 #1](https://github.com/Anphan0612/HCMUE_Project/issues/1). Thiết kế liên quan: [workflow revision 2](WORKFLOW_STATE_MACHINE.md), [bảng chuyển trạng thái](WORKFLOW_TRANSITIONS.md) và [ledger](LEDGER_ACCOUNTING_MODEL.md); đều là đề xuất cần duyệt trước khi chốt.
- **Tài liệu hướng dẫn/đề xuất, không phải mô tả các kiểm soát đã triển khai trong code ứng dụng.** Kết quả mô phỏng tái lập và mẫu form giả của spike [S1-07 #15](https://github.com/Anphan0612/HCMUE_Project/issues/15) xem tại [EXTERNAL_FORM_SPIKE.md](EXTERNAL_FORM_SPIKE.md). Các quy tắc dưới đây vẫn là mục tiêu cần phê duyệt, triển khai ở S4/S5 và kiểm chứng runtime; không làm gate tự động đạt.

## 1. Form ngoài: giới hạn phải thông báo rõ

Hệ thống **không** nhìn thấy câu trả lời hay việc nộp trong Google Forms/MS Forms. Căn cứ duy nhất là mã xác nhận do SV nhập.

- **Mã xác nhận không chứng minh chắc chắn SV đã hoàn thành**: SV có thể chia sẻ mã, đọc trước mã ở trang cuối, hoặc tự điền mã mà không trả lời nghiêm túc.
- Thời gian làm là thời gian giữa `start` và `submit` đo ở server, không phải thời gian thực sự làm form.
- Không thể đảm bảo một người = một tài khoản (FR-32); chống gian lận chỉ giảm rủi ro.
- Hệ thống không lưu câu trả lời form ngoài, không xuất câu trả lời. Người đăng chịu trách nhiệm dữ liệu trong form của mình.

Các giới hạn này phải hiển thị cho người đăng (khi tạo khảo sát) và cho SV (khi bắt đầu).

## 2. Hướng dẫn người đăng: đặt mã ở cuối form

1. **Đề xuất:** sinh mã **12 ký tự base32**, mỗi ký tự chọn đồng đều từ bộ `ABCDEFGHIJKLMNOPQRSTUVWXYZ234567` bằng **CSPRNG** (60 bit entropy, xấp xỉ 60 bit). Mã độc lập cho từng **khảo sát/phiên bản mã**; không tự chọn mã dễ đoán hoặc tái sử dụng. Chỉ người đăng được cấp quyền mới nhận mã qua luồng quản trị để đặt vào form, không qua API công khai. Mục tiêu phía server là chỉ lưu **HMAC ràng buộc survey ID + code version + mã, kèm `keyID`**, khóa bí mật tách khỏi DB; so sánh constant-time, không ghi mã/khóa vào log. **HMAC + `keyID` và các bảo vệ này chưa được triển khai/kiểm chứng**; không hiểu là hiện trạng chỉ lưu băm an toàn.
2. Đặt mã **ở trang xác nhận/lời cảm ơn cuối form** (không ở mô tả hoặc trang đầu).
3. Bắt buộc các câu hỏi chính (Required) để không thể nhảy qua; khuyến khích bật attention check (FR-31) và chặn nhiều lượt nộp nếu nền tảng form hỗ trợ.
4. Không yêu cầu SV nhập thông tin định danh không cần thiết; nếu muốn đối chiếu, dùng **mã tham chiếu lượt làm** (xem §3) chứ không dùng email.
5. Cân nhắc mã động theo lượt (mã khác nhau mỗi SV) nếu form hỗ trợ; nếu không, chấp nhận rủi ro chia sẻ mã và theo dõi tỷ lệ bất thường. **Mã chung vẫn không phải bằng chứng hoàn thành**, dù entropy cao hay lưu bằng HMAC.

### 2.1. Chống đoán mã — đề xuất, chưa triển khai

- Tối đa **5 lần thử mã cộng dồn trên participation** (kể cả lần thử đúng); tăng bộ đếm nguyên tử, lưu bền. Không reset bởi TTL của lượt giữ suất, abandon, `start` lại, restart server, đổi email/IP hoặc đổi phiên bản mã. Retry cùng idempotency key không bị tính thêm; không cho cùng key với payload khác.
- Bộ đếm mã sai là **dữ liệu đếm**, không phải một trạng thái workflow cho mỗi lần sai. Khi hết ngân sách thử mà chưa nộp thành công, chặn tiếp bằng `CODE_LOCKED`; phải có lối thoát **admin có lý do và audit**, không tự mở bằng TTL/restart. Chính sách ngoại lệ/mở khóa phải được chốt trong workflow, không âm thầm cấp lại 5 lần.
- Bổ sung rate limit phía server theo email đã xác thực, IP, khảo sát và toàn hệ thống, kể cả gửi đồng thời/nhiều instance; ngưỡng và cửa sổ cần chốt và thử tải. Đây là lớp bổ sung, không thay bộ đếm participation; cân nhắc IP dùng chung để tránh khóa oan.
- Đổi/thu hồi mã phải có phiên bản, audit và chính sách hiệu lực rõ; attempt gắn phiên bản cụ thể, không âm thầm chấp nhận mã cũ. Không trả mã, HMAC hay khóa qua API công khai, lỗi, export hoặc telemetry.

## 3. Cách đối chiếu lượt nộp

Đề xuất, cần xác thực bằng spike S1-07:

| Cách | Mô tả | Hạn chế |
|---|---|---|
| Mã tham chiếu lượt | Cấp tham chiếu không chứa email/MSSV, gắn participation và child attempt cụ thể; SV dán vào form; người đăng đối chiếu với danh sách được phép xuất | Khác mã xác nhận chung; không phải credential hay bằng chứng hoàn thành; tham chiếu lượt cũ không cho phép nộp lượt mới |
| Đối chiếu số lượng | So số phản hồi form với số lượt PENDING_REVIEW | Chỉ phát hiện lệch tổng, không chỉ ra lượt gian lận |
| Đối chiếu thời điểm | So giờ nộp form với giờ `submit` | Lệch múi giờ/độ trễ; chỉ tham khảo |

Người đăng có thể **đề nghị từ chối kèm lý do/bằng chứng tối thiểu** theo luồng duyệt được phân quyền; hệ thống không tự kết luận gian lận. `MANUAL_REVIEW` là hàng đợi **chỉ admin được xử lý**, không phải đường tắt để người đăng tự duyệt nghi vấn của mình.

### 3.1. Ràng buộc workflow và tiền — đề xuất cần đồng bộ

Các bất biến dự kiến dưới đây phải thống nhất với [WORKFLOW_STATE_MACHINE.md](WORKFLOW_STATE_MACHINE.md) và [LEDGER_ACCOUNTING_MODEL.md](LEDGER_ACCOUNTING_MODEL.md); không khẳng định code hiện tại đã bảo đảm:

- Một **participation chuẩn duy nhất `UNIQUE(survey, student)`**, chứa lịch sử và bộ đếm bền vững; nhiều lần `start` không tạo participation mới để né hạn mức. Child attempt thông thường chỉ được lặp sau khi attempt trước **hết TTL hoặc abandon**; không có hai attempt giữ suất còn hiệu lực cùng participation. Ngoại lệ sau CODE_LOCKED/CANCELLED phải qua command admin A09 có case/lý do/grant và không sửa lịch sử/counter.
- Tối đa **một submission duy nhất trên participation** (`UNIQUE(participation)`), không phải một submission cho mỗi attempt. Kiểm tra TTL bằng giờ server ngay trong giao dịch nộp; worker TTL chạy muộn không làm lượt hết hạn còn hợp lệ. Attempt cũ không được nộp sau khi attempt mới đã giữ suất.
- Khảo sát bị dừng phải đóng nhận **start mới**, kể cả race với `start`. Việc xử lý attempt đang chạy phải theo workflow đã chốt, không tự suy diễn hủy submission/quyền khiếu nại hay giải phóng nghĩa vụ tiền.
- Với giá suất **P**, submission bị từ chối vẫn giữ **P trong appeal reserve trong toàn cửa sổ khiếu nại và khi còn tranh chấp**; **suất cũng tiếp tục chiếm capacity** đến quyết định từ chối cuối cùng, nên không đồng thời hoàn cho người đăng, cấp suất thay thế hoặc chi P lần nữa. Hết cửa sổ mà không có tranh chấp hoặc đã xử lý cuối cùng mới quyết toán theo ledger, đúng một lần. Thắng khiếu nại được chi từ reserve đó; **không dựa vào số dư nền tảng có thể có về sau**.
- Giữ suất, hết hạn/abandon, submit, duyệt, khiếu nại và giải phóng tiền phải nguyên tử/idempotent theo bất biến workflow/ledger; thu hồi quyền tài khoản không tự xóa nghĩa vụ đã phát sinh.

### 3.2. Từ chối để lấy dữ liệu miễn phí — không thể ngăn tuyệt đối

Người đăng đã có câu trả lời trên form ngoài có thể từ chối trả thưởng nhưng vẫn giữ/sử dụng dữ liệu đó; nền tảng **không thể thu hồi hoặc ngăn sử dụng dữ liệu đã thu ngoài hệ thống**. Đề xuất: lý do từ chối có thể kiểm tra, kênh khiếu nại cho SV, admin độc lập rà soát; giữ reserve và tạm dừng công bố khảo sát/nhận thêm lượt hoặc chi trả liên quan khi có dấu hiệu lạm dụng, thay vì chỉ tin người đăng. Không yêu cầu nhập hàng loạt câu trả lời nhạy cảm làm bằng chứng.

Đề xuất thiết kế chỉ số trước pilot: tỷ lệ từ chối, tỷ lệ thắng khiếu nại trên **khiếu nại đã xử lý**, thời gian xử lý và phần tiền đang dự phòng; phân tầng theo khảo sát/người đăng. Phải chốt **cỡ mẫu tối thiểu** và ngưỡng cảnh báo trước khi dùng để quyết định; mẫu nhỏ chỉ kích hoạt rà soát, không tự kết luận gian lận. Admin review/hold công bố/chi trả là biện pháp giảm rủi ro, không bảo đảm chất lượng hay quyền kiểm soát dữ liệu ngoài nền tảng.

## 4. Rủi ro form ngoài chưa giải quyết

| Rủi ro | Mức | Ghi chú |
|---|---|---|
| Chia sẻ mã/thông đồng | Cao | Mã theo khảo sát/phiên bản, giới hạn thử và thời gian tối thiểu chỉ giảm đoán mã; không ngăn người đăng/SV thông đồng chia mã hoặc tự giao dịch lấy thưởng |
| Chiếm giữ suất (seat hoarding) | Cao | Nhiều tài khoản giữ suất để chặn SV khác; đề xuất một attempt hiệu lực/participation, TTL, giới hạn start đồng thời/tần suất và admin rà soát; vẫn còn rủi ro Sybil |
| Từ chối để lấy dữ liệu miễn phí | Cao | Dữ liệu đã thu ở form ngoài không thể thu hồi; xem reserve/khiếu nại và chỉ số tại §3 |
| Mất kết nối giữa chừng | Trung bình | Attempt còn TTL có thể tiếp tục; chỉ tạo attempt mới sau expiry/abandon, không reset bộ đếm mã |
| Form bị xóa/đổi sau khi đăng | Trung bình | Người đăng chịu trách nhiệm; kiểm duyệt link định kỳ |
| Link độc hại/phishing | Cao | Kiểm duyệt trước ACTIVE, chặn miền ngoài allowlist *(đề xuất)*, cảnh báo SV khi rời trang |
| Lộ danh tính SV cho người đăng | Trung bình | Chỉ hiện mã tham chiếu cho người đăng, không email |
| Người đăng không duyệt | Trung bình | Mốc tự duyệt 72 giờ (FR-06) là yêu cầu sản phẩm cần chốt/kiểm chứng, không phải thời hạn pháp luật; không được vượt qua MANUAL_REVIEW, tranh chấp hoặc hold admin |

## 5. Gate tiền thật (Gate B) — checklist

**Mặc định: đóng.** Nền tảng chỉ chạy mô phỏng cho tới khi toàn bộ mục sau có bằng chứng (từ [AGILE_SPRINT_PLAN](AGILE_SPRINT_PLAN.md) §7).

- [ ] Chủ thể vận hành, điều kiện pháp lý/thuế, điều khoản chi trả được làm rõ.
- [ ] Provider/tài khoản hợp lệ; test chữ ký webhook, idempotency, lỗi/timeout, đối soát, chi trả thất bại và bút toán bù.
- [ ] Có người chịu trách nhiệm duyệt lô, xử lý tranh chấp/sai lệch; bảo vệ thông tin ngân hàng (mã hóa, che, không log).
- [ ] MFA và audit thao tác đặc quyền cho admin.
- [ ] Thử giao dịch giá trị nhỏ theo điều kiện provider, đối chiếu chứng từ; không dùng số dư mock.
- [ ] Công tắc dừng nhận nạp/chi khi sự cố, runbook, hạn mức pilot.
- [ ] Gate A (MVP mô phỏng) và gate môi trường đạt trước.
- [ ] Cưỡng chế bằng code: cờ cấu hình `fail-closed` mặc định tắt; số dư test không thể rút thật.

**Hiện trạng: 0/8 đạt.** Code hiện có top-up cộng số dư tùy ý và withdrawal debit ngay mà không có cưỡng chế mô phỏng — xem [kiểm kê](REPOSITORY_AUDIT.md) §5.

## 6. Rủi ro tiền chưa giải quyết

1. Không có công tắc cưỡng chế mô phỏng trong code.
2. Ledger chưa bảo toàn (hold/reward không cân P/R/phí); chưa có đối soát.
3. Nạp tiền chưa có xác minh thanh toán; rút tiền chưa có hàng đợi/lô/khôi phục lỗi.
4. Chưa xác định chủ thể vận hành, nghĩa vụ thuế/pháp lý.
5. Chưa có provider; S6-04 là có điều kiện, không chặn release mô phỏng.
6. Thông tin ngân hàng hiện đi qua query/plaintext.
7. Chiếm tài khoản rồi đổi người nhận ngân hàng trước lúc rút; thông đồng người đăng/SV/admin, tự giao dịch và tự duyệt (self-dealing/self-approval) có thể rút cạn ngân sách dù mã hợp lệ.

### 6.1. Kiểm soát chi trả/đặc quyền — đề xuất chưa triển khai

- **Maker-checker:** người tạo/sửa lô không được duyệt lô đó; không tự duyệt giao dịch/khảo sát có lợi ích liên quan. Admin xử lý nghi vấn/khiếu nại phải độc lập; ngoại lệ cũng cần phê duyệt độc lập và audit. MFA không thay cho tách nhiệm vụ.
- Đổi người nhận ngân hàng cần xác thực lại, thông báo chủ tài khoản và audit; **cooldown 24 giờ chỉ là phương án ứng viên**, chưa phải chính sách đã duyệt hay thời hạn pháp luật. Khóa snapshot người nhận + phiên bản tại lúc tạo yêu cầu/lô; thay đổi sau đó không được sửa ngầm đích chi đã duyệt. Nếu cần đổi phải hủy/tạo lại và duyệt lại theo trạng thái cho phép.
- Thu hồi quyền/khóa tài khoản phải được kiểm tra lại tại các điểm chuyển tiền, kể cả worker; dừng chi mới để rà soát chứ không tịch thu nghĩa vụ. Kết quả provider `UNKNOWN` phải giữ trạng thái chờ đối soát, không retry bằng giao dịch mới hoặc hoàn hold khi chưa biết kết quả.
- Lô bị từ chối không được gửi; các dòng bị từ chối/không hợp lệ cần kết quả rõ ràng, không bỏ qua âm thầm. Giao dịch đã gửi không được sửa người nhận; callback, retry, hủy, từ chối và đối soát phải idempotent, không chi/hoàn hai lần.
- Audit append-only/bất biến cho đổi người nhận, tạo/duyệt/từ chối lô, chuyển tiền, review/khiếu nại, mở khóa và ngoại lệ: actor, vai trò, thời điểm server, lý do, correlation ID và thay đổi đã tối thiểu hóa/che dữ liệu. Không cho admin sửa/xóa lịch sử để che hành vi; bảo vệ tính toàn vẹn và kiểm tra audit là điều kiện cần bằng chứng cho gate.

### 6.2. Dữ liệu cá nhân và rà soát pháp lý bắt buộc

**Đề xuất, legal-review-required; không tuyên bố tuân thủ pháp luật.** Không lưu câu trả lời form ngoài không có nghĩa nền tảng không xử lý dữ liệu cá nhân. Trước pilot dùng dữ liệu thật cần:

- **Data map:** email/MSSV nếu có, tham chiếu participation, IP/thiết bị, lịch sử khảo sát, bằng chứng khiếu nại, thông tin ngân hàng, ledger và audit; ghi mục đích, căn cứ xử lý, luồng thu thập/chia sẻ, nơi lưu, người được truy cập, thời hạn giữ và cách xóa. Tham chiếu giả danh vẫn có thể liên kết tới một người.
- Xác định theo thực tế bên **kiểm soát (controller), xử lý (processor)** và bên liên quan giữa chủ vận hành, người đăng, Google/Microsoft, email/hosting, provider chi trả; không chỉ đẩy mọi trách nhiệm cho người đăng bằng điều khoản. Rà soát thông báo quyền riêng tư, sự đồng ý phù hợp theo từng mục đích, bằng chứng phiên bản/thu hồi, quyền chủ thể và quy trình sự cố với tư vấn pháp lý.
- Chốt retention/xóa cho DB, export, log, backup và bên xử lý; giải quyết **xung đột quyền xóa với ledger/audit bất biến và nghĩa vụ lưu giữ**: tối thiểu hóa, tách định danh khỏi sự kiện tài chính, che/giả danh hóa khi phù hợp, hạn chế truy cập và chỉ giữ phần cần thiết theo căn cứ/thời hạn được duyệt. Không coi audit bất biến là lý do giữ toàn bộ PII vô hạn; không sửa bút toán để đáp ứng yêu cầu xóa.
- Đánh giá việc **chuyển dữ liệu ra nước ngoài/xuyên biên giới**, kể cả form, email, hosting, log và nhà thầu phụ; rà soát hồ sơ đánh giá tác động, nơi lưu/nhận dữ liệu và hợp đồng provider/processor. Tư vấn pháp lý phải xác nhận nghĩa vụ, thủ tục, thời hạn và văn bản áp dụng trước vận hành; tài liệu này không ấn định hạn luật định chưa kiểm chứng.

**Nguồn chính thức đã tra cứu ngày 21/11/2026:**

| Nguồn | Phần đã xác minh và giới hạn |
|---|---|
| [Nghị định 13/2023/NĐ-CP — Cổng văn bản Chính phủ](https://vanban.chinhphu.vn/default.aspx?docid=207759&pageid=27160) | Đã đọc trang thuộc tính: ban hành 17/04/2023, ngày hiệu lực ghi 01/07/2023. Đây không đủ chứng cứ rằng văn bản vẫn là căn cứ hiện hành duy nhất vào năm 2026. |
| [Luật Bảo vệ dữ liệu cá nhân 91/2025/QH15 — Cổng văn bản Chính phủ](https://vanban.chinhphu.vn/default.aspx?docid=214590&pageid=27160) | Đã đọc trang thuộc tính: ban hành 26/06/2025, hiệu lực 01/01/2026. Phải đưa luật mới vào rà soát, không chỉ đối chiếu Nghị định 13/2023. |
| [Nghị định 356/2025/NĐ-CP — Cổng văn bản Chính phủ](https://vanban.chinhphu.vn/default.aspx?docid=216387&pageid=27160) | Đã đọc trang thuộc tính: quy định chi tiết thi hành Luật Bảo vệ dữ liệu cá nhân, ban hành 31/12/2025, hiệu lực 01/01/2026. Chưa kiểm chứng toàn văn bản ký/điều khoản thay thế, chuyển tiếp trong lần rà soát này. |

Một số URL `chinhphu.vn` trả lỗi bảo trì; các trang thuộc tính `vanban.chinhphu.vn` ở trên đọc được. Kết quả tìm kiếm còn chỉ ra Điều 42 Nghị định 356/2025 về việc Nghị định 13/2023 hết hiệu lực, nhưng chưa đối chiếu được điều khoản đó từ toàn văn chính thức nên **không dùng như kết luận pháp lý đã xác minh**. Cần pháp chế kiểm tra bản ký, hiệu lực/thay thế/chuyển tiếp và mọi sửa đổi đến ngày triển khai; danh sách nguồn này không phải kiểm kê pháp luật đầy đủ hay chứng nhận tuân thủ.

## 7. Backlog test và dữ liệu giả

**Dữ liệu giả (không dùng dữ liệu thật):**

- Unit test dùng `test.user01@example.invalid` với validator miền SV được mock/inject; không nới validator production để phục vụ test. **Không sinh hoặc gửi tới địa chỉ ngẫu nhiên dưới miền SV thật**: có thể trúng hộp thư của người thật, không an toàn dù tên bắt đầu bằng `test`.
- Integration/dev dùng Mailpit **chặn bắt toàn bộ người nhận**, kiểm tra cấu hình fail-closed, không relay và không có SMTP thật/credential thật; địa chỉ đích vẫn dùng miền giả. Kiểm tra cả mail trong queue/worker để tránh rò ra SMTP thật khi retry.
- Chỉ test hộp thư thật khi **chủ hộp thư đồng ý**, dùng allowlist người nhận có kiểm soát, không gửi hàng loạt. Tên/MSSV tổng hợp có nhãn giả, không cố mô phỏng người thật; ví test có nhãn mô phỏng; form mẫu riêng không chứa dữ liệu thật.

| Nhóm test | Trường hợp chính | Task đích |
|---|---|---|
| OTP | Hết hạn, sai mã, replay, thay mã cũ, gửi đồng thời, attempts lưu bền, gửi lỗi fail closed | S1-05, S2-01 |
| Phân quyền | IDOR ví/khảo sát, SV gọi API admin, khóa tài khoản mất quyền | S2-02, S2-04 |
| Participation/attempt | Hai start đồng thời cùng SV/khảo sát chỉ một participation và một attempt hiệu lực; chỉ retry sau expiry/abandon; sau submission không tạo submission thứ hai dù start lại/đổi mã | S4 |
| Giữ suất/TTL | Hai SV tranh suất cuối; submit sát/sau TTL khi worker hết hạn chạy muộn; expire/abandon/start/submit chạy đồng thời; attempt cũ nộp sau khi suất đã cấp lại; không âm suất, không double-book/giải phóng hold hai lần | S4 |
| Sinh/lưu mã | Đúng 12 ký tự base32, nguồn CSPRNG và ánh xạ đồng đều (review thiết kế, không suy entropy từ test thống kê); độc lập survey/version; HMAC ràng buộc đúng context, keyID/rotation; mã cũ bị thu hồi; không lộ mã/HMAC qua public API, export, lỗi hoặc log | S4 |
| Thử mã/rate limit | 5 lần cộng dồn kể cả đúng; nhiều request/instance không vượt ngân sách; idempotent retry không tính lại; TTL/abandon/start/restart/đổi version không reset; rate limit email/IP/survey/global; CODE_LOCKED chỉ qua escape admin có audit, không reset ngầm | S4 |
| Nộp/review | Nộp lặp một submission/participation; quá nhanh vào MANUAL_REVIEW chỉ admin xử lý, owner/SV bị chặn; submit đồng thời thu hồi mã/khóa quyền; tự duyệt không vượt hold/review/tranh chấp | S4, S5-01 |
| Dừng/duyệt | Stop/start race không nhận start sau khi dừng; duyệt/từ chối/đóng/tự duyệt đồng thời idempotent; quyết định có lý do, giữ đúng nghĩa vụ attempt/submission cũ theo workflow | S4, S5-01 |
| Từ chối/khiếu nại | P giữ trong reserve xuyên cửa sổ và tranh chấp; reject/appeal/close/refund/cashout/worker đồng thời không tái sử dụng cùng P hay double-book suất; appeal thắng chỉ chi một lần từ reserve; appeal sát hạn/worker muộn không giải phóng sớm | S4, S5-01, S5-06 |
| Chống lạm dụng | Seat hoarding nhiều tài khoản; chia mã/thông đồng/tự giao dịch; từ chối hàng loạt lấy dữ liệu miễn phí; ngưỡng mẫu tối thiểu và tỷ lệ thắng appeal đúng mẫu số; admin hold công bố/chi trả, không hứa ngăn sử dụng dữ liệu ngoài form | S1-07, S4, S5-01 |
| Sổ cái | Bảo toàn P = R + (P−R), rollback, idempotency, không âm, reserve tách khỏi available/refund; bút toán bù khi quyết định đảo, không sửa lịch sử | S3-02, S5-06 |
| Rút/quyền bị thu hồi | Dưới 30.000đ/vượt số dư theo yêu cầu sản phẩm cần chốt; hai cashout đồng thời, cashout đua revoke/khóa tài khoản và worker đang chạy; không chi mới trái quyền hoặc xóa nghĩa vụ cũ | S5-03, S5-04 |
| Lô/provider | Maker không tự duyệt; reject cả lô/từng dòng đua approve/send; gửi đúng một lần; timeout/UNKNOWN đua callback/retry/reconcile không gửi lại hoặc hoàn hold sớm; webhook lặp/sai thứ tự không chi/hoàn kép | S5-03, S5-04 |
| Đổi người nhận | Đổi trước/sau tạo/duyệt/gửi lô, kể cả UNKNOWN và retry; snapshot/version không bị mutate; phương án cooldown 24h kiểm tra biên thời gian nếu được duyệt; đổi đích phải theo hủy/tạo lại/duyệt lại, không sửa giao dịch đã gửi | S5-03, S5-04 |
| Audit/riêng tư | Actor/lý do/correlation ID đủ cho review/unlock/recipient/batch; chống sửa/xóa audit, không ghi OTP/mã/bank plaintext; fail-closed khi không thể ghi audit bắt buộc; quyền xóa/retention/backup/legal hold không phá ledger bất biến hay giữ PII vô hạn | S2-04, S5-05, S5-06 |
| Mail/dữ liệu giả | example.invalid + validator mock; mọi recipient/queue/retry bị bắt vào Mailpit, không relay/SMTP thật; cấu hình sai không gửi; hộp thư thật chỉ allowlist có chủ đồng ý | S1-05, S2-01 |
| Đối soát | Khớp nạp/giữ/thưởng/hoàn/phí/rút, phát hiện lệch, escape công thức Excel | S5-05 |
| Form ngoài | Spike S1-07: đặt mã, đối chiếu, chia sẻ mã, mất kết nối | S1-07 |

## 8. Mức hoàn thành

Đã sửa đề xuất đặt mã/đối chiếu, bất biến participation/attempt/submission, reserve khiếu nại, threat model, dữ liệu giả an toàn và backlog race test; bổ sung nguồn pháp lý chính thức cùng giới hạn xác minh. **Không phải bằng chứng đã triển khai hoặc đã chạy test.** Bộ workflow/transition contract/ledger đã được viết để đối chiếu, nhưng vẫn cần review nhất quán, chốt chính sách và legal review; **chưa** được chủ dự án phê duyệt và chưa thử nghiệm form thật (S1-07). Giữ nguyên **8 mục gate chưa đánh dấu, 0/8 đạt; Gate B đóng**.
