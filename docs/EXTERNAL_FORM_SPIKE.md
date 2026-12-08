# Báo cáo Spike Form Ngoài — S1-07

- **Task:** [S1-07 #15](https://github.com/Anphan0612/HCMUE_Project/issues/15) (Epic [E01 #1](https://github.com/Anphan0612/HCMUE_Project/issues/1), Sprint 1 / Milestone `M0`).
- **Phụ thuộc:** [S1-06 #14](https://github.com/Anphan0612/HCMUE_Project/issues/14) ([GATES_EXTERNAL_FORM_MONEY.md](GATES_EXTERNAL_FORM_MONEY.md)).
- **Timebox:** ≤ 1 ngày làm việc. Đầu ra là bằng chứng kỹ thuật, mẫu form giả và quyết định workflow cho Sprint 4 (`S4-01`–`S4-05`), **không phải** tính năng production đã hoàn chỉnh.
- **Script tái lập:** `scripts/spike-external-form.mjs` (Node.js thuần, không phụ thuộc thư viện ngoài, 100% fixture `@example.invalid`, không lưu câu trả lời thật).

---

## 1. Mục tiêu và phạm vi kiểm chứng

Spike kiểm chứng tính khả thi và giới hạn chống gian lận của mô hình dùng **Google Forms / Microsoft Forms ngoài hệ thống** kết hợp **mã hoàn thành đặt cuối form** và **mã tham chiếu lượt làm (`attemptRef`)** trước khi bước sang Sprint 4:

1. Đặt mã hoàn thành ở trang xác nhận cuối form và xác minh phía server bằng `HMAC-SHA256`.
2. Đối chiếu một lượt nộp giữa bảng xuất của form ngoài và hàng đợi duyệt trên nền tảng mà **không lưu câu trả lời thật** và **không lộ email/MSSV sinh viên**.
3. Thử nghiệm tấn công **chia sẻ mã hoàn thành** (người khác không làm form nhưng lấy mã để nộp).
4. Thử nghiệm **mất kết nối giữa chừng** (rớt mạng lúc bấm nộp, rớt mạng giữa chừng trước/sau TTL giữ suất).
5. Thử nghiệm **đoán mã cộng dồn** vượt qua thao tác hủy lượt (`abandon`) và mở lượt mới (`retry`).

---

## 2. Mẫu Form Giả (Dummy Form Blueprint — Google Forms / Microsoft Forms)

Mẫu form thử nghiệm sử dụng hoàn toàn dữ liệu giả, không thu thập dữ liệu cá nhân thật:

| Thành phần form | Cấu hình mẫu bắt buộc | Mục đích kiểm chứng |
|---|---|---|
| **Cài đặt thu thập email** | **TẮT** ("Do not collect email addresses") | Tránh lộ danh tính SV cho người đăng và giảm PII ở bên thứ ba |
| **Trang 1 — Mục đích & Đồng ý** | Tiêu đề: `[SPIKE DUMMY] Khảo sát thử nghiệm quy trình mã xác nhận`; 1 checkbox đồng ý (Required) | Minh họa thông báo dự án cá nhân, không phải khảo sát chính thức của Trường |
| **Câu 1 (Required, Short Answer)** | `Mã tham chiếu lượt làm (Attempt Reference)` — SV copy từ nền tảng (VD: `ATT-3F9A12C4B810`) | Cho phép người đăng đối chiếu lượt nộp mà không cần email/MSSV |
| **Câu 2–4 (Required, Likert 1–5)** | 3 câu hỏi giả định về thói quen học tập (dữ liệu mô phỏng) | Bắt buộc điền đầy đủ trước khi thấy trang xác nhận |
| **Câu 5 (Required, Attention Check)** | *"Để xác nhận bạn đang đọc kỹ câu hỏi, vui lòng chọn đáp án C"* | Kiểm chứng khả năng lọc phản hồi đánh bừa ở phía người đăng |
| **Trang xác nhận cuối form (Confirmation Message)** | *"Cảm ơn bạn đã hoàn thành. Mã xác nhận của bạn là: `<12-char-Base32-code>`. Quay lại nền tảng và nhập mã này trước khi hết thời gian giữ suất."* | Mã chỉ xuất hiện **sau khi bấm Submit form ngoài**, không đặt ở mô tả đầu form |

> **Bất biến bảo vệ dữ liệu:** Câu trả lời của Câu 2–5 **chỉ tồn tại trên form ngoài của người đăng**. Nền tảng chỉ nhận `(attemptRef, completionCode, commandId)` và **không bao giờ lưu hay xuất nội dung câu trả lời**.

---

## 3. Kết quả thực nghiệm tái lập (`scripts/spike-external-form.mjs`)

Lệnh tái lập từ thư mục gốc repository:

```sh
node scripts/spike-external-form.mjs
```

| Kịch bản | Mô phỏng thực hiện | Kết quả kỳ vọng & Thực tế |
|---|---|---|
| **S1 — Sinh mã & Lưu HMAC** | Sinh mã 12 ký tự Base32 (`ABCDEFGHIJKLMNOPQRSTUVWXYZ234567`, 60-bit entropy) bằng CSPRNG; lưu `HMAC-SHA256(keyId \| surveyId \| codeVersion \| code)` | **PASS** — Mã đúng định dạng 12 ký tự Base32; DB và log không chứa mã plaintext |
| **S2 — Luồng chuẩn & Đối chiếu** | `student-a@example.invalid` giữ suất (`attemptRef`), làm form giả 240s (`>= 50%` của 300s), nộp mã hợp lệ; người đăng đối chiếu danh sách `attemptRef` | **PASS** — Chuyển `PENDING_REVIEW`; `attemptRef` khớp 1-1 giữa form ngoài và nền tảng mà không lộ email |
| **S3a — Chia sẻ mã (không có lượt)** | `student-b@example.invalid` lấy trộm `attemptRef` + mã của Student A và gửi thẳng lên API nộp | **PASS (Bị chặn)** — Trả lỗi `NO_ACTIVE_ATTEMPT` do không sở hữu lượt hợp lệ |
| **S3b — Chia sẻ mã (tự mở lượt riêng)** | `student-b@example.invalid` tự mở lượt riêng, bỏ qua form ngoài, nộp mã xin từ Student A sau 8 giây | **PASS (Phát hiện được)** — Bị gắn cờ `TOO_FAST` đẩy sang `MANUAL_REVIEW` (chặn tự duyệt 72h) **và** bị phát hiện vắng mặt `attemptRef` khi người đăng đối chiếu xuất form (`foundInExternalForm = false`) |
| **S4a — Mất kết nối lúc nộp (Retry)** | `student-c@example.invalid` gửi lại đúng `commandId` sau khi rớt mạng; sau đó thử tái sử dụng cùng `commandId` với mã khác | **PASS** — Retry đúng payload trả về cùng `submissionId` (không tạo 2 submission, không trừ thêm lượt thử); đổi payload bị chặn `IDEMPOTENCY_CONFLICT` |
| **S4b — Mất kết nối giữa form (TTL)** | `student-d@example.invalid` quay lại ở giây 600 (`< 1800s` TTL) → tiếp tục lượt cũ; quay lại ở giây 1900 (`> 1800s` TTL) → nộp mã | **PASS** — Trong hạn: resume đúng `attemptRef`; quá hạn (đánh giá theo giờ server ngay trong transaction): bị chặn `ATTEMPT_EXPIRED` và mở được child attempt mới dưới cùng `participation` |
| **S5 — Đoán mã qua Abandon/Retry** | `student-e@example.invalid` nhập sai 3 lần ở attempt #1, bỏ lượt (`abandon`), mở attempt #2 và nhập sai thêm 2 lần; sau đó nhập mã thật | **PASS** — Bộ đếm cộng dồn không bị reset qua `abandon`/`retry`; chạm 5 lần chuyển `CODE_LOCKED`, chặn cả mã thật cho tới khi Admin mở khóa có audit |
| **S6 — Tối thiểu hóa dữ liệu** | Kiểm tra toàn bộ snapshot DB và log của nền tảng sau 5 kịch bản | **PASS** — 0 câu trả lời form ngoài, 0 mã hoàn thành plaintext, 0 địa chỉ `@student.hcmue.edu.vn` thật |

---

## 4. Giới hạn chống gian lận (Phân định trung thực)

| Rủi ro | Mức kiểm soát đạt được | Giới hạn không thể loại bỏ hoàn toàn bằng form ngoài |
|---|---|---|
| **Đoán mã brute-force** | **Chặn tốt** (60-bit Base32 CSPRNG + giới hạn 5 lần/participation + `CODE_LOCKED`) | Không còn khả thi về mặt tính toán nếu rate-limit server được bật ở `S4-02` |
| **Nộp trùng / Rớt mạng lúc submit** | **Chặn tốt** (`UNIQUE(participation)` + `command_id` idempotency + giờ server DB) | Cần chạy đúng transaction/lock trên PostgreSQL ở `S4-01`/`S4-02` |
| **Chia sẻ mã cho người không làm form** | **Giảm thiểu & Phát hiện khi đối chiếu** (`attemptRef` vắng mặt trên form ngoài + cờ `TOO_FAST` đẩy `MANUAL_REVIEW`) | **Không chặn tự động 100% lúc submit:** Nếu SV B xin mã của SV A, tự chờ đủ `>= 50%` thời lượng và điền bừa 1 lượt trên form ngoài với `attemptRef` của mình, nền tảng không phân biệt được nếu người đăng không bật `Attention Check` |
| **Người đăng từ chối trả thưởng nhưng vẫn giữ dữ liệu** | **Chỉ giảm thiểu bằng quy trình hậu kiểm** (giữ `appeal reserve`, khiếu nại 3 ngày làm việc, admin độc lập rà soát tỷ lệ từ chối `> 20%`) | Nền tảng **không có quyền kỹ thuật** xóa hay thu hồi dữ liệu đã lưu trong Google/Microsoft Forms của người đăng |
| **Lập nhiều tài khoản (Sybil) / Tự giao dịch** | **Phát hiện qua giám sát** (chỉ cho `@student.hcmue.edu.vn`, giới hạn lượt/ngày, cấm chủ khảo sát tự tham gia) | Không chứng minh tuyệt đối 1 người = 1 tài khoản nếu người dùng mượn nhiều hộp thư SV khác nhau |

---

## 5. Quyết định chốt cho Pilot & Yêu cầu bắt buộc cho Sprint 4

### Kết luận: **ĐỦ BẰNG CHỨNG CHO MVP PILOT MÔ PHỎNG (`SIMULATED` — Gate A), KHÔNG CẦN XÂY FORM BUILDER (`P2`)**

Mô hình **Form ngoài + Mã hoàn thành cuối form + `attemptRef` đối chiếu** đủ khả thi để vận hành **MVP mô phỏng (Pilot giới hạn 3–5 nhóm NCKH)** với chi phí triển khai thấp và không phải gánh rủi ro lưu trữ câu trả lời nghiên cứu nhạy cảm trên nền tảng.

Tuy nhiên, để triển khai an toàn ở **Sprint 4 (`S4-01`–`S4-05`)**, phải giữ cứng **5 ràng buộc sau** (không được cắt bỏ):
1. **Bắt buộc đối chiếu bằng `attemptRef` ẩn danh:** Màn hình bắt đầu làm khảo sát (`S4-01`) phải cấp và hướng dẫn SV copy `attemptRef` dán vào câu đầu của form ngoài; tuyệt đối không hiển thị email/MSSV SV trong danh sách duyệt của người đăng (`S4-03`).
2. **Bắt buộc lưu `HMAC-SHA256` & `CODE_LOCKED` 5 lần cộng dồn (`S4-02`):** Không lưu mã plaintext trong DB/log, không trả mã qua API công khai, không reset bộ đếm khi hết TTL hoặc bỏ lượt.
3. **Bắt buộc đánh giá TTL theo giờ DB (`clock_timestamp()`) & `command_id` idempotency (`S4-01`/`S4-02`):** Chống nộp quá hạn khi worker chạy trễ và chống nhân đôi submission khi SV mất kết nối mạng.
4. **Bắt buộc giữ cờ `TOO_FAST` (`< 50%`) và `> 20%` từ chối ra khỏi luồng auto-approve 72h (`S4-05`):** Các lượt có dấu hiệu bất thường đi vào `MANUAL_REVIEW` thay vì tự động cộng thưởng.
5. **Bắt buộc thông báo minh bạch giới hạn & giữ `Gate B = ĐÓNG`:** Hiển thị rõ ngay khi tạo/tham gia khảo sát rằng mã xác nhận không bảo chứng tuyệt đối chất lượng câu trả lời và hệ thống đang chạy chế độ **số dư thử nghiệm (`SIMULATED`)**.

### Trạng thái nghiệm thu S1-07
- Đã hoàn thành bằng chứng mô phỏng tái lập local (`scripts/spike-external-form.mjs`, 6/6 kịch bản PASS) và mẫu cấu hình form giả không lưu câu trả lời thật.
- **Lưu ý DoD:** Khi đưa vào PR, cần chạy CI xanh và (khuyến nghị) chủ dự án tự thực hiện 1 lượt bấm thử nhanh trên 1 Google Form nháp với dữ liệu giả để xác nhận trải nghiệm copy `attemptRef` trên trình duyệt thực trước khi đóng issue `#15` sang `Done`.
