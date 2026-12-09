# Báo cáo Spike Form Ngoài — S1-07

- **Task:** [S1-07 #15](https://github.com/Anphan0612/HCMUE_Project/issues/15) (Epic [E01 #1](https://github.com/Anphan0612/HCMUE_Project/issues/1), Sprint 1 / Milestone `M0`).
- **Phụ thuộc:** [S1-06 #14](https://github.com/Anphan0612/HCMUE_Project/issues/14) ([GATES_EXTERNAL_FORM_MONEY.md](GATES_EXTERNAL_FORM_MONEY.md)).
- **Timebox:** ≤ 1 ngày làm việc. Đầu ra là bằng chứng kỹ thuật, mẫu form giả và quyết định workflow cho Sprint 4 (`S4-01`–`S4-05`), **không phải** tính năng production đã hoàn chỉnh.
- **Script tái lập:** `scripts/spike-external-form.mjs` (Node.js thuần, không phụ thuộc thư viện ngoài, dùng prefix trạng thái theo aggregate `ATT_*` / `SUB_*`, 100% fixture `@example.invalid`, không lưu câu trả lời thật).

---

## 1. Mục tiêu và phạm vi kiểm chứng

Spike kiểm chứng tính khả thi và giới hạn chống gian lận của mô hình dùng **Google Forms / Microsoft Forms ngoài hệ thống** kết hợp **mã hoàn thành đặt cuối form** và **mã tham chiếu lượt làm (`attemptRef`)** trước khi bước sang Sprint 4:

1. Đặt mã hoàn thành ở trang xác nhận cuối form và xác minh phía server bằng `HMAC-SHA256` chuẩn hóa có tiền tố độ dài (`length-prefixed payload`).
2. Đối chiếu một lượt nộp giữa bảng xuất của form ngoài và hàng đợi duyệt trên nền tảng (kể cả phát hiện nộp trùng 1 `attemptRef` nhiều dòng trên form ngoài) mà **không lưu câu trả lời thật** và **không lộ email/MSSV sinh viên**.
3. Thử nghiệm tấn công **chia sẻ mã hoàn thành** (người khác không làm form nhưng lấy mã để nộp).
4. Thử nghiệm **mất kết nối giữa chừng** (rớt mạng lúc bấm nộp, gửi trùng form ngoài, rớt mạng giữa chừng trước/sau TTL giữ suất).
5. Thử nghiệm **lọc lỗi dán thiếu ký tự**, **đổi phiên bản mã (`codeVersion` rotation)** không trừ oan lượt thử, và **đoán mã cộng dồn** vượt qua thao tác hủy lượt (`abandon`) / mở lượt mới (`retry`).

---

## 2. Mẫu Form Giả (Dummy Form Blueprint — Google Forms / Microsoft Forms)

Mẫu form thử nghiệm sử dụng hoàn toàn dữ liệu giả, không thu thập dữ liệu cá nhân thật:

| Thành phần form | Cấu hình mẫu bắt buộc | Mục đích kiểm chứng |
|---|---|---|
| **Cài đặt thu thập email** | **TẮT** ("Do not collect email addresses") | Tránh lộ danh tính SV cho người đăng và giảm PII ở bên thứ ba |
| **Trang 1 — Mục đích & Đồng ý** | Tiêu đề: `[SPIKE DUMMY] Khảo sát thử nghiệm quy trình mã xác nhận`; 1 checkbox đồng ý (Required) | Minh họa thông báo dự án cá nhân, không phải khảo sát chính thức của Trường |
| **Câu 1 (Required, Short Answer)** | `Mã tham chiếu lượt làm (Attempt Reference)` — SV copy từ nền tảng (VD: `ATT-3F9A12C4B810`) | Cho phép người đăng đối chiếu lượt nộp (và đếm dòng trùng) mà không cần email/MSSV |
| **Câu 2–4 (Required, Likert 1–5)** | 3 câu hỏi giả định về thói quen học tập (dữ liệu mô phỏng) | Bắt buộc điền đầy đủ trước khi thấy trang xác nhận |
| **Câu 5 (Required, Attention Check)** | *"Để xác nhận bạn đang đọc kỹ câu hỏi, vui lòng chọn đáp án C"* | Kiểm chứng khả năng lọc phản hồi đánh bừa ở phía người đăng |
| **Trang xác nhận cuối form (Confirmation Message)** | *"Cảm ơn bạn đã hoàn thành. Mã xác nhận của bạn là: `<12-char-Base32-code>`. Quay lại nền tảng và nhập mã này trước khi hết thời gian giữ suất."* | Mã chỉ xuất hiện **sau khi bấm Submit form ngoài**, không đặt ở mô tả đầu form |

> **Bất biến bảo vệ dữ liệu:** Câu trả lời của Câu 2–5 **chỉ tồn tại trên form ngoài của người đăng**. Nền tảng chỉ nhận `(attemptRef, completionCode, commandId)` và **không bao giờ lưu hay xuất nội dung câu trả lời**. Khi nền tảng xuất danh sách `attemptRef` ra bảng tính/Excel cho người đăng đối chiếu ở `S6-03`, phải escape chống **Formula Injection** (`=`, `+`, `-`, `@`).

---

## 3. Kết quả thực nghiệm tái lập (`scripts/spike-external-form.mjs`)

Lệnh tái lập local từ thư mục gốc repository *(script chạy độc lập để không sửa `.github/workflows/ci.yml` ngoài phạm vi Spike)*:

```sh
node --check scripts/spike-external-form.mjs
node scripts/spike-external-form.mjs
```

| Kịch bản | Mô phỏng thực hiện | Kết quả kỳ vọng & Thực tế |
|---|---|---|
| **S1 — Sinh mã & Lưu HMAC** | Sinh mã 12 ký tự Base32 (`ABCDEFGHIJKLMNOPQRSTUVWXYZ234567`, 60-bit entropy) bằng CSPRNG; lưu `HMAC-SHA256` chuẩn hóa theo `(keyId, surveyId, codeVersion, code)` | **PASS** — Mã đúng định dạng `^[A-Z2-7]{12}$`; DB và log không chứa mã plaintext (kể cả sau khi rotate mã) |
| **S2 — Luồng chuẩn & Đối chiếu** | `student-a@example.invalid` giữ suất (`attemptRef`), làm form giả 240s (`>= 50%` của 300s), nộp mã hợp lệ; người đăng đối chiếu danh sách `attemptRef` | **PASS** — Chuyển `SUB_PENDING_REVIEW`; `externalFormMatches = 1`, `duplicateInExternalForm = false`, không lộ email |
| **S3a — Chia sẻ mã (không có lượt)** | `student-b@example.invalid` lấy trộm `attemptRef` + mã của Student A và gửi thẳng lên API nộp | **PASS (Bị chặn)** — Trả lỗi `NO_ACTIVE_ATTEMPT` do không sở hữu lượt `ATT_ACTIVE` hợp lệ |
| **S3b — Chia sẻ mã (tự mở lượt riêng)** | `student-b@example.invalid` tự mở lượt riêng, bỏ qua form ngoài, nộp mã xin từ Student A sau 8 giây | **PASS (Phát hiện được)** — Bị gắn cờ `TOO_FAST` đẩy sang `SUB_MANUAL_REVIEW` (chặn tự duyệt 72h) **và** bị phát hiện vắng `attemptRef` khi đối chiếu (`externalFormMatches = 0`) |
| **S4a — Mất kết nối lúc nộp & Trùng dòng form ngoài** | `student-c@example.invalid` bấm gửi form ngoài 2 lần do mạng chập chờn và retry cùng `commandId` trên nền tảng; sau đó thử dùng lại `commandId` với mã khác | **PASS** — Retry đúng payload trả về cùng `submissionId`; đổi payload trả `IDEMPOTENCY_CONFLICT`; báo cáo đối chiếu cảnh báo rõ `externalFormMatches = 2` (`duplicateInExternalForm = true`) để tránh đếm lệch tổng |
| **S4b — Mất kết nối giữa form (TTL)** | `student-d@example.invalid` quay lại ở giây 600 (`< 1800s` TTL) → tiếp tục lượt cũ; quay lại ở giây 1900 (`> 1800s` TTL) → nộp mã | **PASS** — Trong hạn: resume đúng `attemptRef`; quá hạn theo giờ server: trả `ATTEMPT_EXPIRED` (`ATT_EXPIRED`) và mở được child attempt mới dưới cùng `participation` |
| **S5a/5b — Dán lỗi cú pháp & Rotate mã (`codeVersion`)** | `student-e@example.invalid` dán `null` hoặc chuỗi cụt 11 ký tự; sau đó người đăng xoay mã khảo sát sang `v2` khi lượt `v1` còn đang mở | **PASS** — Trả `INVALID_CODE_FORMAT` và `CODE_VERSION_SUPERSEDED` **trước** khi tăng bộ đếm (`attemptsUsed = 0`), không khóa oan SV |
| **S5c — Đoán mã qua Abandon/Retry** | `student-e@example.invalid` mở lượt `v2`, nhập sai 3 mã đúng định dạng Base32, `abandon` (`ATT_ABANDONED`), mở lượt mới và nhập sai thêm 2 mã; sau đó nhập mã `v2` thật | **PASS** — Bộ đếm cộng dồn không bị reset qua `abandon`/`retry`; chạm 5 lần chuyển `CODE_LOCKED`, chặn cả mã thật cho tới khi Admin mở khóa có audit |
| **S6 — Tối thiểu hóa dữ liệu** | Kiểm tra toàn bộ snapshot DB và log của nền tảng sau tất cả kịch bản | **PASS** — 0 câu trả lời form ngoài, 0 mã hoàn thành plaintext (`v1` và `v2`), 0 địa chỉ `@student.hcmue.edu.vn` thật |

---

## 4. Giới hạn chống gian lận (Phân định trung thực)

| Rủi ro | Mức kiểm soát đạt được | Giới hạn không thể loại bỏ hoàn toàn bằng form ngoài |
|---|---|---|
| **Đoán mã brute-force & Lỗi dán nhầm** | **Chặn tốt** (60-bit Base32 CSPRNG + lọc định dạng/version trước khi trừ lượt + giới hạn 5 lần/participation + `CODE_LOCKED`) | Cần bổ sung thêm rate-limit server theo IP/tài khoản ở `S4-02` |
| **Nộp trùng / Rớt mạng lúc submit** | **Chặn tốt** (`UNIQUE(participation)` + `command_id` idempotency + giờ server DB + cảnh báo trùng `attemptRef` trên form ngoài) | Cần chạy đúng transaction/lock trên PostgreSQL ở `S4-01`/`S4-02` |
| **Chia sẻ mã cho người không làm form** | **Giảm thiểu & Phát hiện khi đối chiếu** (`attemptRef` vắng mặt trên form ngoài + cờ `TOO_FAST` đẩy `SUB_MANUAL_REVIEW`) | **Không chặn tự động 100% lúc submit:** Nếu SV B xin mã của SV A, tự chờ đủ `>= 50%` thời lượng và điền bừa 1 lượt trên form ngoài với `attemptRef` của mình, nền tảng không phân biệt được nếu người đăng không bật `Attention Check` |
| **Người đăng từ chối trả thưởng nhưng vẫn giữ dữ liệu** | **Chỉ giảm thiểu bằng quy trình hậu kiểm** (giữ `appeal reserve`, khiếu nại 3 ngày làm việc, admin độc lập rà soát tỷ lệ từ chối `> 20%`) | Nền tảng **không có quyền kỹ thuật** xóa hay thu hồi dữ liệu đã lưu trong Google/Microsoft Forms của người đăng |
| **Lập nhiều tài khoản (Sybil) / Tự giao dịch** | **Phát hiện qua giám sát** (chỉ cho `@student.hcmue.edu.vn`, giới hạn lượt/ngày, cấm chủ khảo sát tự tham gia) | Không chứng minh tuyệt đối 1 người = 1 tài khoản nếu người dùng mượn nhiều hộp thư SV khác nhau |

---

## 5. Quyết định chốt cho Pilot & Yêu cầu bắt buộc cho Sprint 4

### Kết luận: **ĐỦ BẰNG CHỨNG CHO MVP PILOT MÔ PHỎNG (`SIMULATED` — Gate A), KHÔNG CẦN XÂY FORM BUILDER (`P2`)**

Mô hình **Form ngoài + Mã hoàn thành cuối form + `attemptRef` đối chiếu** đủ khả thi để vận hành **MVP mô phỏng (Pilot giới hạn 3–5 nhóm NCKH)** với chi phí triển khai thấp và không phải gánh rủi ro lưu trữ câu trả lời nghiên cứu nhạy cảm trên nền tảng.

Tuy nhiên, để triển khai an toàn ở **Sprint 4 (`S4-01`–`S4-05`)**, phải giữ cứng **5 ràng buộc sau** (không được cắt bỏ):
1. **Bắt buộc đối chiếu bằng `attemptRef` ẩn danh & đếm tần suất trùng dòng:** Màn hình bắt đầu làm khảo sát (`S4-01`) phải cấp và hướng dẫn SV copy `attemptRef` dán vào câu đầu của form ngoài; không hiển thị email/MSSV SV cho người đăng (`S4-03`) và cảnh báo khi 1 `attemptRef` xuất hiện nhiều lần trên file đối chiếu.
2. **Bắt buộc kiểm tra định dạng Base32 + `codeVersion` trước khi trừ ngân sách 5 lần `CODE_LOCKED` (`S4-02`):** Lưu `HMAC-SHA256` có tiền tố độ dài; lỗi dán cụt ký tự hoặc mã đã rotate (`CODE_VERSION_SUPERSEDED`) không được trừ oan lượt thử; các lần đoán sai hợp lệ cộng dồn không reset qua `abandon`/TTL.
3. **Bắt buộc đánh giá TTL theo giờ DB (`clock_timestamp()`) & `command_id` idempotency (`S4-01`/`S4-02`):** Chống nộp quá hạn khi worker chạy trễ và chống nhân đôi submission khi SV mất kết nối mạng.
4. **Bắt buộc giữ cờ `TOO_FAST` (`< 50%`) và `> 20%` từ chối ra khỏi luồng auto-approve 72h (`S4-05`):** Các lượt có dấu hiệu bất thường chuyển sang `SUB_MANUAL_REVIEW` thay vì tự động cộng thưởng.
5. **Bắt buộc thông báo minh bạch giới hạn & giữ `Gate B = ĐÓNG`:** Hiển thị rõ ngay khi tạo/tham gia khảo sát rằng mã xác nhận không bảo chứng tuyệt đối chất lượng câu trả lời và hệ thống đang chạy chế độ **số dư thử nghiệm (`SIMULATED`)**.

### Trạng thái nghiệm thu S1-07
- Đã hoàn thành bằng chứng mô phỏng tái lập local (`scripts/spike-external-form.mjs`, toàn bộ kịch bản PASS) và mẫu cấu hình form giả không lưu câu trả lời thật.
- **Lưu ý DoD:** CI trên GitHub xác nhận không hồi quy FE/BE/Infra/Docker; lệnh `node scripts/spike-external-form.mjs` là bài kiểm chứng tái lập riêng cho spike. Khuyến nghị chủ dự án tự bấm thử 1 lượt nhanh trên Google Form nháp với dữ liệu giả để xác nhận thao tác copy `attemptRef` trước khi đóng issue `#15` sang `Done`.
