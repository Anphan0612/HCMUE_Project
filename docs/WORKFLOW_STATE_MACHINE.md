# Workflow, state machine, wireframe và threat model — S1-03, revision 2

- Task [#11](https://github.com/Anphan0612/HCMUE_Project/issues/11), liên quan [#14](https://github.com/Anphan0612/HCMUE_Project/issues/14). **Đề xuất sửa sau review, chưa được duyệt, chưa triển khai.** Không dùng làm hợp đồng S4/S5 đã chốt.
- Nguồn yêu cầu có trong repo: [PRD §4](../PRD%20–%20Nền%20tảng%20kết%20nối%20khảo%20sát%20NCKH%20(Khoa%20KHGD).md), FR-04/06/07/13/15/20/21/30/33/34/40. Không sửa PRD trong lượt này.
- Bộ thiết kế gồm tài liệu này, [bảng chuyển trạng thái](WORKFLOW_TRANSITIONS.md), [chart of accounts](LEDGER_ACCOUNTING_MODEL.md), [gate form/tiền và privacy](GATES_EXTERNAL_FORM_MONEY.md). Khi có khác biệt phải sửa cả bộ trước khi implement.
- Code prototype vẫn tự ACTIVE, chưa dùng submissions, rút tiền ghi COMPLETED ngay. [Kiểm kê](REPOSITORY_AUDIT.md) không phải chứng nhận an toàn. Gate B tiền thật vẫn đóng.

## 1. Quy ước và bất biến

- Prefix enum theo aggregate: `SUR_`, `ATT_`, `SUB_`, `WD_`, `REC_`. Không dùng chung enum `REJECTED`/`CANCELLED` giữa các máy trạng thái.
- Principal server quyết định actor/quyền sở hữu; không tin ID, đồng hồ, kết quả form hay số dư từ client. Admin có lợi ích liên quan không được duyệt khảo sát, phản hồi, case hoặc lô của mình.
- Trạng thái + số dư + suất + journal + idempotency result + audit + outbox cùng một transaction. Không ghi được audit bắt buộc thì rollback. Audit/outbox không chứa OTP, mã hoàn thành hoặc tài khoản ngân hàng đầy đủ.
- Tiền là BIGINT nguyên đồng; `CHECK(P >= R AND R >= 0)`, `F=P-R`; kiểm overflow cả `target*P`. P/R/F bất biến theo snapshot đã xác nhận. Không làm tròn P và R riêng tùy tiện; ví dụ F=0 hợp lệ. Phụ phí mới cần báo giá/điều khoản riêng, không tự lấy từ R.
- Double-entry: tổng **debit − credit = 0** mỗi journal; không phải tổng số dư không dấu bằng 0. Cash và các ngăn liability không âm. Chi tiết nguồn tiền/ngoài hệ thống ở ledger.
- Không thể vừa giữ nguyên P trong escrow **và** tạo thêm R pending. SUBMIT chuyển P thành `student_pending=R` + `deferred_fee=F`, tổng nghĩa vụ vẫn P.

## 2. Participation, attempt và submission: retry không phá FR-13

**Chọn participation chuẩn duy nhất, không xóa unique rồi cho nộp lại tùy ý:**

| Đối tượng đề xuất | Ràng buộc / vai trò |
|---|---|
| `participations` | `UNIQUE(survey_id, student_id)`; giữ counters, code lock, lịch sử quyền làm của một SV/khảo sát |
| `attempts` | Nhiều child attempt; `UNIQUE(participation_id, sequence)`; partial unique index `ON(participation_id) WHERE state='ATT_STARTED'` |
| `submissions` | `UNIQUE(participation_id)` và `UNIQUE(attempt_id)`; tối đa một lần nộp được chấp nhận, kể cả đã bị từ chối |
| `recovery_cases` | Tách khỏi submission, nguồn journal bắt buộc; partial unique theo submission cho tối đa một case OPEN/FROZEN/CONFIRMED/PARTIAL; incident mới nối case đang hoạt động |

Migration V1 hiện có `UNIQUE(survey_id, student_id)` ở submissions nhưng chưa có participation/attempt; thiết kế này cần migration riêng, không coi schema đã có sẵn.

Retry bằng **attempt mới** chỉ sau `ATT_EXPIRED`/`ATT_ABANDONED`, khi chưa có submission, participation không bị khóa, khảo sát đang ACTIVE và còn suất/tiền. Attempt cũ giữ lịch sử và không thể nộp. Retry không reset code counter. `ATT_CANCELLED` do admin và `ATT_CODE_LOCKED` không được tự start lại; admin phải giải quyết case, không mở khóa theo TTL.

```mermaid
stateDiagram-v2
    [*] --> ATT_STARTED: A01 giữ P và suất
    ATT_STARTED --> ATT_EXPIRED: A04 hết TTL
    ATT_STARTED --> ATT_ABANDONED: A05 SV hủy
    ATT_STARTED --> ATT_CODE_LOCKED: A03 dùng hết ngân sách mã
    ATT_STARTED --> ATT_CANCELLED: A06 admin hủy hoặc thu hồi mã
    ATT_STARTED --> ATT_SUBMITTED: A07 hoặc A08 nộp đúng hạn
```

Sai mã còn hạn mức chỉ tăng counter, không có node INVALID_CODE. ATT_SUBMITTED tạo đúng một submission; retry sau expiry/abandon tạo child attempt mới, không quay lại sửa node lịch sử. Ngoại lệ khôi phục quyền sau CODE_LOCKED/CANCELLED phải qua A09 trong bảng hợp đồng.

### 2.1. Thử mã và TTL

- Không có trạng thái `INVALID_CODE`. Lưu `code_attempts_used` và `failed_attempts` trên participation; mặc định ngân sách **5 lần kiểm mã tổng cộng**, sai thì tăng thêm failed_attempts. Lần thứ 5 đúng vẫn được submit; lần thứ 5 sai kết thúc `ATT_CODE_LOCKED`, đặt cờ khóa participation và giải phóng P/suất đúng một lần.
- CSPRNG 12 ký tự base32 đồng đều = 60 bit; HMAC gắn survey/code_version/keyID, so sánh constant-time. Không công khai mã/hash. Mã chung vẫn có thể được chia sẻ, entropy không chứng minh hoàn thành. Rate limit email/IP/survey/global chống nhiều tài khoản đoán mã.
- Admin độc lập có thể cấp **ngoại lệ thêm hạn mức** với lý do/case, xác thực lại, audit và thông báo SV. Không reset counter cũ; lưu `allowed_code_attempts = 5 + approved_grants`. Chỉ cho start mới sau xử lý khóa có kiểm soát, chưa có submission; không đổi trạng thái attempt cũ. Hạn mức ngoại lệ cần duyệt.
- Idempotent retry cùng key/payload không tăng counter; cùng key khác payload bị từ chối. Mã/code version bị thu hồi không được xác minh, trả lỗi chung và chuyển admin xem xét; không âm thầm chấp nhận mã cũ.
- `min_duration_seconds = ceil(estimated_duration_seconds * 0.5)` (FR-30); đúng ngưỡng vào pending thường, nhỏ hơn vào manual. Chỉ dùng tên tham số này trong code/test đích.
- Đề xuất `expires_at=min(started_at + max(2*estimated_duration,15 phút), survey.deadline_at)`. Không gia hạn attempt cũ bằng cách gia hạn survey.
- Lấy giờ DB **sau khi đã lấy khóa** các đối tượng liên quan; PostgreSQL `now()` là thời điểm bắt đầu transaction, có thể cũ sau khi chờ lock. Chốt `op_now=clock_timestamp()` sau lock và dùng nhất quán trong conditional updates cùng giao dịch.

```sql
-- Pseudocode: principal, survey, participation, code budget và source money đã kiểm/khóa.
UPDATE attempts
SET state = :submitted_state, submitted_at = :op_now
WHERE id = :attempt_id AND state = 'ATT_STARTED'
  AND expires_at > :op_now;
-- affected_rows=1 mới insert UNIQUE submission + chuyển P thành R pending/F deferred.
-- EXPIRE chỉ thắng khi state='ATT_STARTED' AND expires_at <= :op_now.
```

**Chốt đề xuất nộp muộn: không nhận sau TTL**, kể cả worker expire chưa chạy. Đúng thời điểm `expires_at` thì hết hạn. Tranh submit/expire chỉ một bên chuyển trạng thái/chuyển tiền. Counter sai mã vẫn được commit khi API trả lỗi kiểm mã (không rollback số lần sai do runtime exception).

## 3. Khảo sát và ngân sách

```mermaid
stateDiagram-v2
    [*] --> SUR_DRAFT
    SUR_DRAFT --> SUR_PENDING_APPROVAL: gửi báo giá đã xác nhận
    SUR_PENDING_APPROVAL --> SUR_REJECTED: admin độc lập từ chối
    SUR_PENDING_APPROVAL --> SUR_CANCELLED: owner hủy
    SUR_PENDING_APPROVAL --> SUR_ACTIVE: admin duyệt và HOLD thành công
    SUR_ACTIVE --> SUR_PAUSED: owner tạm dừng
    SUR_PAUSED --> SUR_ACTIVE: tiếp tục trước deadline
    SUR_ACTIVE --> SUR_SUSPENDED: admin khóa hoặc rủi ro cao
    SUR_PAUSED --> SUR_SUSPENDED: admin khóa
    SUR_SUSPENDED --> SUR_PAUSED: admin gỡ sau kiểm tra
    SUR_ACTIVE --> SUR_CLOSING: owner đóng hoặc đủ số từng duyệt hoặc deadline
    SUR_PAUSED --> SUR_CLOSING: đóng hoặc deadline
    SUR_SUSPENDED --> SUR_CLOSING: admin hủy hoặc deadline
    SUR_CLOSING --> SUR_CLOSED: hết attempt và review và hạn khiếu nại và dispute và hold; hoàn free
```

- Duyệt mà HOLD thất bại (thiếu tiền/lỗi transaction) thì **vẫn SUR_PENDING_APPROVAL**, không tạo journal/ACTIVE; ghi audit thất bại riêng, báo owner nạp/đề nghị retry với command mới. Không có ACTIVE thiếu ngân sách.
- `SUR_PAUSED`: ngừng start mới; STARTED còn TTL vẫn nộp được; đồng hồ deadline/TTL/72 giờ không dừng. `SUR_SUSPENDED`: chặn start/submit và auto-approve, giữ bằng chứng; TTL vẫn chạy, báo SV không được nộp trong thời gian khóa. Không tự hoàn/xóa submission đã nộp. Chính sách bù công sức khi khóa cần phê duyệt, không tự sinh thưởng.
- Risk hold là đối tượng riêng `survey_holds` có case/reason/version, không chỉ suy từ enum survey. Có command đặt/gỡ hold độc lập ở CLOSING (S14/S15); gỡ hold không mở lại admissions. Tới deadline, survey SUSPENDED chuyển CLOSING nhưng hold vẫn tồn tại và được admin gỡ sau review; không để mắc kẹt vì command resume yêu cầu trước deadline. Nếu có nhiều hold, xử lý/gỡ từng case; còn bất kỳ hold nào thì không auto-approve/refund. Khảo sát đã CLOSED không mở lại; incident mới đi recovery case.
- Admin hủy do vi phạm: sang CLOSING, đánh dấu `cancel_reason`; hủy các attempt chưa nộp thành `ATT_CANCELLED` và trả P về free trong transaction theo từng lượt có audit; pending/dispute chuyển admin xử lý độc lập, không hoàn nghĩa vụ chưa giải quyết.
- Gia hạn là **command giữ nguyên state** (ACTIVE/PAUSED, chưa hết deadline), cần owner xác nhận và admin độc lập duyệt; chỉ đổi deadline/tăng target, không sửa P/R, form hoặc eligibility của lượt đã bắt đầu. `extra_hold=delta_target*P` (chỉ đổi deadline thì bằng 0). HOLD thêm + version mới + lịch audit cùng transaction; thiếu tiền giữ nguyên toàn bộ. Không gia hạn CLOSING/CLOSED để mở lại.

### 3.1. Capacity, reject và close

`occupied = STARTED + PENDING_REVIEW/MANUAL_REVIEW + REJECTED còn hạn/DISPUTED + APPROVED/AUTO_APPROVED` (mỗi participation chỉ thuộc một nhóm). Đã duyệt có recovery vẫn chiếm suất; không tái bán lịch sử đã thu thập. Admission cần **đồng thời** `occupied < target`, `survey_free >= P`, ACTIVE, trước deadline và quota SV còn hiệu lực.

**Đề xuất thận trọng sửa bản cũ:** khi từ chối nhưng chưa final, giữ **cả suất lẫn P** tới hết hạn khiếu nại/kết thúc dispute. Điều này giảm tốc độ thay mẫu nhưng không vượt target khi đảo quyết định. Chỉ `SUB_REJECTED_FINAL` mới trả suất và P về free. EXPIRED/ABANDONED/CODE_LOCKED/CANCELLED trước submit trả suất/P ngay. Không phải mọi REJECTED đều đã giải phóng suất.

`occupied = target` **chỉ chặn start mới**, survey vẫn ACTIVE để có thể cấp thay thế sau từ chối cuối nếu còn hạn/free. Vào CLOSING khi owner đóng, hết hạn hoặc số participation **từng được duyệt** đạt target (mỗi participation một lần, kể cả sau đó revoked); **không tự mở lại** nếu sau đó có lượt hết hạn/từ chối. Nếu muốn thu thêm mẫu sau CLOSING phải tạo khảo sát mới theo quy trình duyệt, không tái sử dụng journal.

CLOSING → CLOSED chỉ khi:

1. Không còn ATT_STARTED, pending/manual review hoặc admin hold liên quan.
2. Không còn SUB_REJECTED với `appeal_deadline_at > op_now`, không còn DISPUTED; mọi quyết định cuối đã quyết toán.
3. `attempt_reserved`, `student_pending`, `deferred_fee`, `rejection_reserve` của survey đều 0; recovery đã mở trước khi đóng không còn nghĩa vụ chưa xử lý.
4. Chỉ hoàn **số dư thực survey_free** sang creator_available đúng một lần. Không lấy tổng HOLD trừ pending lại; các ngăn đã tách không được cộng/trừ hai lần.

## 4. Submission, khiếu nại và hậu kiểm

```mermaid
stateDiagram-v2
    [*] --> SUB_PENDING_REVIEW: nộp hợp lệ và đủ min_duration_seconds
    [*] --> SUB_MANUAL_REVIEW: quá nhanh hoặc có risk hold
    SUB_PENDING_REVIEW --> SUB_APPROVED: owner duyệt
    SUB_PENDING_REVIEW --> SUB_AUTO_APPROVED: quá 72 giờ và không hold
    SUB_PENDING_REVIEW --> SUB_MANUAL_REVIEW: admin hoặc risk engine chuyển kiểm tra
    SUB_PENDING_REVIEW --> SUB_REJECTED: owner từ chối có lý do
    SUB_MANUAL_REVIEW --> SUB_APPROVED: admin độc lập duyệt
    SUB_MANUAL_REVIEW --> SUB_REJECTED: admin độc lập từ chối
    SUB_REJECTED --> SUB_DISPUTED: SV khiếu nại trước deadline
    SUB_REJECTED --> SUB_REJECTED_FINAL: hết cửa sổ không khiếu nại
    SUB_DISPUTED --> SUB_APPROVED: admin đảo từ chối từ reserve
    SUB_DISPUTED --> SUB_REJECTED_FINAL: admin giữ nguyên
```

- MANUAL_REVIEW **chỉ admin độc lập** quyết định, không owner. Auto-approve không vượt MANUAL_REVIEW, admin hold, suspension hoặc dispute.
- `submitted_at + 72 giờ` là **giờ lịch** UTC, không phải 3 ngày làm việc. Miễn auto-approve cho rủi ro là **ngoại lệ đề xuất so với FR-06**, cần chủ dự án phê duyệt và đồng bộ PRD; chưa được coi khớp PRD hoàn toàn.
- Từ chối chuyển `student_pending R + deferred_fee F → rejection_reserve P`. Người đăng chưa bị tính phí, SV không còn thưởng pending; UI hiện quyền khiếu nại và khoản đang bảo đảm, không hiển thị là available của owner.
- Đề xuất cửa sổ nộp khiếu nại **3 ngày làm việc** từ `rejection_notice_at` (thông báo trong ứng dụng ghi cùng transaction). Đây là **chính sách mới**; FR-34 chỉ quy định SLA admin quyết định trong 3 ngày làm việc từ lúc nhận khiếu nại. Không đánh đồng hai mốc. Email chỉ hỗ trợ thông báo, không làm thay đổi mốc.
- `appeal_deadline_at` và `decision_due_at` được tính/lưu theo lịch version đã duyệt (§7), không tự đổi khi lịch sau này thay đổi; sự cố thông báo/hệ thống phải admin gia hạn có audit trước khi giải phóng reserve.
- Khiếu nại thắng lấy P từ rejection_reserve, ghi R available + F revenue; **không có fallback lấy tiền nền tảng sau khi hoàn khảo sát**.

### 4.1. Gian lận sau khi đã duyệt / lộ mã

Không chuyển lịch sử APPROVED thành FAILED hoặc xóa journal. Mở `REC_OPEN → REC_FROZEN → REC_CONFIRMED / REC_CLEARED`; confirmed có thể sang `REC_PARTIAL` rồi tiếp tục thu/bù nhiều đợt tới REC_RESOLVED. Submission giữ lịch sử duyệt, có `effective_validity=UNDER_REVIEW/REVOKED/VALID` và case reference dưới version lock. Tối đa **một case hoạt động mỗi submission**: incident mới nối case đó. CLEARED trả hết frozen, trở lại VALID, incident mới mới mở case kế tiếp; sau CONFIRMED/RESOLVED đã REVOKED thì bằng chứng mới chỉ nối root case, không mở claim trả tiền mới. Cap thu/bù tích lũy theo journal gốc xuyên mọi case; không cộng lại suất.

- Case nghi vấn: giữ phần thưởng gốc **còn chưa chi** bằng chuyển available → student_frozen; không động tới tiền unrelated, không giật từ PROCESSING/UNKNOWN. Thu hồi quyền nộp/rút mới không xóa nghĩa vụ đang tồn tại.
- Minh oan: frozen → available. Xác nhận gian lận: chỉ thu được phần thực còn có nguồn bằng bút toán bù, phí hoàn theo nguồn thật; không âm ví, không tự lấy lại khoản PAID.
- Thiếu nguồn sau cash-out: nghĩa vụ hợp đồng/pháp luật đã phát sinh phải ghi `unfunded_reimbursement_payable` **NONSPENDABLE** và chi phí cân bằng dù chưa có cash; báo thiếu phủ/incident, không ghi thành ví rút được. Cấp ví/thanh toán sau chỉ khi có **quỹ đã cấp thật**, hai người duyệt và hạn mức, giảm payable chứ không ghi chi phí lần hai. Recovery nhiều đợt phải thu hoặc trả hết frozen trước khi RESOLVED; thu muộn không credit owner thêm lần nữa. [Ledger §6–7](LEDGER_ACCOUNTING_MODEL.md) mô tả chi tiết.
- Mã lộ: thu hồi phiên bản, đặt risk hold (ACTIVE/PAUSED → SUSPENDED; đã CLOSING thì giữ nguyên state nhưng chặn xử lý tự động), rà soát các lượt bị ảnh hưởng; không tự kết luận tất cả SV gian lận. Hủy attempt chưa nộp có audit; submission đã có qua manual/recovery riêng.

## 5. Rút tiền và thông tin nhận

```mermaid
stateDiagram-v2
    [*] --> WD_REQUESTED: giữ số dư available
    WD_REQUESTED --> WD_CANCELLED: SV hủy trước chốt lô
    WD_REQUESTED --> WD_REJECTED: admin hoặc validation từ chối
    WD_REQUESTED --> WD_BATCHED: chốt cutoff và snapshot
    WD_BATCHED --> WD_REJECTED: checker loại dòng sai trước gửi
    WD_BATCHED --> WD_PROCESSING: checker độc lập duyệt và worker gửi
    WD_PROCESSING --> WD_PAID: chứng từ xác nhận chi
    WD_PROCESSING --> WD_FAILED: chắc chắn chưa chi
    WD_PROCESSING --> WD_UNKNOWN: timeout hoặc kết quả mơ hồ
    WD_UNKNOWN --> WD_PAID: đối soát đã chi
    WD_UNKNOWN --> WD_FAILED: đối soát chắc chắn chưa chi
```

- Yêu cầu ≥30.000đ, chỉ available; giữ sang student_withdrawing. CANCELLED/REJECTED/FAILED trả hold **một lần** (nếu có risk hold liên quan thì sang student_frozen thay vì làm available); PAID giảm cash và withdrawing. UNKNOWN giữ nguyên hold, không retry mù/hoàn sớm.
- Sai thông tin nhận phát hiện trước gửi: REJECTED có reason, hoàn hold; sửa thông tin cần yêu cầu mới và duyệt lại. Nếu provider đã nhận lệnh, sai người nhận vẫn PROCESSING/UNKNOWN tới khi có chứng cứ cuối, không hủy tại DB để gửi lại.
- Snapshot **recipient_id + version** lúc yêu cầu, khóa lại khi BATCHED; đổi hồ sơ không đổi ngầm snapshot. Đề xuất re-auth + thông báo + cooldown 24 giờ sau đổi người nhận; REQUEST/BATCH/SEND đều kiểm cooldown, account status, risk hold và quyền hiện tại. Không tự sửa người nhận của lệnh đang PROCESSING/UNKNOWN.
- Maker tạo lô không được checker duyệt, người hưởng lợi/owner liên quan không được duyệt. Không đủ hai người độc lập thì không chi thật. Lô có dòng bị loại chỉ gửi các dòng đã duyệt riêng; aggregate lô được tính từ kết quả từng dòng, không ép cả lô PAID.
- Sổ SIMULATED tách khỏi REAL; PAID mô phỏng không được dùng chứng từ giả trong sổ thật. Gửi provider qua outbox với tham chiếu duy nhất; không thể hứa exactly-once giữa DB/provider nếu provider không hỗ trợ idempotency, phải UNKNOWN/đối soát thay vì gửi lại.

## 6. Chống động cơ xấu và xung đột lợi ích

Đây là **chính sách đề xuất**, không tự kết luận gian lận hoặc tịch thu tiền:

- FR-33 vẫn gắn cờ **mọi** tỷ lệ từ chối >20%; mẫu nhỏ hiện là low-confidence, không bỏ qua cờ. Cỡ mẫu tối thiểu *n=20 quyết định* dùng cho hành động tự động: tỷ lệ reject >20% thì SUSPEND cấp lượt mới, buộc owner-review chuyển MANUAL_REVIEW, admin độc lập rà soát.
- Theo dõi tỷ lệ SV thắng khiếu nại `overturned / resolved_appeals`; tối thiểu *5 appeal đã xử lý* và *>20%* thắng thì kích hoạt xem xét owner/tạm ngưng xuất bản khảo sát mới. Khiếu nại chưa xử lý không được tính vào mẫu số. Các ngưỡng cần duyệt/thử dữ liệu, không thay phán quyết.
- Hành vi nghiêm trọng có bằng chứng có thể admin hold ngay dù chưa đủ mẫu. Không cho owner/admin có lợi ích tự gỡ hold hoặc duyệt case của mình; kháng nghị bằng reviewer khác và audit.
- Seat hoarding: đề xuất tối đa 2 attempt đồng thời/SV toàn nền tảng, 3 start/participation/24 giờ, TTL và quota theo account/IP/survey; expire/abandon không reset quota/counter. Chặn tự tham gia survey do mình/nhóm mình sở hữu; phát hiện vòng tiền/nhóm người nhận nhưng không coi IP chung là bằng chứng chắc chắn.
- Hạn mức nạp/chi/lô, theo dõi liên kết tài khoản, nguồn tiền và tự giao dịch; pháp lý/provider phải duyệt yêu cầu chống rửa tiền áp dụng trước Gate B. Không tuyên bố hệ thống là giải pháp AML hoàn chỉnh.
- Dữ liệu đã nằm ở form ngoài không thể bị thu hồi bằng quyết định nền tảng; reserve/admin review/khiếu nại chỉ giảm động cơ từ chối lấy dữ liệu miễn phí.

## 7. Thời gian, job nền và nhiều instance

Lưu Instant UTC; dùng `Asia/Ho_Chi_Minh` chỉ để tính lịch nghiệp vụ. `business_calendar(version,date,is_working_day,source,approved_by)` có cuối tuần/ngày lễ/Tết và ngày làm bù đã phê duyệt. Không tự suy Tết bằng công thức hay dùng lịch mặc định thiếu dữ liệu.

Đề xuất `add_business_days(t,3)`: không tính ngày chứa t, lấy 3 ngày làm việc tiếp theo trong lịch version, giữ giờ địa phương của t; lưu deadline UTC. Ví dụ thứ Sáu 09:00 → thứ Tư 09:00 nếu không có lễ/làm bù. SLA xử lý tính từ `appeal_received_at`, không từ ngày rejected. Thiếu lịch cho giai đoạn cần tính: fail closed khi tạo/finalize deadline, giữ reserve, báo incident; không hoàn hoặc tự chốt quá hạn bằng lịch đoán.

| Job | Điều kiện theo giờ DB và tác động | Khôi phục khi bỏ lỡ |
|---|---|---|
| Expire TTL | ATT_STARTED, expires_at ≤ op_now; trả P/suất một lần | Quét mọi dòng quá hạn, không chỉ phút hiện tại |
| Auto-approve | SUB_PENDING_REVIEW, submitted_at+72h ≤ op_now; không hold/suspended/conflict | Quét backlog theo due_at; không thay submitted_at để che chậm |
| Finalize rejection | Hết appeal_deadline, không dispute; reserve → free, giải phóng suất | Đua appeal dưới cùng khóa; không cần chờ email job |
| Close/refund | SUR_CLOSING và đủ toàn bộ guard §3.1 | Quét lại đến khi mọi nghĩa vụ xong; journal key đóng duy nhất |
| Weekly batch | Cutoff đề xuất thứ Sáu 12:00 giờ VN; ngày nghỉ dịch sang ngày làm việc kế tiếp cùng giờ | Khóa kỳ gốc (ngày thứ Sáu), quét các kỳ chưa xử lý; request sau cutoff chờ kỳ kế, không gộp thành lô tùy ý |
| SLA/risk/reconcile | Escalate manual/dispute quá hạn; đối soát UNKNOWN/provider | Không tự approve/reject chỉ vì quá SLA; queue tồn đọng có owner/alert |

Mỗi job có lease DB `(job,period,owner,lease_until,fencing_token)` để phối hợp instance; **lease không đủ bảo đảm đúng một lần**. Worker khóa từng aggregate `FOR UPDATE SKIP LOCKED`, đọc lại state/version/deadline và idempotency trước journal, xử lý batch nhỏ, commit từng đơn vị. Mất lease thì token cũ không được ghi/kích hoạt outbox mới. Quét lại sau crash; không chỉ dựa cron tại một thời điểm.

Thứ tự khóa thống nhất: survey → participation → attempt/submission → wallet/account theo ID tăng dần. Luồng qua nhiều survey phải khóa survey ID tăng dần trước; command chỉ chạm ví (withdrawal) không được lấy ngược khóa survey sau khóa ví. Deadlock/serialization retry có giới hạn dùng cùng business key. Worker provider dùng outbox lease + tham chiếu provider cố định; crash/timeout sau gửi phải query/đối soát, không tạo lệnh chi mới. Outbox gửi thông báo at-least-once, consumer deduplicate; email lỗi không rollback settlement đã commit.

## 8. Wireframe và trạng thái lỗi

Mọi đồng hồ UI **chỉ hiển thị**, server quyết định TTL/deadline/suất/số dư; UI refetch sau lỗi 409 và không tự suy rằng tiền đã hoàn.

| Màn | Thành phần / trạng thái lỗi bắt buộc |
|---|---|
| 1. OTP | Email, 6 số, gửi lại có cooldown; lỗi chung, không lộ tài khoản; thông báo dự án cá nhân |
| 2. Danh sách survey | Filter thời lượng/thưởng/chủ đề, R, suất thực khả dụng, hạn; nhấn start hết suất/thiếu ngân sách trả 409 và cập nhật thẻ |
| 3. Làm survey | Link form tab mới, attempt reference, TTL, min_duration_seconds, nhập mã; expiry/codelocked/paused/suspended/mất mạng có hướng dẫn, không hứa tiếp nhận muộn |
| 4. Ví | Pending/available/withdrawing/frozen, ledger phân trang, nhãn MÔ PHỎNG; không dùng pending để rút, hiển thị risk hold |
| 5. Owner dashboard | Quote P/R/F/target, xác nhận HOLD; thiếu tiền lúc duyệt/extension giữ nguyên trạng thái; reject cần lý do, xem chỉ số từ chối/appeal |
| 6. Lượt làm của tôi | ATT/SUB status và lịch sử, lý do từ chối, deadline theo lịch, form appeal tối thiểu, kết quả/notification; lỗi quá hạn không âm thầm mất dữ liệu |
| 7. Admin manual/appeal | Bằng chứng đã giảm PII, SLA, nguồn reserve, conflict-of-interest banner; approve/reject có lý do, bị chặn nếu reviewer liên quan |
| 8. Duyệt lô | Maker/checker, cutoff, recipient version che một phần, cooldown, tổng/chi tiết; loại dòng sai trước gửi, xác nhận hai bước; không có nút sửa ngầm người nhận |
| 9. Đối soát UNKNOWN/recovery | Provider reference, lần query, chứng từ, hold còn lại, phần thiếu nguồn; PAID/FAILED cần bằng chứng, không có nút retry mù/ghi có vô điều kiện |

## 9. Threat model (STRIDE)

Tất cả biện pháp là **mục tiêu chưa triển khai** trừ hạ tầng local đã có evidence riêng; không dùng bảng như kết quả penetration test.

| Nhóm / tài sản | Đe dọa | Biện pháp / rủi ro còn lại |
|---|---|---|
| Spoofing — OTP/session | Spam/replay/chiếm phiên | OTP HMAC, atomic consume, revoke session, MFA admin, không log mã; prototype còn lỗi |
| Tampering — API/ledger | IDOR, sửa amount/time, double spend | Principal/RBAC, price snapshot, conditional update, balanced journal, chống overflow; spike không thay integration test |
| DoS — suất | Sybil giữ suất hàng loạt | Quota start đồng thời/ngày + TTL/rate limit; IP chung không đủ để kết tội |
| Fraud — mã form | Brute force, lộ/chia sẻ mã | 60-bit CSPRNG, HMAC version, budget 5/participation, multi-scope throttle; không ngăn chia mã/thông đồng |
| Fraud — dòng tiền | Owner và SV thông đồng/rút vòng | Chặn self/group participation, theo dõi liên kết/velocity, hạn mức, review độc lập, provider/legal gate; không tuyên bố loại bỏ AML risk |
| Elevation/conflict | Admin tự duyệt survey/lô/case có lợi | Maker-checker, deny self/related-party approval, MFA, quyền tối thiểu, không đủ người thì dừng |
| Repudiation — admin/owner | Chối thay đổi/tẩy audit, reject lấy dữ liệu | Audit append-only actor/role/command/reason/version/DB-time, lưu kiểm soát toàn vẹn riêng, admin không sửa/xóa, reconciliation/outbox trace |
| Payout — người nhận | Đổi ngân hàng sát giờ chi, UNKNOWN retry | Reauth/cooldown, immutable recipient version, audit/notify; unknown giữ hold tới chứng cứ cuối |
| Privacy — PII/ngân hàng | Lộ query/log/export/backup, giữ vô hạn | Mã hóa, masking, data map/retention/legal hold, access audit; [gate privacy](GATES_EXTERNAL_FORM_MONEY.md) §6.2 đối chiếu NĐ13 và văn bản mới 2026 |
| Export/link/infra | Formula injection, phishing/SSRF, secret chéo | Escape Excel, review URL/allowlist + chống fetch mạng nội bộ, DB riêng/console tắt, HTTPS/access control còn chưa triển khai |

## 10. Quyết định cần duyệt và điều kiện chuyển sang S4/S5

- [x] Bản sửa mô tả canonical participation/retry, lock code, reserve khiếu nại, hậu kiểm, bảng chuyển, tài khoản và bất biến, jobs/time, abuse/privacy/wireframe.
- [ ] Chủ dự án duyệt: giữ cả suất/P trong appeal, không nhận muộn, không mở lại CLOSING, quota/TTL/60-bit/5 tries/ngoại lệ, gia hạn/giữ thêm ngân sách.
- [ ] Duyệt ngoại lệ FR-06 cho manual/risk; phân biệt cửa sổ khiếu nại đề xuất với SLA FR-34; lịch ngày làm việc/cutoff/cooldown/ngưỡng abuse.
- [ ] Kế toán/pháp lý duyệt chart of accounts, quyền freeze/recover, nguồn bồi hoàn, dữ liệu cá nhân và văn bản hiện hành; đủ maker-checker độc lập.
- [ ] Reviewer xác nhận bộ tài liệu không còn mâu thuẫn; sau đó mới chốt hợp đồng S4/S5 và migration/test backlog. Không tự tick AC này bằng việc viết xong tài liệu.

[WORKFLOW_TRANSITIONS.md](WORKFLOW_TRANSITIONS.md) là bảng lệnh/guard/posting/idempotency/audit/notify cần đối chiếu khi code và test; chưa có migration/API hoặc bằng chứng thực thi cho revision này.

## 11. Đối chiếu các điểm review

| Điểm review | Phần sửa trong đề xuất | Chưa được coi là hoàn tất |
|---|---|---|
| 1. UNIQUE/retry/INVALID_CODE | §2: participation unique, child attempts, một submission, counter và CODE_LOCKED + admin grant | Migration/kiểm thử race |
| 2. Refund/khiếu nại | §3–4, ledger: giữ cả suất/P kể cả rejected chưa có đơn; close guard tường minh, không fallback tiền tưởng tượng | Duyệt cửa sổ và nghĩa vụ pháp lý |
| 3. Động cơ reject | §6: vẫn flag >20%, min sample cho hành động, appeal win rate, hold/admin độc lập | Hiệu chỉnh ngưỡng, không thể thu hồi dữ liệu form |
| 4. Chuyển thiếu | §3–5, S14/S15 và bảng lệnh: suspend/cancel/extend/pause/HOLD lỗi, recovery, batch reject/recipient | Code/API/provider evidence |
| 5. Threat/privacy | §9 + gate §6.2: hoarding, self-dealing, entropy, maker-checker/audit, NĐ13 và luật/nghị định mới | Legal/privacy review hiện hành |
| 6. Chart of accounts | Ledger: R pending/F deferred thay P hold, journal cân, payable thiếu nguồn không được rút | Kế toán duyệt và integration tests |
| 7. Job/time | §7: giờ DB sau lock, lịch version/Tết, lease+fencing+CAS+backlog recovery | Lịch và vận hành nhiều instance |
| 8. Transition contract | Bảng riêng: actor/guard/posting/business key/audit/notify cho từng command | Review hợp đồng và test từng dòng |
| 9. Màn rủi ro/lỗi | §8: thêm lượt của tôi/appeal, admin manual, lô, UNKNOWN/recovery, TTL/capacity errors | Prototype UI và usability test |

Revision 2 ghi **phương án đề xuất** để phản biện; không thay chữ “cần duyệt” bằng bằng chứng đã implement hoặc tự tick nghiệm thu nghiệp vụ tiền.
