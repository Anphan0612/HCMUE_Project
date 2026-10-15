/**
 * Types & Data Contracts for HCMUE Multi-layer Student Authentication & Trust Engine
 */

export enum TrustLevel {
  LEVEL_0_GUEST = 0,               // Khách vãng lai: chỉ xem nội dung công khai
  LEVEL_1_VERIFIED_EMAIL = 1,      // Đã xác thực sở hữu email trường (SSO hoặc OTP Outlook)
  LEVEL_2_OFFICIAL_STUDENT = 2,    // Khớp danh sách Khoa (Đang theo học, đúng ngành/khóa)
  LEVEL_3_PAYOUT_ELIGIBLE = 3,     // Đã so khớp tên tài khoản nhận tiền khi rút thưởng
}

export interface StudentProfile {
  rawEmail: string;
  mssv: string;                    // e.g. "49.01.104.056"
  batch: number;                   // e.g. 49
  academicYear: number;            // 1: Năm 1, 2: Năm 2, 3: Năm 3, 4: Năm 4 (hoặc 5: Cựu SV/Năm cuối)
  enrollmentYear: number;          // e.g. 2023
  programType: 'Chính quy' | 'Hệ khác' | 'Không xác định';
  majorCode: string;               // e.g. "104"
  facultyName: string;             // e.g. "Khoa Khoa học Giáo dục"
  isStudentDomain: boolean;        // true nếu domain @student.hcmue.edu.vn
  isFacultyDomain: boolean;        // true nếu domain @hcmue.edu.vn (giảng viên/nhân viên)
  isValidFormat: boolean;          // true nếu cú pháp MSSV khớp quy chuẩn
  validationErrors: string[];      // Danh sách lỗi phát hiện nếu có
}

export type StudentStatus = 'studying' | 'graduated' | 'suspended' | 'dropped';

export interface WhitelistRecord {
  mssv: string;
  fullName: string;
  faculty: string;
  major: string;
  status: StudentStatus;
  academicYear: number;
  notes?: string;
}

export interface BankVerificationInput {
  profileFullName: string;         // Họ tên lấy từ hồ sơ trường (Microsoft 365 hoặc Whitelist)
  bankAccountOwnerName: string;    // Họ tên chủ tài khoản ngân hàng / MoMo do SV nhập
  bankAccountNumber: string;       // Số tài khoản ngân hàng
  bankName: string;                // Tên ngân hàng (e.g. "Vietcombank", "MoMo")
}

export interface BankVerificationResult {
  isMatch: boolean;
  matchScore: number;              // 0.0 -> 1.0 (>= 0.85 là đạt)
  normalizedProfileName: string;   // Ví dụ "PHAN QUOC AN"
  normalizedBankName: string;      // Ví dụ "PHAN QUOC AN"
  matchType: 'exact' | 'permuted' | 'fuzzy' | 'mismatch';
  reasons: string[];
  isSuspiciousDuplicate?: boolean; // Cảnh báo trùng STK với MSSV khác
}

export interface TrustAssessment {
  currentLevel: TrustLevel;
  profile: StudentProfile | null;
  authMethod: 'sso_microsoft' | 'otp_outlook' | 'none';
  whitelistRecord: WhitelistRecord | null;
  bankVerification: BankVerificationResult | null;
  permissions: {
    canViewContent: boolean;
    canDoBasicSurveys: boolean;
    canDoTargetedSurveys: boolean;
    canInstantApproveReward: boolean;
    canWithdraw: boolean;
  };
  holdingPeriodDays: number;       // Thời gian giữ tiền lần đầu (7 ngày cho Cấp 3 mới)
  notes: string[];
}
