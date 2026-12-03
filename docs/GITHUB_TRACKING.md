# GitHub Projects — quản lý sprint và tiến độ

## 1. Tài nguyên đã tạo

- Repository: https://github.com/Anphan0612/HCMUE_Project
- Project: https://github.com/users/Anphan0612/projects/5
- Kanban: https://github.com/users/Anphan0612/projects/5/views/2
- Sprint 1: https://github.com/users/Anphan0612/projects/5/views/3
- Product Backlog: https://github.com/users/Anphan0612/projects/5/views/4
- Sprint Forecast: https://github.com/users/Anphan0612/projects/5/views/5
- Blocked: https://github.com/users/Anphan0612/projects/5/views/6
- Release Readiness: https://github.com/users/Anphan0612/projects/5/views/7
- Epics: https://github.com/users/Anphan0612/projects/5/views/8
- Issues: https://github.com/Anphan0612/HCMUE_Project/issues
- Milestones: https://github.com/Anphan0612/HCMUE_Project/milestones

Project được đặt **private**, liên kết với repository. Chỉ người được cấp quyền mới xem được; không đổi visibility repository hoặc các project khác của tài khoản.

Nguồn import: `docs/AGILE_SPRINT_PLAN.md`, baseline 1.1 trong working tree. Tạo tài nguyên trên GitHub không đồng nghĩa tài liệu/code local đã được commit hoặc push.

## 2. Backlog đã nhập

| Nhóm | GitHub issue | Số lượng |
|---|---|---|
| Epic E01–E08 | #1–#8 | 8 |
| Sprint 1 | #9–#16 | 8 |
| Sprint 2 | #17–#22 | 6 |
| Sprint 3 | #23–#28 | 6 |
| Sprint 4 | #29–#34 | 6 |
| Sprint 5 | #35–#41 | 7 |
| Sprint 6 | #42–#48 | 7 |
| Sprint 7 | #49–#55 | 7 |
| **Tổng** | **55 issue** | **8 epic + 47 task** |

Các task có AC, checklist triển khai, môi trường, dependency dạng URL và liên kết dependency native GitHub; mỗi task có epic cha native. Các khoảng dependency trong kế hoạch đã được mở thành ID cụ thể. Tổng baseline có 113 cạnh dependency bắt buộc; sandbox provider S6-04 và P1 S6-05 không chặn release mô phỏng.

Mọi issue đang Open và mọi project item đang **Backlog** tại thời điểm kiểm chứng import. Không suy ra task đã xong từ code sẵn có.

## 3. Các trường và label

- `Status`: Backlog / Ready / In Progress / Review/Test / Done.
- `Sprint`: single-select S1–S7. Chưa dùng native dated Iteration vì chưa có ngày bắt đầu. Chọn ngày trong planning rồi mới bổ sung Iteration nếu cần.
- `Backlog ID`: ID ổn định, ví dụ S1-04; giữ nguyên khi chuyển sprint.
- `Epic`: E01–E08; `Work Type`: Epic / Story / Enabler / Spike / Bug.
- `Priority`: P0/P1/P2; S6-05 đang P1, các task còn lại theo baseline P0. S6-04 vẫn là việc có điều kiện; nếu chưa có provider phải ghi deferred, không tuyên bố tích hợp thật.
- `Target Milestone`: M0–M4. Task S1 gắn M0, S2–S5 gắn M1, S6 gắn M2, S7 gắn M3. M4 dành cho kế hoạch sau pilot.
- `Target Environment`: ghi dev/staging/prod; `Release Mode`: simulated cho backlog MVP.
- `Estimate` và `Assignees`: chưa gán, chốt theo capacity/owner thực tế.
- Labels: epic/story/enabler/spike, priority:P0/P1/P2, sprint:S1–S7, epic:E01–E08, release và blocked.

Mặc định View 1 của GitHub được giữ nguyên; dùng các view có tên cụ thể ở trên. Board layout và filter đã được API xác nhận. Chưa kiểm chứng trực quan bố cục cột hoặc chỉnh group/sort bằng giao diện; nếu cột không theo workflow, mở View options → Column by → Status và Save. Có thể đặt Group by → Sprint cho Sprint Forecast, Sort by → Priority cho Product Backlog. Không nhầm Group by (swimlane) với Column by của board.

## 4. Bắt đầu Sprint 1

1. Mở Sprint 1; xác định ngày bắt đầu và số giờ có thể làm trong hai tuần.
2. Đọc [S1-01 — kiểm kê repo](https://github.com/Anphan0612/HCMUE_Project/issues/9), chọn owner và estimate; chỉ đưa item đủ Definition of Ready vào Ready.
3. Chọn lượng việc vừa capacity, không kéo cả tám item vào In Progress. WIP đề xuất: một story chính/người.
4. Bắt đầu làm: Ready → In Progress. Liên kết PR/test/evidence vào issue.
5. Khi tích hợp xong: Review/Test. Chỉ Done sau khi đạt AC/DoD, có demo staging hoặc báo cáo spike/enabler tái lập.
6. Review cuối sprint: ghi kết quả Sprint Goal/M0, việc chưa xong và blocker; chuyển field Sprint khi phải lập kế hoạch lại, không đổi Backlog ID.

Sprint 1 là forecast đã phân nhóm, **chưa tự khởi động hoặc cam kết toàn bộ task**. Các sprint sau cũng chưa có ngày/estimate.

## 5. Quy tắc cập nhật trong quá trình làm

- Field `Sprint` là nguồn lịch thực tế; label sprint là bộ lọc phụ, phải đổi cùng khi chuyển sprint để không gây hiểu nhầm.
- AC/checklist và evidence trong issue là cơ sở nghiệm thu. Epic dùng native sub-issue progress; checklist issue con trong body là ảnh chụp baseline và cần cập nhật nếu sử dụng.
- Có dependency chưa xong không tự động chuyển task sang trạng thái Done/Blocked. Khi thực sự bị chặn: gắn `blocked`, ghi lý do, người gỡ chặn và thời điểm kiểm tra lại.
- Không coi merge PR là nghiệm thu. Kiểm tra Settings → Workflows của Project trước khi bật automation; không giả định automation đã được cấu hình để enforcing DoD.
- Mẫu PR nên liên kết issue. Chỉ dùng closing keyword khi thực sự đủ điều kiện đóng; nếu chưa đạt DoD dùng liên kết tham chiếu thay vì tự đóng lúc merge.
- Dev/staging/prod tách dữ liệu/secret. Go/No-Go → deploy đúng artifact → smoke test rồi mới mời pilot. Project có task không có nghĩa hạ tầng đã triển khai hoặc cho phép tiền thật.

## 6. Công cụ import và bằng chứng

- `scripts/setup-github-tracking.mjs`: trình tạo/import có các phase, mặc định validate/dry-run; không lưu token trong repo, dùng phiên đăng nhập `gh`.
- `docs/github-tracking.json`: mapping ID → issue URL/node ID/project item, milestone, field, view và dấu kiểm chứng. Đây là metadata, không chứa secret.

Kiểm tra local không ghi GitHub:

```sh
node --check scripts/setup-github-tracking.mjs
node scripts/setup-github-tracking.mjs validate
```

Kiểm tra trạng thái baseline trên GitHub (đọc remote, cập nhật dấu kiểm chứng local):

```sh
node scripts/setup-github-tracking.mjs verify --apply
```

Lệnh verify hiện cố ý yêu cầu baseline 55 item đều Open/Backlog; sau khi bắt đầu làm hoặc thêm task mới, phải cập nhật validator trước khi dùng làm kiểm tra vận hành. Không reset tiến độ thật để làm validator pass.

Các phase ghi remote chỉ chạy có chủ đích: `bootstrap`, `epics`, `tasks S1` đến `tasks S7`, `links`, `items`, `fields`, kèm `--apply`. Import là snapshot baseline, **không phải đồng bộ hai chiều**. Không xóa state/mapping rồi import lại hoặc ghi đè nội dung issue đã được người dùng cập nhật. Trước khi tái chạy phải review phase; không tự thay đổi tiến độ/status của item đã cấu hình.

Kết quả đã chạy đạt: syntax check, validate 8 epic/47 task/dependency không chu trình, và verify remote đủ 55 item Open/Backlog, sprint đúng, epic cha và mọi dependency bắt buộc tồn tại, Kanban có BOARD_LAYOUT. Một số lượt import gặp timeout/lỗi tạm thời GitHub nhưng đã tiếp tục bằng checkpoint và verify đạt sau cùng.

Sau lần verify đạt, terminal Zed phát sinh lỗi khởi chạy `libasound.so.2`; chưa kiểm tra tiếp được cấu hình cột hiển thị, automation hoặc smoke trực quan bằng trình duyệt. Lỗi này không phải bằng chứng import thất bại và không làm mất các tài nguyên đã xác minh trên GitHub.

## 7. Cập nhật checklist E01 — 2026-11-08

Theo yêu cầu theo dõi tiến độ, đã cập nhật trực tiếp và đọc lại xác minh body của [#9](https://github.com/Anphan0612/HCMUE_Project/issues/9), [#10](https://github.com/Anphan0612/HCMUE_Project/issues/10), [#12](https://github.com/Anphan0612/HCMUE_Project/issues/12), [#16](https://github.com/Anphan0612/HCMUE_Project/issues/16); [epic #1](https://github.com/Anphan0612/HCMUE_Project/issues/1) có checklist đầu ra thành phần.

- Tick phần đã có bằng chứng local: kiểm kê, ADR/tài liệu, khung hạ tầng/runbook, image build/smoke và spike rollback/concurrency.
- Tiêu chí gộp có checklist con; chỉ tick phần đạt, giữ checkbox tổng trống nếu thiếu staging/CI/quyết định nghiệp vụ.
- Evidence ghi rõ file local, kết quả test, lệnh tái lập và blocker. Chưa commit/push artifact, chưa có remote CI/staging nghiệm thu.
- Tất cả issue vẫn **Open**; không đổi field Status của Project, không tự tick hoàn tất issue con trong epic hoặc coi các đầu ra local là Done toàn task.
- Không tái import baseline để ghi đè checklist/evidence mới. `docs/github-tracking.json` và dấu verify import vẫn là snapshot lịch sử, không phải nguồn tiến độ hiện tại.

Bản tóm tắt local: [REPOSITORY_AUDIT.md §9](REPOSITORY_AUDIT.md#9-phạm-vi-epic-1-sau-lượt-triển-khai).

### Revision thiết kế sau review — 2026-11-21

#11/#14 có bộ đề xuất revision 2: workflow, bảng chuyển trạng thái, chart of accounts, guard giữ suất/ngân sách khiếu nại, thu hồi/bồi hoàn có nguồn, jobs/time, abuse và privacy. Chỉ tick đầu ra tài liệu đã viết/kiểm tra; không tick “không mâu thuẫn nghiệp vụ tiền”, phê duyệt chính sách, kiểm thử runtime hoặc Gate B. Bộ thiết kế vẫn chờ chủ dự án/reviewer/kế toán/pháp lý xác nhận; issue vẫn Open, chưa commit/push/deploy.
