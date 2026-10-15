# 🌳 Quy Trình Phân Nhánh & Quản Lý Git Chuẩn Agile (Atlassian Best Practices)

Tài liệu này chuẩn hóa quy trình phân nhánh và quản trị Git cho dự án **Nền tảng kết nối khảo sát NCKH (Khoa KHGD - HCMUE)** dựa trên triết lý Agile/DevOps của Atlassian.

---

## 🎯 4 Nguyên Tắc Cốt Lõi Của Git Trong Agile (Theo Atlassian)

1. **Task Branching (Nhánh theo Task / User Story):** 
   - Tuyệt đối **không code trực tiếp trên nhánh `main` hay `develop`**.
   - Mỗi User Story / Bug / Task được phân bổ trong Sprint sẽ có **1 nhánh riêng biệt**.
2. **Short-Lived Branches (Vòng đời nhánh ngắn):**
   - Nhánh tính năng chỉ nên tồn tại từ vài giờ đến tối đa vài ngày. 
   - Chia nhỏ User Story để tránh các nhánh rẽ quá lâu gây xung đột merge conflict lớn ("Merge Hell").
3. **Pull Request & Testable Branches (Kiểm thử độc lập):**
   - Tận dụng CI/CD tự động kiểm tra build & test trên nhánh PR trước khi merge.
   - Code review là bắt buộc trước khi đóng User Story (thỏa mãn *Definition of Done*).
4. **Main Always Green (Nhánh chính luôn ổn định & sẵn sàng release):**
   - Nhánh `main` luôn ở trạng thái sẵn sàng triển khai thực tế (Production Deploy trên Vercel).

---

## 🏗️ Kiến Trúc Phân Nhánh (Branching Strategy)

```mermaid
gitGraph
   commit id: "Initial commit"
   branch develop
   checkout develop
   commit id: "Sprint 1 Start"
   branch feature/FR01-auth
   checkout feature/FR01-auth
   commit id: "feat: login UI"
   commit id: "feat: OTP verification"
   checkout develop
   merge feature/FR01-auth id: "PR #1 (FR-01)"
   branch feature/FR11-survey-list
   checkout feature/FR11-survey-list
   commit id: "feat: survey card list"
   checkout develop
   merge feature/FR11-survey-list id: "PR #2 (FR-11)"
   branch release/v1.0.0
   checkout release/v1.0.0
   commit id: "chore: bump v1.0.0"
   checkout main
   merge release/v1.0.0 id: "Deploy Vercel Production"
   checkout develop
   merge release/v1.0.0 id: "Sync back to develop"
```

### 1. Nhánh dài hạn (Long-lived Branches)
| Tên nhánh | Mục đích | Quyền hạn |
| :--- | :--- | :--- |
| `main` | Chứa mã nguồn sản phẩm thực tế (Production). Deploy tự động lên Vercel Production. | Được bảo vệ (Protected). Chỉ nhận merge từ `release/*` hoặc `hotfix/*`. |
| `develop` | Chứa mã nguồn tích hợp trong Sprint hiện tại (Staging/Preview). Deploy tự động lên Preview Environment. | Được bảo vệ. Chỉ nhận code thông qua Pull Request từ các nhánh `feature/*` và `bugfix/*`. |

### 2. Nhánh ngắn hạn theo Sprint (Short-lived Branches)
| Loại nhánh | Quy tắc đặt tên | Nhánh xuất phát | Nhánh merge về |
| :--- | :--- | :--- | :--- |
| **Feature** | `feature/<task-id>-<mo-ta-ngan>` | `develop` | `develop` |
| **Bugfix** | `bugfix/<issue-id>-<mo-ta-ngan>` | `develop` | `develop` |
| **Release** | `release/v<version>` | `develop` | `main` & `develop` |
| **Hotfix** | `hotfix/<issue-id>-<mo-ta-ngan>` | `main` | `main` & `develop` |

*Ví dụ thực tế trong dự án HCMUE:*
- `feature/FR01-auth-google-sso` (Xác thực tài khoản cán bộ/sinh viên)
- `feature/FR11-survey-directory` (Trang danh sách khảo sát)
- `feature/FR20-wallet-ledger` (Sổ cái giao dịch ví)
- `bugfix/ISSUE14-fix-survey-countdown` (Sửa lỗi bộ đếm giờ khảo sát)
- `hotfix/SEV1-fix-otp-delivery` (Sửa khẩn cấp cổng gửi OTP email)

---

## 🔄 Quy Trình Làm Việc Hằng Ngày Trong 1 Sprint

```
[Sprint Planning: Nhận Task] 
      ⬇
[Tạo nhánh feature từ develop] 
      ⬇
[Lập trình & Commit theo Conventional Commits] 
      ⬇
[Tự kiểm thử & build local: npm run build] 
      ⬇
[Mở Pull Request vào develop] 
      ⬇
[Code Review & Thỏa mãn Definition of Done] 
      ⬇
[Merge PR & Xóa nhánh feature]
```

### Bước 1: Bắt đầu User Story mới
Luôn cập nhật mã mới nhất từ `develop` trước khi tách nhánh:
```bash
git checkout develop
git pull origin develop
git checkout -b feature/FR11-survey-list
```

### Bước 2: Commit mã nguồn có ý nghĩa (Conventional Commits)
Cú pháp: `loai(pham-vi): mo-ta-ngan`
- `feat:` Thêm tính năng mới (vd: `feat(survey): add filter by category and rewards`)
- `fix:` Sửa lỗi (vd: `fix(auth): fix token expiration redirect`)
- `docs:` Viết tài liệu (vd: `docs: update PRD and API contracts`)
- `style:` Định dạng code, css, không đổi logic code
- `refactor:` Tái cấu trúc mã nguồn
- `test:` Bổ sung hoặc sửa unit tests

### Bước 3: Đảm bảo code sạch trước khi tạo PR
```bash
# Kiểm tra build và typecheck
npm run build
```

### Bước 4: Đẩy nhánh lên Remote & Tạo Pull Request
```bash
git push -u origin feature/FR11-survey-list
```
- Mở Pull Request trên GitHub với đích đến là: **`base: develop` $\leftarrow$ `compare: feature/FR11-survey-list`**.
- Điền đầy đủ Checklist theo Template PR tự động.
- Gắn thẻ người Review (Peer review).

### Bước 5: Sau khi PR được duyệt và merge
Xóa nhánh local và cập nhật lại `develop`:
```bash
git checkout develop
git pull origin develop
git branch -d feature/FR11-survey-list
```

---

## 🚀 Đóng Gói Cuối Sprint (Release Workflow)

Khi hoàn thành các User Story cam kết trong Sprint:
1. Tạo nhánh release:
   ```bash
   git checkout develop
   git checkout -b release/v1.0.0
   ```
2. Thực hiện kiểm thử chấp nhận (UAT) và cập nhật số phiên bản trong `package.json`.
3. Mở PR merge `release/v1.0.0` vào `main` để triển khai lên Production.
4. Gắn Tag phiên bản trên `main`:
   ```bash
   git checkout main
   git pull origin main
   git tag -a v1.0.0 -m "Release Sprint 1: HCMUE Research Portal MVP"
   git push origin v1.0.0
   ```
5. Merge ngược lại `release/v1.0.0` vào `develop` để đồng bộ các thay đổi cuối cùng.

---

## 🛠️ Bộ Lệnh Git Bỏ Túi Cho Lập Trình Viên

| Mục đích | Câu lệnh |
| :--- | :--- |
| Xem trạng thái nhánh & file | `git status` |
| Lấy code mới nhất mà không mất code đang sửa | `git stash` $\rightarrow$ `git pull origin develop` $\rightarrow$ `git stash pop` |
| Xem lịch sử commit dạng cây đẹp mắt | `git log --oneline --graph --decorate --all` |
| Hủy bỏ thay đổi của 1 file khi chưa commit | `git checkout -- <file-path>` |
| Đổi tên nhánh hiện tại | `git branch -m <ten-moi>` |
