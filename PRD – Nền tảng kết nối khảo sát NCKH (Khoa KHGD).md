# PRD – Nền tảng kết nối khảo sát NCKH (Khoa KHGD)

Phiên bản 1.0 · 15/10/2026 · Bản nháp để thảo luận

## 1. Tổng quan và mục tiêu

**Bối cảnh.** Website Khoa KHGD gồm 8 trang (Trang chủ, Hoạt động NCKH, Khảo sát NCKH, Văn bản, Tuyên dương, Thư viện NCKH, Tin tức, Liên hệ). Trang 3 "Khảo sát NCKH" được nâng cấp thành một **sàn khảo sát hai phía**: nhóm NCKH đăng khảo sát, sinh viên (SV) làm khảo sát và nhận thưởng. Nền tảng đóng vai trò **trung gian môi giới**: thu phí người đăng, chia một phần cho người làm, phần còn lại là doanh thu của nền tảng.

**Vấn đề cần giải quyết**

- Nhóm NCKH khó tìm đủ số mẫu, đúng đối tượng, trong thời gian ngắn.
- SV muốn có thu nhập nhỏ, minh bạch từ việc làm khảo sát nhưng chưa có kênh đáng tin cậy.
- Hiện chưa có cơ chế kiểm soát chất lượng phản hồi và chưa có người đứng giữa bảo đảm quyền lợi hai bên.

**Mục tiêu sau 3 tháng ra mắt**

| Chỉ số | Mục tiêu |
| --- | --- |
| Nhóm NCKH đăng khảo sát | ≥ 20 nhóm |
| SV đã xác thực, có hoạt động | ≥ 500 |
| Phản hồi hợp lệ / tháng | ≥ 3.000 |
| Tỷ lệ phản hồi hợp lệ | ≥ 90% |
| Biên đóng góp trên mỗi phản hồi | ≥ 35% |
| Hòa vốn vận hành | Tháng 3–4 |

**Phạm vi MVP:** đăng khảo sát bằng liên kết ngoài (Google Forms...), xác nhận hoàn thành bằng mã, ví nội bộ, rút tiền theo lô, 8 trang nội dung. **Ngoài phạm vi MVP:** trình tạo form tích hợp, app di động, thanh toán quốc tế, chấm điểm gian lận bằng ML.

## 2. Đối tượng người dùng

| Vai trò | Mô tả | Nhu cầu chính |
| --- | --- | --- |
| Khách | Người xem website | Xem tin tức, văn bản, thư viện, tuyên dương |
| Người làm khảo sát (SV) | SV đã xác thực email trường | Tìm khảo sát phù hợp, nhận thưởng nhanh, rút tiền dễ |
| Người đăng khảo sát | Nhóm NCKH, giảng viên hướng dẫn | Có đủ mẫu đúng đối tượng, biết rõ chi phí, kiểm soát chất lượng |
| Quản trị / kiểm duyệt | Cán bộ Khoa, admin | Duyệt khảo sát, xử lý tranh chấp, xem báo cáo doanh thu |

## 3. Bản đồ 8 trang

| Trang | Nội dung | Ghi chú |
| --- | --- | --- |
| 1. Trang chủ | Giới thiệu Khoa KHGD, số liệu nổi bật, nút "Đăng khảo sát" / "Làm khảo sát" | Cập nhật |
| 2. Hoạt động NCKH | Hình ảnh giải thưởng, hoạt động bảo vệ NCKH | CMS nội dung |
| 3. Khảo sát NCKH | **Lõi sản phẩm**: danh sách khảo sát, làm khảo sát, dashboard hai phía | Xây mới |
| 4. Văn bản | Thông báo NCKH cấp Khoa, cấp Trường | CMS, tải file PDF |
| 5. Tuyên dương | Ảnh giải thưởng, nhóm nhất/nhì/ba | CMS, bộ sưu tập ảnh |
| 6. Thư viện NCKH | Bài NCKH của các nhóm, giới thiệu thư viện số | Tìm kiếm, lọc theo năm/chủ đề |
| 7. Tin tức | Lịch các cuộc thi, kết quả | CMS, gắn thẻ |
| 8. Liên hệ | Thông tin liên hệ, form liên hệ | Đơn giản |

Gợi ý liên kết chéo: bài NCKH trong Thư viện (Trang 6) có thể hiển thị "nhóm này từng thu thập dữ liệu qua nền tảng", tăng uy tín cho người đăng.

## 4. Yêu cầu chức năng

### 4.1 Người đăng khảo sát

- **FR-01** Đăng ký/đăng nhập, khai báo nhóm NCKH, giảng viên hướng dẫn, đơn vị.
- **FR-02** Tạo khảo sát: tiêu đề, mô tả, mục đích nghiên cứu, liên kết form, thời lượng ước tính, số mẫu cần, tiêu chí đối tượng (ngành, năm học), hạn chót.
- **FR-03** Hệ thống tự báo giá theo bảng ở mục 5 và hiển thị **tổng ngân sách** trước khi xác nhận.
- **FR-04** Nạp tiền vào ví người đăng (chuyển khoản/QR). Ngân sách được **tạm giữ** khi khảo sát được duyệt.
- **FR-05** Dashboard: số phản hồi đã nhận / duyệt / từ chối, tiến độ, chi phí đã dùng, nút tạm dừng, gia hạn, đóng khảo sát.
- **FR-06** Duyệt phản hồi: duyệt hoặc từ chối kèm lý do bắt buộc; **tự động duyệt sau 72 giờ** nếu không xử lý.
- **FR-07** Khảo sát đóng hoặc hết hạn: số dư chưa dùng hoàn lại ví.

### 4.2 Người làm khảo sát

- **FR-10** Đăng ký bằng email trường (.edu.vn), xác thực OTP, khai báo ngành và năm học.
- **FR-11** Danh sách khảo sát: lọc theo thời lượng, mức thưởng, chủ đề; hiển thị rõ thưởng, thời lượng, còn bao nhiêu suất.
- **FR-12** Làm khảo sát: bấm "Bắt đầu" mở form ngoài, bắt đầu đếm giờ; cuối form hiển thị **mã xác nhận**; SV nhập mã để nộp.
- **FR-13** Mỗi SV chỉ làm mỗi khảo sát **một lần**.
- **FR-14** Ví cá nhân: số dư chờ duyệt, số dư khả dụng, lịch sử giao dịch.
- **FR-15** Rút tiền về ngân hàng hoặc ví điện tử, tối thiểu 30.000đ, trả theo lô vào thứ Sáu hằng tuần.
- **FR-16** Điểm uy tín và huy hiệu (xem mục 5.5).

### 4.3 Ví và đối soát

- **FR-20** Sổ cái giao dịch bất biến (nạp, tạm giữ, thưởng, hoàn, phí, rút), mỗi dòng có mã tham chiếu.
- **FR-21** Mỗi phản hồi hợp lệ phát sinh đồng thời: trừ ngân sách người đăng (giá P), cộng thưởng cho SV (R), ghi doanh thu nền tảng (P − R).
- **FR-22** Báo cáo đối soát ngày/tuần/tháng cho admin, xuất Excel.

### 4.4 Chống gian lận và kiểm soát chất lượng

- **FR-30** Thời gian làm tối thiểu bằng 50% thời lượng ước tính, nếu dưới ngưỡng thì chuyển sang chờ duyệt thủ công.
- **FR-31** Câu hỏi kiểm tra sự chú ý (attention check) khuyến khích gắn trong form; người đăng có thể bật.
- **FR-32** Một tài khoản = một SV (mã SV hoặc email trường duy nhất), giới hạn số khảo sát/ngày (ví dụ 10).
- **FR-33** Phản hồi bị từ chối: **SV không nhận thưởng và người đăng không bị tính phí**. Người đăng có tỷ lệ từ chối > 20% bị gắn cờ xem xét.
- **FR-34** SV có thể khiếu nại; admin quyết định trong 3 ngày làm việc.

### 4.5 Quản trị

- **FR-40** Duyệt khảo sát trước khi hiển thị (đúng mục đích NCKH, có thông tin đồng ý tham gia, không thu thập dữ liệu nhạy cảm không cần thiết).
- **FR-41** Quản lý người dùng, khóa tài khoản, cấu hình bảng giá và tỷ lệ chia thưởng không cần sửa code.
- **FR-42** CMS cho Trang 1, 2, 4, 5, 6, 7, 8.
- **FR-43** Dashboard: doanh thu, chi phí thưởng, biên đóng góp, tỷ lệ phản hồi hợp lệ, số người dùng hoạt động.

## 5. Mô hình giá và lợi nhuận

### 5.1 Nguyên tắc

1. **Tính tiền theo phản hồi hợp lệ**, không theo lượt bấm. Người đăng chỉ trả cho dữ liệu dùng được, nên dễ chấp nhận mô hình.
2. **Thưởng của SV tỷ lệ với thời gian bỏ ra**, không thấp hơn khoảng 600đ/phút, nên SV thấy công bằng.
3. **Nền tảng giữ biên cố định**: giá người đăng P = thưởng R + phần của nền tảng. Mặc định R = 60% P.
4. Mọi con số là **giả định ban đầu**, cần kiểm chứng qua giai đoạn thử nghiệm (pilot).

### 5.2 Bảng giá đề xuất

| Loại khảo sát | Thời lượng | Giá người đăng (P) | Thưởng SV (R, 60%) | Nền tảng giữ | Chi phí biến đổi (≈3% P) | Đóng góp ròng | Thưởng/phút |
| --- | --- | --- | --- | --- | --- | --- | --- |
| Ngắn (S) | ≤ 5 phút | 5.000đ | 3.000đ | 2.000đ | 150đ | 1.850đ (37%) | ≈ 600đ |
| Vừa (M) | 6–10 phút | 10.000đ | 6.000đ | 4.000đ | 300đ | 3.700đ (37%) | ≈ 750đ |
| Dài (L) | 11–20 phút | 20.000đ | 12.000đ | 8.000đ | 600đ | 7.400đ (37%) | ≈ 800đ |

Chi phí biến đổi gồm phí cổng thanh toán khi nạp tiền (khoảng 2%) và phí chuyển khoản khi trả thưởng (khoảng 1%).

**Phụ phí tùy chọn (chỉ tăng doanh thu nền tảng, không tăng thưởng SV)**

- Nhắm đối tượng theo ngành hoặc năm học: P + 20%.
- Ưu tiên hiển thị 7 ngày: 50.000đ/khảo sát.
- Khảo sát nội bộ Khoa/Trường (NCKH cấp Khoa, cấp Trường): có thể giảm 10% P để khuyến khích, cần cân nhắc vì làm giảm biên.

### 5.3 Công thức

- Doanh thu = Σ (số phản hồi hợp lệ × P) + phụ phí
- Chi phí thưởng = Σ (số phản hồi hợp lệ × R)
- Đóng góp ròng = Doanh thu − Chi phí thưởng − chi phí biến đổi
- Lợi nhuận = Đóng góp ròng − chi phí cố định
- Số phản hồi hòa vốn = chi phí cố định ÷ đóng góp ròng trung bình mỗi phản hồi

### 5.4 Kịch bản ví dụ (mỗi tháng)

Giả định cơ cấu khảo sát: 50% S, 35% M, 15% L. Khi đó P trung bình ≈ **9.000đ**, thưởng trung bình ≈ **5.400đ**, đóng góp ròng trung bình ≈ **3.330đ**/phản hồi.

Chi phí cố định giả định: hosting và tên miền 1,0 triệu; email/SMS/lưu trữ 0,5 triệu; kiểm duyệt bán thời gian 3,0 triệu; marketing 1,5 triệu. Tổng **6,0 triệu đ/tháng**.

| Kịch bản | Phản hồi hợp lệ | Doanh thu | Thưởng trả SV | Chi phí cố định | Lợi nhuận |
| --- | --- | --- | --- | --- | --- |
| Thử nghiệm | 1.000 | 9,0 triệu | 5,4 triệu | 6,0 triệu | −2,67 triệu |
| Cơ sở | 3.000 | 27,0 triệu | 16,2 triệu | 6,0 triệu | +3,99 triệu (≈15%) |
| Tăng trưởng | 8.000 | 72,0 triệu | 43,2 triệu | 9,0 triệu | +17,64 triệu (≈24%) |

**Điểm hòa vốn ≈ 1.800 phản hồi/tháng.** Ở kịch bản cơ sở, SV hoạt động (500 người) nhận trung bình khoảng 32.000đ/người/tháng; SV tích cực làm 10 khảo sát/tháng nhận khoảng 54.000đ.

**Độ nhạy theo tỷ lệ chia thưởng (P trung bình 9.000đ, chi phí cố định 6 triệu)**

| Tỷ lệ thưởng R/P | Đóng góp ròng/phản hồi | Hòa vốn |
| --- | --- | --- |
| 55% | 3.780đ | ≈ 1.590 phản hồi |
| 60% | 3.330đ | ≈ 1.800 phản hồi |
| 65% | 2.880đ | ≈ 2.080 phản hồi |

Tỷ lệ chia là một **cấu hình** trong admin (FR-41), không cố định trong code, để điều chỉnh theo dữ liệu thực tế.

### 5.5 Giữ SV hài lòng mà nền tảng vẫn có lời

- **Minh bạch:** hiển thị trước khi làm: thưởng, thời lượng, thời gian duyệt tối đa.
- **Thanh toán nhanh, dự đoán được:** tự duyệt sau 72 giờ, rút theo lô mỗi thứ Sáu, ngưỡng rút thấp (30.000đ).
- **Thưởng chuyên cần:** hoàn thành 10 khảo sát/tháng được cộng 5% thưởng; giới hạn tổng thưởng cộng thêm tối đa 5% P và lấy từ biên của nền tảng, đã tính vào độ nhạy ở trên khi chọn R = 60%.
- **Giới thiệu bạn bè:** thưởng cố định 5.000đ khi người được giới thiệu hoàn thành 3 khảo sát đầu, là chi phí marketing thay vì quảng cáo.
- **Điểm uy tín cao** nhận khảo sát độc quyền sớm hơn (không tăng chi phí nền tảng).

### 5.6 Giữ người đăng hài lòng

- Chỉ trả cho phản hồi hợp lệ; hoàn tiền phần còn dư.
- Báo giá rõ ràng trước khi nạp; không phí ẩn.
- Có lọc đối tượng, báo cáo tiến độ theo ngày, xuất danh sách phản hồi.
- Gói thử: khảo sát đầu tiên của mỗi nhóm giảm 20% (chi phí thu hút khách hàng).

## 6. Yêu cầu phi chức năng

- **Hiệu năng:** trang danh sách tải < 2 giây ở 3G/4G; API p95 < 500 ms.
- **Sẵn sàng:** ≥ 99% trong giờ cao điểm (cuối tuần, gần hạn nộp NCKH).
- **Mở rộng:** hỗ trợ 5.000 người dùng đồng thời mà không đổi kiến trúc.
- **Giao diện:** responsive, ưu tiên điện thoại vì phần lớn SV làm khảo sát trên di động.
- **Ngôn ngữ:** tiếng Việt là chính, cấu trúc sẵn để thêm tiếng Anh.
- **Khả năng truy cập:** đạt mức cơ bản WCAG AA cho trang nội dung.

## 7. Kiến trúc và công nghệ

- **Kiến trúc:** một backend dạng modular monolith (các module: Identity, Survey, Wallet, Moderation, CMS), tách thành dịch vụ khi cần. Giao tiếp REST; WebSocket/SignalR cho thông báo thời gian thực.
- **Frontend:** Angular, SPA, responsive.
- **Backend:** ASP.NET Core Web API (Spring Boot là phương án thay thế nếu nhóm chọn Java).
- **CSDL:** PostgreSQL hoặc SQL Server; Redis cho cache và rate limit.
- **Lưu trữ:** object storage cho ảnh giải thưởng, văn bản PDF.
- **Thanh toán:** cổng QR/chuyển khoản (ví dụ PayOS, VNPay), đối soát qua webhook.
- **Hạ tầng:** Docker, CI/CD, log tập trung, giám sát và cảnh báo.

**Endpoint chính (ví dụ)**

| Phương thức | Đường dẫn | Mục đích |
| --- | --- | --- |
| GET | /api/surveys | Danh sách khảo sát, lọc/phân trang |
| POST | /api/surveys | Tạo khảo sát (người đăng) |
| POST | /api/surveys/{id}/start | Bắt đầu làm, ghi thời điểm |
| POST | /api/surveys/{id}/submit | Nộp mã xác nhận |
| POST | /api/submissions/{id}/review | Duyệt hoặc từ chối |
| GET | /api/wallet | Số dư, lịch sử |
| POST | /api/wallet/withdraw | Yêu cầu rút tiền |
| POST | /api/wallet/topup | Tạo lệnh nạp tiền |

## 8. Bảo mật, pháp lý và đạo đức nghiên cứu

- **Xác thực và phân quyền:** JWT kèm refresh token, phân quyền theo vai trò, OTP email trường.
- **Bảo vệ dữ liệu:** kiểm tra đầu vào chặt, chống XSS/CSRF/SQL injection, rate limit, mã hóa dữ liệu nhạy cảm (thông tin ngân hàng), HTTPS bắt buộc.
- **Toàn vẹn tiền:** giao dịch ví thực hiện trong transaction, khóa chống ghi đôi, idempotency key cho webhook.
- **Dữ liệu cá nhân:** cần có điều khoản và đồng ý thu thập theo quy định bảo vệ dữ liệu cá nhân hiện hành của Việt Nam (Nghị định 13/2023/NĐ-CP); chỉ lưu dữ liệu cần thiết; không chia sẻ câu trả lời khảo sát qua nền tảng.
- **Đạo đức nghiên cứu:** mỗi khảo sát có thông tin mục đích và đồng ý tham gia; kiểm duyệt cấm nội dung nhạy cảm, thiếu căn cứ.
- **Pháp lý và thuế (cần xác nhận với đơn vị có thẩm quyền):** (1) việc giữ tiền của người đăng và chi trả cho SV có thể bị xem là hoạt động trung gian thanh toán; nên dùng cổng thanh toán có giấy phép và mô hình "phí dịch vụ + thưởng" thay vì ví tiền điện tử tự vận hành; (2) nghĩa vụ thuế với doanh thu và với khoản thưởng cho cá nhân; (3) ai là pháp nhân vận hành, vì đây là website của Khoa/Trường.

## 9. Luồng trải nghiệm chính

**Người đăng:** Đăng nhập → Tạo khảo sát → Xem báo giá → Nạp tiền → Chờ duyệt → Khảo sát hiển thị → Theo dõi và duyệt phản hồi → Đóng khảo sát, nhận hoàn tiền dư.

**Người làm:** Đăng ký email trường → Hoàn tất hồ sơ → Chọn khảo sát phù hợp → Bấm bắt đầu, làm form → Nhập mã xác nhận → Thưởng vào "chờ duyệt" → Được duyệt, chuyển sang "khả dụng" → Rút tiền thứ Sáu.

**Màn hình cần thiết kế:** Trang chủ, Danh sách khảo sát (Trang 3), Chi tiết khảo sát, Tạo khảo sát, Dashboard người đăng, Ví SV, Hồ sơ, Admin. Cần wireframe cho 5 màn đầu tiên ở tuần 2.

## 10. Kiểm thử và triển khai

- **Kiểm thử:** unit test cho logic tính giá, chia thưởng, trạng thái phản hồi; integration test cho luồng nạp tiền → tạm giữ → thưởng → rút; test tải cho danh sách khảo sát; UAT với 1–2 nhóm NCKH và 30 SV thật.
- **Triển khai:** Docker, CI/CD, môi trường staging và production, sao lưu CSDL hằng ngày.
- **Giám sát:** log tập trung, cảnh báo lỗi thanh toán, theo dõi tỷ lệ từ chối, độ lệch đối soát.

## 11. Lộ trình

| Giai đoạn | Thời gian | Kết quả |
| --- | --- | --- |
| Nghiên cứu, chốt phạm vi, pháp lý | Tuần 1–2 | PRD chốt, wireframe, phương án thanh toán |
| Nền tảng và CMS 8 trang | Tuần 3–5 | Xác thực, phân quyền, nội dung các trang |
| Lõi khảo sát và ví | Tuần 6–9 | Đăng/làm khảo sát, mã xác nhận, ví, duyệt |
| Thanh toán, chống gian lận, admin | Tuần 10–11 | Nạp/rút, đối soát, dashboard |
| Kiểm thử, pilot, ra mắt | Tuần 12–14 | Pilot với 3–5 nhóm, chỉnh giá, mở rộng |

## 12. Rủi ro và câu hỏi mở

| Rủi ro | Giảm thiểu |
| --- | --- |
| Mất cân bằng cung/cầu (nhiều SV, ít khảo sát hoặc ngược lại) | Bắt đầu bằng khảo sát nội bộ Khoa, đặt hạn mức SV theo số khảo sát đang mở |
| Gian lận, trả lời ẩu | Mục 4.4, điểm uy tín, thanh lọc thủ công giai đoạn đầu |
| Thưởng làm lệch mẫu nghiên cứu | Ghi rõ trong khảo sát; cho phép giới hạn đối tượng; khuyến nghị nhóm nêu hạn chế trong báo cáo |
| Pháp lý thanh toán, thuế | Xác nhận trước khi mở rút tiền |
| Giá không phù hợp thị trường | Pilot, A/B giá và tỷ lệ R/P |

**Câu hỏi cần chốt**

1. Đơn vị nào đứng tên vận hành và nhận doanh thu (Khoa, CLB hay công ty)?
2. Có cho phép người đăng ngoài Khoa/Trường không, hay chỉ nhóm nội bộ?
3. Giữ form ngoài (Google Forms) ở MVP hay làm trình tạo form ngay?
4. Ngân sách và chi phí cố định thực tế để cập nhật bảng ở mục 5.4?
