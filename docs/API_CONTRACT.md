# Đặc Tả Hợp Đồng REST API - Sàn Khảo Sát NCKH HCMUE

Tài liệu tương tác trực tiếp qua Swagger UI: `http://localhost:8080/swagger-ui.html`

---

## 1. Authentication (`/api/auth`)

### 1.1 Gửi mã OTP vào Email Outlook
- **Method:** `POST /api/auth/send-otp`
- **Body:**
```json
{
  "email": "49.01.104.056@student.hcmue.edu.vn"
}
```
- **Response 200 OK:**
```json
{
  "success": true,
  "message": "Mã xác thực OTP đã được gửi đến hộp thư Outlook của bạn.",
  "data": "OTP_SENT",
  "errorCode": null,
  "timestamp": "2026-10-22T02:00:00Z"
}
```

### 1.2 Xác thực mã OTP và nhận JWT Token
- **Method:** `POST /api/auth/verify-otp`
- **Body:**
```json
{
  "email": "49.01.104.056@student.hcmue.edu.vn",
  "otpCode": "123456",
  "fullName": "Phan Quốc An"
}
```
- **Response 200 OK:**
```json
{
  "success": true,
  "message": "Xác thực thành công. Chào mừng bạn đến với HCMUE NCKH.",
  "data": {
    "token": "eyJhbGciOiJIUzI1NiJ9...",
    "userId": 1,
    "email": "49.01.104.056@student.hcmue.edu.vn",
    "fullName": "Phan Quốc An",
    "mssv": "49.01.104.056",
    "batch": 49,
    "academicYear": 3,
    "facultyName": "Khoa Khoa học Giáo dục",
    "role": "STUDENT",
    "trustLevel": 2,
    "trustLevelDescription": "Sinh viên chính thức của Khoa"
  }
}
```

---

## 2. Surveys (`/api/surveys`)

### 2.1 Lấy danh sách khảo sát đang mở
- **Method:** `GET /api/surveys`
- **Response 200 OK:**
```json
{
  "success": true,
  "data": [
    {
      "id": 1,
      "title": "Khảo sát thực trạng thích ứng học tập trực tuyến",
      "externalFormUrl": "https://forms.gle/xyz",
      "durationMinutes": 5,
      "targetResponses": 200,
      "currentResponses": 45,
      "pricePerResponse": 5000,
      "rewardPerResponse": 3000,
      "status": "ACTIVE"
    }
  ]
}
```

### 2.2 Tạo khảo sát mới (Tự động tính giá & tạm giữ ngân sách ví)
- **Method:** `POST /api/surveys?creatorId=1`
- **Body:**
```json
{
  "title": "Nghiên cứu về áp lực học tập của sinh viên năm 3",
  "externalFormUrl": "https://forms.gle/abc",
  "durationMinutes": 5,
  "targetResponses": 100,
  "targetFaculty": "Khoa Khoa học Giáo dục",
  "targetBatch": 49,
  "secretCompletionCode": "HCMUE_2026"
}
```

### 2.3 Sinh viên nộp mã xác nhận hoàn thành
- **Method:** `POST /api/surveys/1/submit?studentId=2&completionCode=HCMUE_2026&durationSeconds=180`
- **Response 200 OK:**
```json
{
  "success": true,
  "message": "Chúc mừng bạn đã hoàn thành khảo sát và nhận thưởng thành công!",
  "data": "SUBMISSION_SUCCESS"
}
```

---

## 3. Wallet & Ledger (`/api/wallet`)

### 3.1 Xem số dư ví và lịch sử giao dịch
- **Method:** `GET /api/wallet/1`
- **Response 200 OK:**
```json
{
  "success": true,
  "data": {
    "walletId": 1,
    "userId": 1,
    "availableBalance": 500000,
    "pendingBalance": 500000,
    "totalEarned": 15000,
    "recentTransactions": [
      {
        "id": 1,
        "type": "HOLD_BUDGET",
        "amount": 500000,
        "balanceAfter": 500000,
        "referenceCode": "HOLD_9AB8C7D6",
        "description": "Tạm giữ ngân sách cho đề tài khảo sát..."
      }
    ]
  }
}
```

### 3.2 Yêu cầu rút tiền thưởng
- **Method:** `POST /api/wallet/1/withdraw?amount=50000&bankInfo=MBBank_0987654321_PHAN_QUOC_AN`
- **Response 200 OK:**
```json
{
  "success": true,
  "message": "Yêu cầu rút 50000đ đã được ghi nhận vào hàng đợi chi trả đợt thứ Sáu.",
  "data": "WITHDRAWAL_REQUESTED"
}
```
