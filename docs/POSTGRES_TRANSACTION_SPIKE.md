# S1-08 — Spike transaction PostgreSQL

- Epic [E01 #1](https://github.com/Anphan0612/HCMUE_Project/issues/1), task [S1-08 #16](https://github.com/Anphan0612/HCMUE_Project/issues/16).
- Phạm vi: kiểm chứng rollback và conditional update dưới hai request đồng thời; **không phải ledger hoàn chỉnh**, không sửa `WalletService`/`SurveyService`.
- Evidence local 2026-11-08: PostgreSQL **16.13**, Java 21; `BudgetConcurrencyIT` **2 tests, 0 failures/errors** trong lượt Maven `verify -Ppostgres-it` (8 unit + 5 integration toàn bộ).
- Test source: `server/src/test/java/vn/edu/hcmue/nckh/infrastructure/BudgetConcurrencyIT.java`.

## Kịch bản và kết quả

| Kịch bản | Cách kiểm chứng | Kết quả |
|---|---|---|
| Rollback sau bút toán | Ngân sách ban đầu 100; trong một transaction trừ 80, insert posting rồi ném runtime exception | Ngân sách trở về 100, không còn posting |
| Hai request cùng chi 80 trên ngân sách 100 | Hai worker bắt đầu qua barrier; mỗi transaction chạy conditional update, chỉ insert posting khi update đúng 1 hàng | Chỉ 1 request thành công, còn 20, đúng 1 posting; không âm |

Test tạo/xóa bảng riêng `spike_budget` và `spike_posting`, có `CHECK (available >= 0)`. Không dùng hoặc thay đổi dữ liệu ví ứng dụng. Database test riêng và tmpfs, không chạy test vào dev/staging/prod.

## Quyết định kỹ thuật cho S3-02

Ưu tiên conditional update nguyên tử cho việc chi/giữ ngân sách một ví:

```sql
UPDATE wallet_budget
SET available = available - :amount
WHERE id = :id AND available >= :amount;
```

Đây là SQL minh họa chiến lược, **không phải tên bảng hoặc patch đã áp dụng**. Transaction phải ghi số dư và posting cùng nhau; chỉ coi giữ thành công khi affected rows = 1. PostgreSQL khóa hàng cập nhật và đánh giá lại điều kiện sau khi transaction cạnh tranh commit. `CHECK` không âm là phòng vệ bổ sung, không thay thế logic nghiệp vụ.

S3-02 phải chọn conditional update hoặc pessimistic lock cho schema thực tế, bảo đảm tương thích `@Version`/persistence context; không trộn bulk update với entity stale. Với nhiều ví, cần thứ tự lock ổn định, xử lý deadlock/retry có giới hạn. Giá trị `amount` phải dương và có kiểm overflow.

Các test này **chưa chứng minh**:

- Ledger cân bằng P/R/phí, giữ/giải phóng escrow, hoàn dư hay tính bất biến.
- Idempotency request/webhook, duplicate submission hoặc transaction nhiều ví.
- Retry sau timeout/pending/unknown, crash recovery và đối soát provider.
- Tải production, mọi lịch xen kẽ cạnh tranh, tiền thật hoặc migration/restore production.

`WalletService` hiện có optimistic version nhưng settlement còn thiếu và API chưa có ownership: các blocker vẫn giữ nguyên. S1-08 có báo cáo spike tái lập local; chưa tự chuyển issue Done khi dependency S1-04/staging và review chưa được nghiệm thu.

## Tái lập

Từ root repo:

```sh
docker compose -p hcmue-e01-ci -f docker-compose.test.yml up --abort-on-container-exit --exit-code-from tests
docker compose -p hcmue-e01-ci -f docker-compose.test.yml down
```

Nếu lệnh đầu lỗi, vẫn chạy lệnh dọn stack riêng. Báo cáo XML/text ở `server/target/failsafe-reports`. Không cần Java/Maven trên host; lần đầu cần mạng tải dependency. Xem [runbook](ENVIRONMENTS.md) cho cấu hình môi trường và toàn bộ bằng chứng.
