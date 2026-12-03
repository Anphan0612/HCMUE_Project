# Mô hình kế toán sổ cái — đề xuất giữ suất và tiền đến hết khiếu nại

> **PROPOSED — NOT IMPLEMENTED / ĐỀ XUẤT — CHƯA TRIỂN KHAI.**
> Tài liệu phục vụ phản biện tài chính; không khẳng định code, migration hay kiểm thử đã có.
> Không cho phép vận hành tiền thật chỉ dựa trên tài liệu này; vẫn phải vượt Gate B.
> Toàn bộ thiết kế tài chính dưới đây chờ chủ dự án, pháp lý và kế toán phê duyệt; không phải kết luận tuân thủ.

## 1. Phạm vi và quan hệ với yêu cầu

- Nguồn yêu cầu: [PRD](../PRD%20–%20Nền%20tảng%20kết%20nối%20khảo%20sát%20NCKH%20(Khoa%20KHGD).md), FR-20/21/33; tham chiếu [workflow](WORKFLOW_STATE_MACHINE.md).
- FR-20: nhật ký bất biến, mỗi dòng có tham chiếu; sửa sai bằng giao dịch bù, không sửa lịch sử.
- FR-21: chỉ khi duyệt hợp lệ mới đồng thời chốt chi phí P, thưởng R và doanh thu F.
- FR-33: từ chối không tạo thưởng/doanh thu; giữ tiền trong hạn khiếu nại không phải tính phí.
- Đây là **đề xuất kế toán đồng bộ workflow revision 2** và [transition contract](WORKFLOW_TRANSITIONS.md); không thay đổi PRD/code.
- Cụ thể: bỏ cách hiểu «P vẫn giữ nguyên và cộng thêm R chờ duyệt»; giữ cả suất và P cho đến khi từ chối cuối cùng, không cấp vượt target.
- Thu hồi gian lận sau duyệt là chính sách bổ sung cần phê duyệt, không tự suy ra quyền truy thu từ FR-33.

## 2. Đơn vị, ảnh chụp giá và quy ước

- Một sổ có đúng một đồng tiền; tiền là số nguyên đồng `BIGINT`, `P >= R >= 0`, `F = P - R`.
- Snapshot P, R, F và phiên bản báo giá trước HOLD; mỗi attempt tham chiếu snapshot bất biến.
- Hỗ trợ `F = 0` khi `P = R`; không có quy tắc ngầm làm tròn 1.000đ hay nâng phí để tránh F bằng 0.
- Không phụ thu ngầm. Phí ngân hàng/cổng thanh toán phải công bố, hạch toán riêng; không âm thầm giảm R hay tăng P.
- Kiểm tra tràn cả phép nhân số mẫu × P, cộng tổng, trừ và chuyển kiểu; trung gian dùng miền số rộng có kiểm tra.
- Dr = Nợ, Cr = Có; mũi tên chuyển bucket nợ phải trả nghĩa là **Dr nguồn, Cr đích**.
- Dòng có số tiền dương; dòng giá trị 0 được bỏ qua. Mọi journal cân bằng trong cùng sổ/đồng tiền.
- Quy ước trạng thái cho workflow đích: `SUR_` khảo sát, `ATT_` lượt thử, `SUB_` phản hồi, `WD_` rút tiền, `REC_` recovery case; nhãn START/SUBMIT/APPROVE trong ví dụ là sự kiện, không phải tên trạng thái dùng chung.
- Một participation chuẩn duy nhất theo `(survey_id, student_id)`; retry là child attempt mới, chỉ sau `ATT_EXPIRED`/`ATT_ABANDONED`, không tạo participation thứ hai. Không retry sau submit/từ chối cuối; sau `ATT_CODE_LOCKED`/`ATT_CANCELLED` chỉ phục hồi quyền bằng ngoại lệ admin A09 có case/grant/audit, không reset lịch sử.

## 3. Hệ thống tài khoản đề xuất

| Tài khoản | Loại / dư chuẩn | Nội dung và chiều chi tiết |
|---|---|---|
| `bank_cash` | ASSET / Dr | Tiền thật đã có chứng từ; tách tiểu khoản settlement và risk |
| `creator_available` | LIABILITY / Cr | Nghĩa vụ ví khả dụng với từng người đăng |
| `survey_free` | LIABILITY / Cr | Ngân sách từng khảo sát chưa gán cho attempt |
| `attempt_reserved` | LIABILITY / Cr | P của attempt đang `ATT_STARTED`, chưa nộp |
| `student_pending` | LIABILITY / Cr | R chờ duyệt theo SV/attempt; không được rút |
| `deferred_fee` | LIABILITY / Cr | F chưa được hưởng theo attempt; chưa phải doanh thu |
| `rejection_reserve` | LIABILITY / Cr | P bị từ chối nhưng còn hạn/quá trình khiếu nại |
| `student_available` | LIABILITY / Cr | Thưởng đã duyệt, được yêu cầu rút |
| `student_withdrawing` | LIABILITY / Cr | Tiền đã giữ cho withdrawal, gồm UNKNOWN |
| `student_frozen` | LIABILITY / Cr | Tiền chưa chi đang phong tỏa theo recovery case |
| `platform_revenue` | EQUITY/REVENUE / Cr | F đã được hưởng, có thể ghi giảm bằng bút toán bù |
| `platform_risk_capital` | EQUITY / Cr | Vốn thật nền tảng cấp cho quỹ rủi ro, không phải doanh thu |
| `unfunded_reimbursement_payable` | LIABILITY / Cr | Nghĩa vụ hoàn trả đã phát sinh, **NONSPENDABLE**, ngoài mọi bucket ví; theo creator/case |
| `recovery_expense` | EXPENSE / Dr | Chi phí nghĩa vụ/bù tổn thất; ghi nhận pháp lý không chờ tiền, chỉ cấp ví khi có nguồn |

- `bank_cash_settlement` và `bank_cash_risk` là hai tiểu khoản **loại trừ nhau** của `bank_cash`, không cộng thêm tài sản lần hai.
- `student_frozen` vẫn là nghĩa vụ với SV, không phải doanh thu hay quỹ rủi ro của nền tảng.
- Các chiều sổ, chủ ví, survey, attempt, withdrawal, recovery case phải truy vết được; không bù trừ chéo chủ sở hữu.

## 4. Mẫu bút toán cân bằng

Mỗi hàng là **một giao dịch nguyên tử** cùng chuyển trạng thái; X/H/W là số nguyên không âm đã kiểm tra nguồn.

| Sự kiện | Dr | Cr | Điều kiện / kết quả |
|---|---|---|---|
| Nạp tiền thật X | `bank_cash_settlement` X | `creator_available` X | Chứng từ ngân hàng/provider đã xác minh, không chỉ ảnh client |
| HOLD ngân sách H | `creator_available` H | `survey_free` H | Ví đủ H; khảo sát được duyệt; không đổi tiền ngân hàng |
| START | `survey_free` P | `attempt_reserved` P | Đồng thời giữ suất; ngân sách tự do đủ P |
| `ATT_EXPIRED` / `ATT_ABANDONED` / `ATT_CODE_LOCKED` / `ATT_CANCELLED` | `attempt_reserved` P | `survey_free` P | Chưa submit; giải phóng tiền và suất đúng một lần |
| SUBMIT / MANUAL_REVIEW | `attempt_reserved` P | `student_pending` R + `deferred_fee` F | R + F = P; pending thay thế hold, không cộng thêm |
| APPROVE / AUTO_APPROVE | `student_pending` R + `deferred_fee` F | `student_available` R + `platform_revenue` F | Cùng transaction chốt FR-21 |
| REJECT → `SUB_REJECTED` | `student_pending` R + `deferred_fee` F | `rejection_reserve` P | Xóa thưởng chờ/doanh thu hoãn; giữ nguyên cả suất và P |
| Giữ nguyên từ chối / hết hạn → `SUB_REJECTED_FINAL` | `rejection_reserve` P | `survey_free` P | Không còn tranh chấp; giải phóng suất và P đúng một lần |
| Đảo từ chối → `SUB_APPROVED` | `rejection_reserve` P | `student_available` R + `platform_revenue` F | Dùng chính suất đã giữ; không cần suất mới hay tiền free |
| CLOSE hoàn dư H | `survey_free` H | `creator_available` H | Chỉ sau điều kiện đóng ở §5; H bằng toàn bộ free còn lại |
| Yêu cầu rút W | `student_available` W | `student_withdrawing` W | Đủ khả dụng, đạt ngưỡng rút và quy tắc cutoff |
| Rút PAID W | `student_withdrawing` W | `bank_cash_settlement` W | Xác nhận chi thật, tham chiếu provider duy nhất |
| Hủy / REJECTED trước gửi / FAILED chắc chắn W | `student_withdrawing` W | `student_available` W (hoặc `student_frozen` nếu allocation recovery hold hợp lệ) | Chứng minh chưa chi; không áp dụng cho UNKNOWN |

- BATCHED/PROCESSING/UNKNOWN không tự phát sinh tiền hay hoàn tiền; UNKNOWN giữ nguyên nghĩa vụ đang rút.
- Sai mã khi còn lượt thử/TTL không giải phóng tiền hay suất; khóa mã cuối cùng dùng mẫu `ATT_CODE_LOCKED`, một lần.
- Chuyển `SUB_REJECTED` → `SUB_DISPUTED` không có bút toán; giữ nguyên suất và `rejection_reserve` P.
- Lặp webhook/job trả lại kết quả cũ; không tạo journal mới cho cùng sự kiện nghiệp vụ.

## 5. Capacity bảo thủ: giữ cả suất và P đến quyết định cuối

- `SUB_REJECTED` trong hạn khiếu nại giữ **cả suất lẫn P** trong `rejection_reserve`, kể cả chưa có đơn; `SUB_DISPUTED` tiếp tục giữ cả hai đến quyết định cuối.
- Admission phải thỏa **cả hai**: `occupied < target` và `survey_free >= P`, dưới khóa/conditional update nguyên tử; chỉ khi `SUR_ACTIVE` và chưa đến deadline.
- `occupied = target` chỉ chặn START, **không tự chuyển CLOSING**: khảo sát vẫn `SUR_ACTIVE`. Tự `SUR_CLOSING` khi số participation từng `SUB_APPROVED`/`SUB_AUTO_APPROVED` đạt target, hoặc đến deadline; cũng chuyển khi đóng tường minh/admin cancel.
- Số đã duyệt lịch sử đếm mỗi participation một lần, gồm đảo từ chối và phản hồi sau đó bị revocation; không giảm sau gian lận. Rejection final cho phép cấp thay thế nếu vẫn ACTIVE, còn hạn và đủ free.
- `occupied` = số participation giữ suất: `ATT_STARTED` + `SUB_PENDING_REVIEW`/`SUB_MANUAL_REVIEW` + `SUB_REJECTED` trong hạn/đang chờ chốt cuối + `SUB_DISPUTED` + `SUB_APPROVED`/`SUB_AUTO_APPROVED`.
- Participation đã duyệt có recovery/revocation frozen hoặc confirmed vẫn tính trong nhóm đã duyệt, **đúng một lần**; gian lận sau duyệt không tái chế suất.
- Đảo từ chối dùng chính suất đang giữ, không tăng `occupied`; luôn bảo đảm `occupied <= target`, không có ngoại lệ vượt target.
- Chỉ `SUB_REJECTED_FINAL` mới giải phóng suất và chuyển P về free cùng transaction, đúng một lần; hết hạn đồng hồ chưa được job chốt không tự giải phóng.
- `ATT_EXPIRED`/`ATT_ABANDONED`/`ATT_CODE_LOCKED` giải phóng suất chưa submit và P một lần; retry hợp lệ phải xin lại suất và P dưới cùng điều kiện admission.
- `SUR_CLOSING` ngừng START/retry mới, vẫn xử lý nghĩa vụ; suất/tiền được giải phóng không làm khảo sát ACTIVE trở lại. `SUR_CLOSED` không mở lại.
- Chỉ `SUR_CLOSED` khi mọi attempt đã kết thúc; không còn pending/manual review, frozen liên quan, tranh chấp/recovery đang mở.
- Cũng không còn rejected đủ điều kiện khiếu nại trong hạn hay chưa chốt cuối; `rejection_reserve` phải bằng 0. Suất của phản hồi đã duyệt không cần giải phóng để đóng.
- Các khoản thưởng đã chốt trong available/withdrawing vẫn là nghĩa vụ ví, không bị hoàn theo khảo sát.
- Khi đủ điều kiện, chỉ chuyển **số dư thực `survey_free`** về creator; không lấy tổng hold trừ pending lần nữa.
- Hạn nộp khiếu nại đề xuất 3 ngày làm việc từ thông báo từ chối; PRD FR-34 quy định SLA xử lý 3 ngày làm việc, không đồng nhất hai mốc.
- Cần chốt lịch làm việc, múi giờ và thời điểm thông báo; xử lý race deadline/khiếu nại bằng thời gian server và cùng khóa.

## 6. Recovery tuần tự, nghĩa vụ thiếu nguồn và chống hoàn trùng

- Mỗi submission có tối đa **một** case hoạt động thuộc `REC_OPEN`/`REC_FROZEN`/`REC_CONFIRMED`/`REC_PARTIAL`; serialize bằng khóa submission, mọi bằng chứng/incident mới nối vào case đó.
- CLEAR khi chưa xác nhận gian lận: trả toàn bộ frozen bằng Dr `student_frozen` / Cr `student_available`, chuyển `REC_CLEARED`, đánh giá trở lại `VALID`. Chỉ sau CLEARED và có incident mới mới được mở case mới.
- Sau CONFIRMED, đánh giá là `REVOKED` vĩnh viễn trong mô hình này; kể cả `REC_RESOLVED` cũng không tạo claim/case mới, bằng chứng bổ sung nối root case. Mọi case nối tiếp dùng chung hạn mức gốc của submission.
- REC và đánh giá VALID/REVOKED độc lập với lịch sử `SUB_APPROVED`/`SUB_AUTO_APPROVED`, settlement và `WD_PAID`; không viết lại lịch sử, không tái chế suất.
- Chỉ phong tỏa tiền chưa rút hợp lệ thuộc vụ việc: Dr `student_available` x / Cr `student_frozen` x; không âm ví, không lấy thưởng không liên quan, không đảo PAID.
- PROCESSING/UNKNOWN không bị thu hồi mù; chỉ sau chứng minh chưa chi và hủy hợp lệ mới trả available rồi xét phong tỏa.
- CONFIRMED/PARTIAL được **lặp nhiều tranche** thu hồi hợp lệ hoặc hỗ trợ có nguồn đến khi giải quyết; không coi tranche đầu là đóng case.
- Theo dõi cộng dồn toàn submission: thưởng thu `rΣ <= R`, phí đảo `fΣ <= F`, tiền đã cấp creator `B`, payable còn nợ `Q`, hỗ trợ đã cấp và phần sau đó thu về nền tảng; `B + Q <= P`.
- Mỗi tranche khóa hạn mức còn lại theo thành phần R/F, allocation frozen và idempotency key; tiền thu hồi thay thế hỗ trợ cũ không được tính thêm vào B. Không gán cùng tiền/claim cho hai tranche/case.
- **Trước ghi nhận payable**, serialize thu phần sẵn có: Dr `student_frozen` r / Cr `creator_available` r; Dr `platform_revenue` f / Cr `creator_available` f. B tăng r+f; r chỉ từ frozen hợp lệ, f chỉ từ phí gốc còn được đảo và headroom thật.
- Phần còn lại U=P−B (hoặc phần nghĩa vụ pháp lý thực tế thấp hơn, đã xác định) không tự thành ví. Hỗ trợ tùy nghi chưa duyệt chỉ ngoại bảng; không trì hoãn nghĩa vụ bắt buộc bằng nhãn «chưa duyệt».
- **Nghĩa vụ hợp đồng/pháp luật đã phát sinh:** ngay sau thu hồi sẵn có trong chuỗi tuần tự, Dr `recovery_expense` U / Cr `unfunded_reimbursement_payable` U, dù không còn tiền; không chờ duyệt hỗ trợ/hai chữ ký giải ngân hay khả năng thu hồi tương lai. Q tăng U; không tăng B, không chi cash; công khai thiếu phủ và mở incident.
- Payable là khoản phải trả thật nhưng NONSPENDABLE: không rút/HOLD/START, không hiển thị thành creator_available, không phải overdraft ví. Không ghi expense lần hai khi cấp tiền sau.
- Cấp nguồn q<=Q: hai người độc lập ký duyệt giải ngân, risk chưa cam kết đủ q; nguyên tử Dr `bank_cash_settlement` q / Cr `bank_cash_risk` q và Dr `unfunded_reimbursement_payable` q / Cr `creator_available` q. Q giảm q, B tăng q, **expense không đổi**.
- Hỗ trợ tùy nghi h chưa từng ghi payable chỉ khi hai người duyệt và đủ risk: cùng chuyển cash risk→settlement, Dr `recovery_expense` h / Cr `creator_available` h; B tăng h, không tạo thêm claim cho cùng h.
- **Thu muộn sau payable/hỗ trợ:** đặt `T<=P` là giới hạn claim hợp lệ đã được xác định trong case (không tự hứa bù T), `C=max(0,T−B−Q)` là phần claim gốc chưa trả/chưa nằm trong payable. Khóa đồng thời nguồn r/F và phân bổ z=x+y theo thứ tự: (1) `a=min(z,Q)` thanh toán payable; (2) `b=min(z−a,C)` trả phần claim còn thiếu; (3) `c` từ phần còn lại, không vượt hỗ trợ nền tảng đã cấp mà chưa thu bù. Chỉ thu tổng `a+b+c` hợp pháp; phần frozen dư phải trả SV, không ghi doanh thu mới.
- Phần a: Dr `student_frozen` hoặc `platform_revenue` / Cr `recovery_expense` a, đồng thời Dr `unfunded_reimbursement_payable` a / Cr `creator_available` a; Q giảm a, B tăng a. Phần b: Dr nguồn tương ứng / Cr `creator_available` b; B tăng b, **không** offset expense chưa từng ghi. Phần c: Dr nguồn / Cr `recovery_expense` c, không tăng B. Chia nguồn x/y rõ theo allocation, rΣ<=R/fΣ<=F, tổng B+Q<=T<=P.
- Thu thưởng giải phóng cash bảo đảm từ frozen; thu phí phải có headroom settlement cho phần cấp ví. Phần c có thể chuyển settlement→risk (Dr risk / Cr settlement) trong giới hạn cash thật được giải phóng, không lấy tiền bảo đảm ví khác. Offset expense chỉ cho a+c và không vượt chi phí đã ghi theo claim/thành phần; hỗ trợ đã thu bù không được bù lần hai.
- Ví dụ hỗ trợ tùy nghi một phần: P=50.000/R=30.000/F=20.000, đã hoàn phí 20.000 + hỗ trợ 10.000 nên B=30.000/Q=0/expense=10.000. Khi thu hợp lệ R=30.000: b=20.000 trả claim còn thiếu, c=10.000 thu bù hỗ trợ; kết quả B=50.000/Q=0/expense=0, không credit owner 60.000 hoặc offset expense âm. Nghĩa vụ mới chỉ ghi phần gia tăng chưa được B hoặc Q bao phủ, không ghi lại toàn P.
- **Thu muộn sau REC_RESOLVED:** chỉ command U18 trên cùng root case, không mở case/claim mới; Q=0 và B=T nên a=b=0, chỉ c trong cap hỗ trợ chưa thu bù. Chỉ thu nguồn gốc còn quyền thu và đã xác nhận chưa chi; UNKNOWN vẫn bị cấm. Nếu UNKNOWN→FAILED làm tiền nguồn trở lại, W08 và U18 có thể xử lý cùng transaction dưới khóa/permission hợp lệ, không lấy tiền unrelated hoặc để có khoảng đua rút lần nữa. Không để allocation frozen chưa xử lý sau command; REC_RESOLVED và lịch sử PAID không bị viết lại.
- Mọi allocation frozen phải được xử lý hết: thu số hợp pháp còn trong cap, phần dư/minh oan trả Dr frozen / Cr available; không để tiền treo hay tự lấy phần thừa để đóng thiếu hụt.
- Chỉ `REC_RESOLVED` khi nghĩa vụ/claim được giải quyết đầy đủ, Q=0, không còn allocation frozen hay tranh chấp; thiếu nguồn giữ PARTIAL/CONFIRMED và incident, không giả báo đã hoàn đủ.
- Thiếu risk không chặn ghi nhận pháp lý nhưng chặn cấp ví không có nguồn; chặn ra mắt tiền thật khi chưa có phương án vốn cho nghĩa vụ bắt buộc. Case sau `SUR_CLOSED` xử lý ngoài survey, không mở lại hay ghi `survey_free`.

## 7. Nguồn quỹ rủi ro và chống đếm tiền hai lần

- Cấp vốn ngoài H có chứng từ: Dr `bank_cash_risk` H / Cr `platform_risk_capital` H; đây không phải nạp ví creator.
- Trích tiền nền tảng sẵn có sang risk: Dr `bank_cash_risk` H / Cr `bank_cash_settlement` H, chỉ từ tiền tự do sau bảo đảm ví và nghĩa vụ/cam kết khác; không rút nguồn khỏi payable đang thiếu phủ.
- Việc trích quỹ không tạo thêm revenue/capital; sổ hạn mức risk phải dành riêng tiền đã cam kết cho các case khác.
- Không đồng thời tính một đồng vào phí f có thể hoàn, quỹ risk khả dụng và tiền bảo đảm số dư người dùng.
- `platform_revenue` là kết quả ghi nhận kế toán, **không phải** số dư ngân hàng hay bằng chứng quỹ còn tiền.
- Đặt `W` = tổng chín bucket liability ví từ creator_available đến student_frozen, `Q` = payable NONSPENDABLE; tổng liability `L=W+Q`. Điều kiện bảo đảm vận hành ví là `settlement >= W`, **không tuyên bố settlement >= L** khi có payable thiếu nguồn.
- Báo cáo riêng W, Q, cash settlement/risk và cam kết risk; `risk_for_L` là cash risk còn dùng được cho L (loại tiền đã dành cho cam kết ngoài L). `wallet_deficit=max(0,W−settlement)`, `coverage_deficit=max(0,L−(settlement+risk_for_L))`; mỗi đồng chỉ bảo đảm một nghĩa vụ, risk không che thiếu ví.
- Q phải được công khai dù coverage_deficit=0 nhờ risk chưa giải ngân; thiếu phủ >0 là incident thực, không giả làm invariant đạt. Headroom chi phí/hoàn phí là tiền settlement tự do sau W và mọi phân bổ/cam kết khác; không chi tiền đã dành cho payable.
- Hoàn phí f cần nguồn tự do >= f; cấp ví từ payable/hỗ trợ cần risk chưa cam kết đủ và chuyển cash thật. Ghi nhận payable không cần cash và không làm tăng headroom.
- Phí nhà cung cấp/chi phí vận hành cần tài khoản chi phí riêng và nguồn nền tảng; không tiêu vào cash bảo đảm liability.

## 8. Bất biến và đối soát bắt buộc

1. Mỗi journal: **Σ(Dr − Cr) = 0**; không dùng «tổng số dư không dấu = 0» để kiểm tra double-entry.
2. Tổng toàn sổ: tài sản = nợ phải trả + vốn/doanh thu ròng − chi phí; số dư đầu kỳ cũng phải có journal cân bằng.
3. Cash và mọi liability không âm; ví không overdraft, cấp ví phải có nguồn. Nghĩa vụ pháp lý vẫn ghi đủ Q khi thiếu vốn; equity có thể âm và coverage_deficit phải báo thật, không phải tiền được phép chi.
4. Với nghĩa vụ attempt/submission chưa chốt còn mở: đúng một dạng P ở reserved, hoặc R pending + F deferred, hoặc P rejection reserve; không áp dụng cho attempt đã hết hạn/hủy/khóa mã hay từ chối cuối.
5. Pending R **nằm trong P**, không cộng P + R thành nghĩa vụ; deferred fee chưa phải phần sở hữu nền tảng.
6. Mọi giảm liability do payout phải có giảm cash tương ứng; HOLD/START/SUBMIT không đổi cash.
7. Số dư là projection của journal append-only; đối chiếu được theo chủ ví/attempt/survey và tổng kiểm soát.
8. Khóa nguồn tiền, kiểm số dư, suất, phiên bản trạng thái, ghi journal và outbox trong cùng transaction dự kiến.
9. Idempotency gồm sổ + sự kiện + đối tượng + phiên bản; competing approve/reject/deadline chỉ một bên thắng; `occupied <= target`, mỗi participation chiếm tối đa một suất kể cả có nhiều child attempt/recovery case.
10. Đối soát ngân hàng/provider độc lập với sổ; chênh lệch mở incident, không tự nạp cân bằng hay sửa journal cũ.

## 9. Ví dụ số và ca kiểm thử thiết kế (chưa thực thi)

Các ví dụ độc lập, đồng VND; `L` = tổng liability, `E` = vốn + doanh thu − chi phí, `A` = tổng cash.

### A. Duyệt hợp lệ, rút tiền và đóng

- Nạp 50.000; HOLD 50.000; target 1, P=50.000, R=30.000, F=20.000.
- START: free=0, reserved=50.000; A=L=50.000, E=0.
- SUBMIT: reserved=0, pending=30.000, deferred=20.000; **L=50.000, không phải 80.000**.
- APPROVE: pending=deferred=0, available=30.000, revenue=20.000; A=50.000=L 30.000+E 20.000.
- REQUEST 30.000 rồi PAID: withdrawing về 0, A=20.000, L=0, E=20.000; chứng từ chi duy nhất.
- CLOSED chỉ hoàn free=0; không hoàn lại 50.000 đã chốt. Rút lặp không được giảm cash lần hai.

### B. Từ chối giữ cả suất và P; đảo quyết định không vượt target

- `SUR_ACTIVE`, deadline còn tương lai; nạp/HOLD 20.000, target 2, P=10.000/R=6.000/F=4.000; hai participation đều SUBMIT rồi REJECT, còn hạn khiếu nại.
- Free=0, rejection reserve=20.000, pending=deferred=0; occupied=2, còn 0 suất; START thất bại, nhưng số duyệt lịch sử=0 nên khảo sát **vẫn ACTIVE**, không tự CLOSING.
- Dù owner nạp thêm 10.000 vào ví (biến thể độc lập), START vẫn thất bại vì hết suất; nạp ví không tự tăng target hay chuyển thêm HOLD. Muốn tăng target cần command gia hạn/tăng mẫu S11 với báo giá và HOLD tương ứng, không phải tái dùng P trong rejection reserve.
- Ở kịch bản gốc, lượt 1 → `SUB_REJECTED_FINAL`: reserve còn 10.000, free=10.000, occupied=1, còn 1 suất; không ghi revenue/thưởng.
- Lượt 2 → `SUB_DISPUTED` rồi `SUB_APPROVED`: reserve=0, available=6.000, revenue=4.000; occupied vẫn 1, A=20.000=L 16.000+E 4.000.
- Tùy chọn cấp suất thay thế sau khi lượt 1 chốt cuối nếu vẫn ACTIVE/còn hạn/free đủ: occupied tăng tối đa 2, đảo lượt 2 không tăng thêm. Chỉ khi phản hồi thay thế cũng được duyệt, số duyệt lịch sử đạt 2 mới tự CLOSING; nếu đã CLOSING vì đóng/deadline/admin cancel thì không cấp thay thế.
- Nếu chuyển `SUR_CLOSING` thay vì cấp lượt mới, hoàn free=10.000 khi đủ điều kiện đóng; nếu lượt 2 cũng chốt từ chối cuối, hoàn 20.000, revenue=0.
- Thử đóng trước hạn khi chưa có đơn vẫn thất bại; deadline tranh chấp với dispute chỉ một bên thắng; lặp chốt cuối không hoàn tiền/suất hai lần.

### C. Nghĩa vụ thiếu nguồn, cấp tiền sau và thu hồi nhiều đợt

- Sau APPROVE P=50.000/R=30.000/F=20.000, SV đã PAID 30.000: settlement=20.000, risk=0, L=0, E=20.000.
- Thu sẵn có r=0, f=20.000: Dr revenue / Cr creator 20.000; B=W=20.000. Nghĩa vụ hoàn đủ P đã phát sinh: Dr expense / Cr payable 30.000.
- A=20.000, L=W20.000+Q30.000=50.000, E=−30.000; **A=L+E**, wallet_deficit=0 nhưng coverage_deficit=30.000: incident, creator chỉ tiêu được 20.000.
- Cấp vốn risk thật 30.000: Dr risk / Cr capital; rồi chuyển risk→settlement 10.000 và Dr payable / Cr creator 10.000. B=W=30.000, Q=20.000, expense vẫn 30.000, settlement=30.000/risk=20.000.
- Chuyển thêm 20.000 và Dr payable / Cr creator 20.000: B=W=50.000, Q=0, settlement=50.000/risk=0, expense vẫn 30.000; không ghi expense hay bồi hoàn lần hai.
- Nhánh độc lập, xét riêng thưởng này: 24.000 đã PAID trong yêu cầu rút tổng hợp đủ ngưỡng, frozen=6.000; sau hoàn phí 20.000 và ghi nghĩa vụ 30.000 thì A=26.000, W=26.000, Q=30.000, E=−30.000. Thu hợp pháp 6.000: Dr frozen / Cr expense 6.000 và Dr payable / Cr creator 6.000; Q=24.000, B=26.000, W=26.000, E=−24.000; A 26.000=L 50.000+E (−24.000). Không giả đảo tiền đã PAID.
- Tương tự, phí y chưa đảo trước đó: Dr revenue / Cr expense y và Dr payable / Cr creator y, chỉ khi có headroom thật; fΣ không vượt F. Sau Q=0, thu muộn chỉ bù expense/hỗ trợ nền tảng, không tăng B vượt 50.000.
- Không có nghĩa vụ bắt buộc và chưa duyệt hỗ trợ: phần thiếu chỉ là đề nghị ngoại bảng; không ghi expense/payable bắt buộc giả. Nếu SV chưa rút và thu đủ r=30.000, f=20.000 trước ghi nhận nghĩa vụ còn thiếu thì B=50.000, Q=0, expense=0.

### D. Biên, đồng thời và cách ly sổ

- P=R=6.001 cho F=0: SUBMIT pending=6.001/deferred=0, APPROVE available=6.001/revenue=0; không làm tròn 1.000đ. P=R=0 không sinh dòng tiền nhưng vẫn áp dụng quyền/suất; P<R, số âm hoặc overflow bị từ chối.
- Hai START tranh P cuối hoặc suất cuối: tối đa một thành công; kiểm cả hai điều kiện, không chỉ tiền hoặc capacity.
- Retry sau EXPIRED/ABANDONED tạo child attempt dưới cùng unique participation và xin lại suất/P; sau submission không được retry, sau CODE_LOCKED/CANCELLED chỉ qua ngoại lệ A09 có audit. Recovery frozen/confirmed không giảm occupied; `SUR_CLOSING` không nhận START dù có suất/free mới.
- SUBMIT/APPROVE/REJECT/webhook lặp không đổi tổng; UNKNOWN không hoàn sớm; PAID không bị đảo thành FAILED bởi webhook cũ.
- Hai incident đồng thời chỉ tạo một active case; CLEAR trả hết frozen/VALID, incident mới sau CLEARED mới có case mới. Sau CONFIRMED/RESOLVED mọi bằng chứng nối root, không reset cap R/F/P.
- Recovery nhiều tranche giữ rΣ<=R, fΣ<=F, B+Q<=P; thu muộn sau tài trợ không credit creator lần hai; thu/hoàn hết allocation frozen trước RESOLVED. Lỗi giữa các dòng rollback toàn journal.
- Sổ `SIMULATED` tách hoàn toàn khỏi `REAL` bằng book/account/reference; mock cash chỉ tồn tại trong sổ giả.
- Không chuyển số dư, journal, quyền rút hay chứng từ giả sang REAL; không ghi real bank cash khi thiếu chứng từ tiền thật.

## 10. Điểm cần phê duyệt trước triển khai

Chủ dự án, pháp lý và kế toán cần duyệt: giữ suất/P đến `SUB_REJECTED_FINAL`, ACTIVE khi chỉ đầy occupied, điều kiện CLOSING theo duyệt lịch sử; hạn khiếu nại, retry, quyền thu hồi, case tuần tự và cap tích lũy.
Chốt căn cứ/thời điểm/giá trị nghĩa vụ bắt buộc, payable NONSPENDABLE, trình bày thiếu phủ/âm vốn, bù chi phí khi thu muộn, nguồn vốn và hai chữ ký giải ngân; không tự coi thiếu tiền là được hoãn ghi nợ.
Cần kế toán/pháp lý duyệt cách trình bày tài khoản, chứng từ và bảo đảm tiền khách; chưa có kết luận tuân thủ hay kiểm thử đã đạt.
