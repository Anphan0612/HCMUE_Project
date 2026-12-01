# Hợp đồng chuyển trạng thái đề xuất — S1-03 revision 2

> **Chưa triển khai/chưa được duyệt.** Đây là bảng kiểm để thiết kế API, migration và test S4/S5 sau khi được duyệt, không phải mô tả endpoint hiện tại. Đọc cùng [workflow](WORKFLOW_STATE_MACHINE.md) và [ledger](LEDGER_ACCOUNTING_MODEL.md). Guard ở đây là bổ sung, không bỏ qua guard chung.

## 1. Contract chung cho mọi command

- Actor: **SV** = principal đã xác thực và đúng chủ participation/wallet; **Owner** = chủ survey/nhóm; **Admin độc lập** = có quyền, MFA và không liên quan tới người hưởng lợi/owner/case; **Checker** khác Maker của lô. Job không được mượn quyền một admin để vượt guard.
- Khóa theo thứ tự workflow §7, lấy `op_now` từ DB sau khóa, kiểm state/version, principal/account status, risk hold, nguồn tiền và deadline trong transaction. Cho phép review nghĩa vụ cũ bằng reviewer độc lập dù owner bị khóa; không cấp thêm quyền tài chính cho owner/SV bị khóa.
- Journal, state, counters/suất, idempotency result, audit và notification-outbox commit cùng nhau; side effects ra ngoài chỉ sau commit. Mọi journal phải có `book_id`/currency và dòng cân bằng. Thiếu nguồn thì không cấp ví/chi tiền hoặc chuyển state báo đã thanh toán. **Ngoại lệ bắt buộc:** ghi nhận nghĩa vụ pháp lý NONSPENDABLE/payable phải thực hiện dù thiếu cash, cân bằng expense/payable và báo deficit; không được nhầm với ghi có ví được rút.
- Client command có `command_id` UUID duy nhất theo actor + action + aggregate, kèm request hash. Cùng key/cùng payload trả kết quả đã commit; cùng key/khác payload trả conflict. Ngoài command key còn có **business key duy nhất** ở cột dưới, để hai command khác key không thực hiện cùng settlement hai lần.
- Audit tối thiểu: event trong bảng, actor/role, aggregate + before/after/version, op_now, reason/reference, command/business/correlation IDs; không ghi raw OTP/mã hoàn thành/PII ngân hàng. Audit thất bại thì command tài chính fail closed. Command bị từ chối có security audit riêng, không giả là chuyển trạng thái thành công.
- Notification: `O` Owner, `S` SV, `A` Admin vận hành, `M/C` Maker/Checker. Tạo outbox trong cùng transaction, gửi at-least-once và dedup theo event/recipient/channel; thông báo không phải credential hoặc bằng chứng chi tiền.
- Không có chuyển trạng thái ngoài các hàng dưới. State terminal không được PATCH trực tiếp; sửa sai bằng command recovery/bù có liên kết journal gốc.

## 2. Ký hiệu posting (đều trong cùng transaction)

`→` giữa các tài khoản liability là **Dr nguồn / Cr đích**; P/R/F theo snapshot, X là tiền yêu cầu đã validate.

| Mã | Posting |
|---|---|
| J0 | Không có bút toán, không tự sinh tiền |
| JH(H) | creator_available → survey_free: H |
| JS | survey_free → attempt_reserved: P |
| JL | attempt_reserved → survey_free: P |
| JP | Dr attempt_reserved P; Cr student_pending R + deferred_fee F |
| JA | Dr student_pending R + deferred_fee F; Cr student_available R + platform_revenue F |
| JR | Dr student_pending R + deferred_fee F; Cr rejection_reserve P |
| JF | rejection_reserve → survey_free: P |
| JD | Dr rejection_reserve P; Cr student_available R + platform_revenue F |
| JC | survey_free → creator_available: toàn bộ free thực sau guard close |
| JW | student_available → student_withdrawing: X |
| JX | student_withdrawing → student_available: X; nếu có recovery hold hợp lệ thì → student_frozen theo phân bổ đã duyệt |
| JPAID | Dr student_withdrawing X; Cr bank_cash_settlement X (chỉ REAL khi có chứng từ thật) |
| JFREEZE | student_available → student_frozen: phần thưởng gốc chưa chi, không lấy tiền unrelated |
| JUNFREEZE | student_frozen → student_available: phần đã giữ trong case |
| JREC | Bút toán thu/hoàn/bù/payable theo ledger §6; ghi nghĩa vụ NONSPENDABLE không cần cash, nhưng cấp ví/chi trả cần nguồn r/F/risk, không ghi có ví vô điều kiện |

## 3. Survey commands

| ID | From → To / command | Actor | Guard bổ sung | Posting | Business key | Audit / notify |
|---|---|---|---|---|---|---|
| S01 | mới → SUR_DRAFT | Owner | Hồ sơ/quyền đăng hợp lệ; server gán owner | J0 | owner/create-command | survey.created / O |
| S02 | DRAFT → PENDING_APPROVAL | Owner | FR-02 đủ; đồng ý quote snapshot P/R/F/target/deadline | J0 | survey/submit/version | survey.requested / O,A |
| S03 | PENDING_APPROVAL → ACTIVE | Admin độc lập | Chưa hết deadline, duyệt form/consent/price; HOLD đủ target*P | JH | survey/initial-hold | survey.approved / O |
| S04 | PENDING_APPROVAL → giữ nguyên (HOLD lỗi) | Admin độc lập | Thiếu ngân sách hoặc transaction lỗi | Không journal; rollback | command/result; retry có command mới | survey.approval_failed riêng / O,A |
| S05 | PENDING_APPROVAL → REJECTED | Admin độc lập | Lý do bắt buộc; chưa HOLD | J0 | survey/reject/version | survey.rejected / O |
| S06 | PENDING_APPROVAL → CANCELLED | Owner | Chưa duyệt/giữ tiền | J0 | survey/cancel/version | survey.cancelled / O,A |
| S07 | ACTIVE → PAUSED | Owner | Trước deadline, không override suspension; đồng hồ không dừng | J0 | survey/pause/version | survey.paused / O,S đang làm |
| S08 | PAUSED → ACTIVE | Owner | Trước deadline, không risk hold, còn capacity/free hợp lệ | J0 | survey/resume/version | survey.resumed / O,S đang làm |
| S09 | ACTIVE hoặc PAUSED → SUSPENDED | Admin độc lập hoặc risk worker | Case/reason/policy version; chặn start/submit/auto-approve; không xóa nghĩa vụ | J0 | survey/suspend/case | survey.suspended / O,S liên quan,A |
| S10 | SUSPENDED → PAUSED | Admin độc lập | Mọi hold đã gỡ qua S15, trước deadline; chỉ đổi admission state, không tự ACTIVE | J0 | survey/resume-after-review/version | survey.review_resumed / O,S liên quan |
| S11 | ACTIVE hoặc PAUSED → giữ nguyên / gia hạn | Owner đề nghị + Admin độc lập duyệt | Trước deadline; tăng deadline/target, không đổi terms cũ; giữ thêm delta_target*P; thiếu tiền rollback cả extension | JH(extra_hold), bỏ dòng 0 | survey/extension/new-version | survey.extended / O,S liên quan |
| S12 | ACTIVE hoặc PAUSED hoặc SUSPENDED → CLOSING | Owner (close thường), Job (deadline/đủ từng duyệt), Admin độc lập (hủy) | Không start mới; lưu closure_reason; risk hold tồn tại vẫn còn khi state đổi | J0; hủy attempt chưa nộp dùng A06, không gộp hoàn obligation | survey/begin-close/version | survey.closing / O,S liên quan,A nếu risk |
| S13 | CLOSING → CLOSED | Job hoặc Admin độc lập | Toàn guard workflow §3.1, nhất là rejected trong cửa sổ dù chưa có đơn; mọi ngăn obligations=0 | JC | survey/final-refund | survey.closed / O |
| S14 | ACTIVE/PAUSED/SUSPENDED/CLOSING → giữ state / thêm risk hold | Admin độc lập hoặc risk worker | Case/reason/version; nếu đang ACTIVE/PAUSED cần S09 cùng transaction để SUSPENDED; ở CLOSING không đổi state/không nhận start | J0; không xóa nghĩa vụ | survey/hold/case | survey.hold_placed / O,S liên quan,A |
| S15 | SUSPENDED hoặc CLOSING → giữ state / gỡ risk hold | Admin độc lập | Case đã xử lý, gỡ đúng hold/version, cho phép sau deadline; còn hold khác vẫn chặn tự động; không resume admission | J0 | survey/hold-release/case | survey.hold_released / O,S liên quan,A |

Đầy occupied không tự gọi S12: chỉ chặn start. Điều kiện đủ mẫu tự đóng là số participation từng APPROVED/AUTO_APPROVED đạt target. S10 chỉ là resume sang PAUSED sau khi **mọi hold đã gỡ qua S15**, không thay lệnh gỡ hold độc lập; nếu đã quá deadline dùng S12 sang CLOSING.

Các tên trạng thái rút gọn trong bảng Sxx đều có prefix `SUR_`. REJECTED/CANCELLED/CLOSED terminal không sửa lại; CLOSING không resume/gia hạn kể cả sau khi giải phóng suất. Admin suspend/cancel không tự kết luận/chiếm tiền của SV.

## 4. Participation và attempt commands

| ID | From → To / command | Actor | Guard bổ sung | Posting / suất | Business key | Audit / notify |
|---|---|---|---|---|---|---|
| A01 | chưa có attempt hiệu lực → ATT_STARTED | SV | SUR_ACTIVE, trước deadline, chưa submission, canonical participation, quota/code budget, không owner/nhóm owner, đủ free và capacity | JS, occupied+1 | participation/attempt-sequence + command | attempt.started / S |
| A02 | ATT_STARTED → giữ nguyên / sai mã | SV | Attempt thuộc principal, TTL còn, code version hợp lệ; atomic tăng used+failed; còn budget sau lần sai | J0; không đổi suất | participation/code-check/command | attempt.code_failed (không raw mã) / S |
| A03 | ATT_STARTED → ATT_CODE_LOCKED | SV qua kiểm mã | Lần sai dùng hết budget; tăng counter và participation lock lưu bền dù HTTP lỗi | JL, occupied−1 | attempt/release + code-check/command | participation.code_locked / S,A |
| A04 | ATT_STARTED → ATT_EXPIRED | Job hoặc xử lý inline trước retry | expires_at ≤ op_now, chưa submission; CAS cùng lock submit | JL, occupied−1 | attempt/release | attempt.expired / S |
| A05 | ATT_STARTED → ATT_ABANDONED | SV | Trước TTL, chưa submission; hủy không reset quota/counter | JL, occupied−1 | attempt/release | attempt.abandoned / S |
| A06 | ATT_STARTED → ATT_CANCELLED | Admin độc lập hoặc worker thi hành case | Admin cancel/code-revocation đã được ghi; không dùng để xóa submission | JL, occupied−1 | attempt/release | attempt.cancelled / S,O,A |
| A07 | ATT_STARTED → ATT_SUBMITTED và tạo SUB_PENDING_REVIEW | SV | TTL > op_now, survey ACTIVE/PAUSED/CLOSING thường (không admin/risk hold), mã đúng/version hợp lệ, counter budget còn, elapsed ≥ min_duration_seconds | JP, occupied không đổi | participation/submission + attempt/submit | submission.received / S,O |
| A08 | ATT_STARTED → ATT_SUBMITTED và tạo SUB_MANUAL_REVIEW | SV | Như A07 nhưng elapsed < min_duration_seconds hoặc risk cần manual không cấm nộp | JP, occupied không đổi | participation/submission + attempt/submit | submission.manual_required / S,A |
| A09 | participation khóa → cấp ngoại lệ, chưa tạo attempt | Admin độc lập | Case/lý do/quyền hợp lệ, chưa submission, grant có hạn mức; không sửa attempt lịch sử/counter | J0; grant tăng allowed budget, gỡ khóa có version | participation/grant/case | participation.exception_granted / S,A |

A01 chỉ là start đầu hoặc retry sau EXPIRED/ABANDONED; ngoại lệ sau CODE_LOCKED/CANCELLED cần A09 rõ phạm vi phục hồi quyền. Cùng participation có đúng một submission, không start lại sau REJECTED_FINAL. A07/A08 tăng used (không tăng failed), unique constraint/transaction thất bại phải rollback cả posting/counter. Retry command đã commit không đếm lại. Code version bị revoke/hết TTL không cho đoán mã ngoài ngân sách/khung giờ hợp lệ.

## 5. Submission, appeal, recovery commands

| ID | From → To / command | Actor | Guard bổ sung | Posting / suất | Business key | Audit / notify |
|---|---|---|---|---|---|---|
| U01 | SUB_PENDING_REVIEW → SUB_APPROVED | Owner | Không hold/suspension/conflict, owner chưa bị giới hạn; không manual; R/F còn đúng nguồn | JA, giữ suất | submission/decision/version | submission.approved / S,O |
| U02 | SUB_PENDING_REVIEW → SUB_AUTO_APPROVED | Job | ≥submitted_at+72h giờ lịch; không risk/admin hold/suspension, không override manual | JA, giữ suất | submission/decision/version | submission.auto_approved / S,O |
| U03 | SUB_PENDING_REVIEW → SUB_MANUAL_REVIEW | Admin độc lập hoặc risk worker | Risk/case/reason rõ; ngừng auto-approve; deadline SLA riêng | J0 | submission/manual/case | submission.escalated / S,O,A |
| U04 | SUB_PENDING_REVIEW → SUB_REJECTED | Owner | Có lý do/bằng chứng tối thiểu, không owner-risk restriction; có calendar version để đặt notice/deadline | JR, **giữ suất** | submission/decision/version | submission.rejected / S,O |
| U05 | SUB_MANUAL_REVIEW → SUB_APPROVED | Admin độc lập | Không liên quan tới owner/SV; case đủ điều kiện | JA, giữ suất | submission/decision/version | submission.manual_approved / S,O |
| U06 | SUB_MANUAL_REVIEW → SUB_REJECTED | Admin độc lập | Lý do/bằng chứng, calendar version, độc lập với bên liên quan | JR, giữ suất | submission/decision/version | submission.manual_rejected / S,O |
| U07 | SUB_REJECTED → SUB_DISPUTED | SV | op_now < appeal_deadline_at; chưa quyết định cuối; lưu tối thiểu bằng chứng, decision_due_at theo lịch | J0, giữ reserve/suất | submission/appeal | appeal.opened / S,A |
| U08 | SUB_REJECTED → SUB_REJECTED_FINAL | Job | op_now ≥ appeal_deadline_at; không appeal/hold, lịch/notice hợp lệ | JF, occupied−1 | submission/rejection-release | rejection.finalized / S,O |
| U09 | SUB_DISPUTED → SUB_APPROVED | Admin độc lập | SV thắng, lý do/chứng cứ; reserve còn đủ P; không dựa vào free/ngân sách nền tảng | JD, giữ suất cũ | appeal/final-decision | appeal.overturned / S,O |
| U10 | SUB_DISPUTED → SUB_REJECTED_FINAL | Admin độc lập | Giữ nguyên từ chối có lý do, độc lập reviewer | JF, occupied−1 | appeal/final-decision + submission/rejection-release | appeal.upheld / S,O |
| U11 | approved/autoapproved, VALID → UNDER_REVIEW; tạo REC_OPEN | Admin độc lập | Chưa có case hoạt động; case/evidence mới, nguồn journal/lot; case trước chỉ CLEARED mới cho mở tiếp; submission state không đổi | J0; không trả suất | submission/recovery/incident | recovery.opened / S,O,A |
| U12 | REC_OPEN → REC_FROZEN | Admin độc lập/worker được ủy quyền case | Chỉ phần thưởng gốc chưa chi có thể phân bổ; case không liên quan checker | JFREEZE (có thể 0), không động PROCESSING/UNKNOWN | case/freeze/allocation-version | recovery.frozen / S,A |
| U13 | REC_OPEN hoặc REC_FROZEN → REC_CLEARED; validity → VALID | Admin độc lập | Minh oan, lý do/chứng cứ; case chưa confirm cuối | JUNFREEZE nếu có | case/clear | recovery.cleared / S,O |
| U14 | REC_OPEN hoặc REC_FROZEN → REC_CONFIRMED; validity → REVOKED | Admin độc lập | Kết luận gian lận có căn cứ/quyền theo chính sách đã duyệt; không sửa settlement gốc | JREC phần thu được, không tái chế suất | case/confirm + source-refund component keys | recovery.confirmed / S,O,A |
| U15 | REC_CONFIRMED → REC_PARTIAL hoặc REC_RESOLVED | Admin độc lập/worker case | Đối chiếu tổng thu/bù với P/R/F; khoản thiếu còn thấy rõ; không ghi có giả | JREC nếu có nguồn mới | case/recovery/component/version | recovery.reconciled / S,O,A |
| U16 | REC_PARTIAL → REC_PARTIAL hoặc REC_RESOLVED | Admin độc lập thu hồi; hai người độc lập khi cấp quỹ; worker chỉ thi hành | Cho phép tiếp tục thu frozen/hoàn phí có nguồn hoặc cấp quỹ; settle payable đã nhận, không ghi expense/credit owner lần hai; cap toàn claim, mọi frozen phải thu/trả xong và Q=0 mới resolved | JREC theo ledger §6–7 | case/recovery/component/tranche | recovery.tranche_settled / S,O,A |
| U17 | case hoạt động hoặc root đã CONFIRMED/RESOLVED → giữ state / bổ sung evidence | Admin độc lập | Incident mới gắn root đã có; không tạo active case thứ hai, không reset cap/VALID hay khoản hoàn | J0 | case/incident-reference | recovery.evidence_added / A |
| U18 | REC_RESOLVED → REC_RESOLVED / thu muộn sau đã bù đủ | Admin độc lập, hai người nếu chuyển quỹ | Nguồn thực đã chắc chắn chưa chi, quyền thu còn hiệu lực; cap root R/F/hỗ trợ chưa thu bù; Q=0/B=T nên chỉ thu c bù expense, không thêm credit owner; freeze/thu/trả dư cùng transaction, không chạm UNKNOWN | JREC phần c; có thể phối hợp W08 cùng khóa khi provider FAILED thật | root-case/late-recovery/source-allocation | recovery.late_collected / S,O,A |

Approval cũ vẫn có journal và lịch sử kể cả validity REVOKED. Thu hồi đã PAID không giả làm hoàn từ SV: xử lý thiếu hụt/incident/quỹ có nguồn; không đủ nguồn thì không RESOLVED với nhãn «đã hoàn đủ». SUR_CLOSED không mở lại vì recovery phát sinh sau đó.

## 6. Withdrawal và batch commands

| ID | From → To / command | Actor | Guard bổ sung | Posting | Business key | Audit / notify |
|---|---|---|---|---|---|---|
| W01 | mới → WD_REQUESTED | SV | X≥30.000đ, available đủ, recipient snapshot/version hợp lệ, reauth/cooldown, account/risk/quota | JW | wallet/withdraw-command | withdrawal.requested / S |
| W02 | WD_REQUESTED → WD_CANCELLED | SV | Chưa chốt lô, không send/provider intent; CAS với batch claim | JX | withdrawal/hold-release | withdrawal.cancelled / S |
| W03 | WD_REQUESTED hoặc WD_BATCHED → WD_REJECTED | Admin độc lập/validator trước gửi | Sai recipient/compliance/case có reason, chưa external send intent; row trong lô bị loại rõ ràng | JX | withdrawal/hold-release | withdrawal.rejected / S,M/C |
| W04 | WD_REQUESTED → WD_BATCHED | Maker/Job | Đúng kỳ cutoff; một lô hoạt động/withdrawal; recipient version/quyền/cooldown kiểm lại; snapshot khóa | J0 | withdrawal/batch-assignment + period/book | withdrawal.batched / S,M/C |
| W05 | WD_BATCHED → WD_PROCESSING | Checker độc lập duyệt, worker claim | Khác maker, đúng row đã duyệt; kiểm quyền/hold/recipient lần cuối; lưu provider reference/send intent/outbox trước I/O | J0 | withdrawal/provider-intent | payout.dispatched / S,M/C |
| W06 | WD_PROCESSING → WD_UNKNOWN | Worker | Timeout/crash nghi đã gửi/không có kết quả chắc chắn; không tạo reference mới | J0, giữ hold | withdrawal/unknown/provider-reference | payout.unknown / S,A |
| W07 | WD_PROCESSING hoặc WD_UNKNOWN → WD_PAID | Callback đã xác thực hoặc đối soát độc lập | Chứng từ khớp reference/book/amount/currency/recipient; không chỉ ảnh client | JPAID | withdrawal/final-result + provider-event | payout.paid / S,M/C |
| W08 | WD_PROCESSING hoặc WD_UNKNOWN → WD_FAILED | Callback đã xác thực hoặc đối soát độc lập | Chứng minh chắc chắn **chưa chi** và không có lệnh còn khả năng chi; trạng thái provider cuối cùng | JX | withdrawal/final-result + withdrawal/hold-release | payout.failed / S,M/C |
| W09 | WD_UNKNOWN → WD_UNKNOWN / kiểm tra | Worker hoặc Admin độc lập | Chỉ query/ghi evidence, không POST tạo payout mới; event lặp/khác thứ tự không hạ PAID | J0 | provider-reference/query-event | payout.reconcile_checked / A, S nếu cần |
| W10 | sửa hồ sơ recipient; không sửa WD hiện hữu | SV | Reauth, thông báo, tăng version/cooldown; không mutate snapshot của request/batch/provider-intent | J0 | user/recipient/version | recipient.changed / S,A nếu risk |

Lô không có terminal «tất cả đã trả» nếu còn dòng UNKNOWN/PROCESSING. Trạng thái aggregate được suy từ các row đã duyệt/bị loại/đã trả; một checker không thể ép mọi dòng sang PAID. WD_PROCESSING/UNKNOWN/PAID không có lệnh chỉnh recipient/hủy/hoàn tay. Sự kiện provider mâu thuẫn với trạng thái cuối mở incident; không ghi journal đối nghịch theo callback cuối cùng nhận được.

## 7. Checklist review/test contract (chưa thực thi)

- [ ] Mỗi hàng có test actor/negative ownership/conflict và thiếu audit/source tiền.
- [ ] Hai command khác key tranh cùng business event chỉ một posting; cùng key khác payload bị từ chối.
- [ ] Submit tại TTL, expire/start lại/appeal/finalize/close chạy đồng thời không mất reserve hoặc nộp hai lần.
- [ ] Giữ cả suất/P trong cửa sổ rejected; không appeal vẫn chưa được refund trước hạn.
- [ ] HOLD/extension thiếu tiền giữ nguyên state và nguồn; pause/close không reset đồng hồ hoặc auto-reopen.
- [ ] Maker/checker, recipient version/cooldown, batch reject/send và UNKNOWN/callback/reconcile đua nhau không chi/hoàn kép.
- [ ] Recovery sau PAID/đã CLOSED giữ lịch sử, không âm/ngân sách giả; case thiếu nguồn không được báo hoàn tất.
- [ ] Hai instance, mất lease, crash sau commit/trước thông báo hoặc sau gửi provider được khôi phục đúng business key.

Bảng là **đầu ra thiết kế**, không được tick các mục test bằng việc hoàn thành tài liệu. [Gate/privacy và backlog test](GATES_EXTERNAL_FORM_MONEY.md) bổ sung phạm vi pháp lý/dữ liệu và form ngoài.
