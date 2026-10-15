/**
 * Trust Level Engine & Whitelist Verification Service for HCMUE Platform
 * Quản lý quy tắc phân cấp tin cậy Cấp 0 -> 1 -> 2 -> 3
 */

import { parseHcmueEmail } from './emailParser';
import { verifyBankAccountName } from './nameNormalizer';
import { 
  TrustLevel, 
  StudentProfile, 
  WhitelistRecord, 
  BankVerificationInput, 
  TrustAssessment 
} from './types';

// Danh sách dữ liệu mẫu từ Khoa KHGD và các Khoa khác (Option C - Whitelist)
export const SAMPLE_FACULTY_WHITELIST: WhitelistRecord[] = [
  {
    mssv: '49.01.104.056',
    fullName: 'Phan Quốc An',
    faculty: 'Khoa Khoa học Giáo dục',
    major: 'Khoa học Giáo dục',
    status: 'studying',
    academicYear: 3,
    notes: 'Sinh viên tích cực NCKH',
  },
  {
    mssv: '48.01.104.012',
    fullName: 'Trần Thị Mai',
    faculty: 'Khoa Khoa học Giáo dục',
    major: 'Tâm lý học giáo dục',
    status: 'studying',
    academicYear: 4,
    notes: 'Khóa luận tốt nghiệp',
  },
  {
    mssv: '50.01.104.088',
    fullName: 'Lê Hoàng Nam',
    faculty: 'Khoa Khoa học Giáo dục',
    major: 'Quản lý giáo dục',
    status: 'studying',
    academicYear: 2,
  },
  {
    mssv: '49.01.101.020',
    fullName: 'Nguyễn Văn Minh',
    faculty: 'Khoa Toán - Tin học',
    major: 'Sư phạm Toán học',
    status: 'studying',
    academicYear: 3,
  },
  {
    mssv: '48.01.111.034',
    fullName: 'Phạm Thu Trang',
    faculty: 'Khoa Ngữ văn',
    major: 'Sư phạm Ngữ văn',
    status: 'studying',
    academicYear: 4,
  },
  {
    mssv: '46.01.104.005',
    fullName: 'Võ Minh Trí',
    faculty: 'Khoa Khoa học Giáo dục',
    major: 'Khoa học Giáo dục',
    status: 'graduated',
    academicYear: 5,
    notes: 'Đã tốt nghiệp năm 2024 - Không còn là sinh viên đang học',
  },
  {
    mssv: '49.01.104.099',
    fullName: 'Đặng Tuấn Kiệt',
    faculty: 'Khoa Khoa học Giáo dục',
    major: 'Khoa học Giáo dục',
    status: 'suspended',
    academicYear: 3,
    notes: 'Đang bảo lưu kết quả học tập',
  },
];

// Bản đồ lưu các STK đã từng dùng để phát hiện nhận tiền hộ (STK -> MSSV)
export const MOCK_KNOWN_USED_ACCOUNTS: Record<string, string> = {
  '0123456789': '48.01.104.012', // Đã liên kết với Trần Thị Mai
};

export interface EvaluateTrustParams {
  email: string;
  authMethod: 'sso_microsoft' | 'otp_outlook' | 'none';
  otpCodeEntered?: string;
  bankInput?: BankVerificationInput;
  referenceYear?: number;
}

/**
 * Đánh giá phân cấp tin cậy toàn diện cho người dùng
 */
export function evaluateStudentTrust(params: EvaluateTrustParams): TrustAssessment {
  const { email, authMethod, otpCodeEntered, bankInput, referenceYear = 2026 } = params;
  const notes: string[] = [];

  // 1. Phân tích email
  const profile: StudentProfile = parseHcmueEmail(email, referenceYear);

  // Mặc định Cấp 0 (Khách)
  let currentLevel: TrustLevel = TrustLevel.LEVEL_0_GUEST;

  // Bước 1: Kiểm tra Cấp 1 (Xác thực Email trường)
  let isLevel1Passed = false;
  if (profile.isValidFormat && profile.isStudentDomain) {
    if (authMethod === 'sso_microsoft') {
      isLevel1Passed = true;
      notes.push('Cấp 1 ĐẠT: Đăng nhập thành công qua Microsoft 365 (Outlook SSO).');
    } else if (authMethod === 'otp_outlook') {
      // Giả lập kiểm tra mã OTP (mã hợp lệ là 6 số bất kỳ, demo nhận diện "123456")
      if (otpCodeEntered && otpCodeEntered.trim().length === 6) {
        isLevel1Passed = true;
        notes.push('Cấp 1 ĐẠT: Xác thực thành công mã OTP 6 số gửi vào hộp thư Outlook sinh viên.');
      } else {
        notes.push('Cấp 1 CHƯA ĐẠT: Mã OTP không hợp lệ hoặc chưa nhập.');
      }
    } else {
      notes.push('Cấp 0: Chưa thực hiện xác thực tài khoản qua Microsoft 365 hoặc OTP.');
    }
  } else {
    notes.push(...profile.validationErrors);
  }

  if (isLevel1Passed) {
    currentLevel = TrustLevel.LEVEL_1_VERIFIED_EMAIL;
  }

  // Bước 2: Kiểm tra Cấp 2 (Đối chiếu Whitelist Khoa - Option C)
  let whitelistRecord: WhitelistRecord | null = null;
  let isLevel2Passed = false;

  if (currentLevel >= TrustLevel.LEVEL_1_VERIFIED_EMAIL && profile.mssv) {
    const found = SAMPLE_FACULTY_WHITELIST.find(
      (r) => r.mssv.toLowerCase() === profile.mssv.toLowerCase()
    );

    if (found) {
      whitelistRecord = found;
      if (found.status === 'studying') {
        isLevel2Passed = true;
        currentLevel = TrustLevel.LEVEL_2_OFFICIAL_STUDENT;
        notes.push(`Cấp 2 ĐẠT: Khớp danh sách Khoa "${found.faculty}" - Trạng thái: Đang theo học.`);
      } else if (found.status === 'graduated') {
        notes.push('Cấp 2 CHƯA ĐẠT: Sinh viên đã tốt nghiệp, chỉ giữ quyền Cấp 1.');
      } else if (found.status === 'suspended') {
        notes.push('Cấp 2 CHƯA ĐẠT: Sinh viên đang tạm dừng/bảo lưu, chỉ giữ quyền Cấp 1.');
      }
    } else {
      notes.push('Cấp 2 CHƯA ĐẠT: Không tìm thấy MSSV trong danh sách sinh viên chính thức của Khoa.');
    }
  }

  // Bước 3: Kiểm tra Cấp 3 (So khớp Tên Ngân Hàng khi rút tiền - Option E)
  let bankResult = null;
  let isLevel3Passed = false;

  if (currentLevel >= TrustLevel.LEVEL_2_OFFICIAL_STUDENT && bankInput) {
    // Ưu tiên lấy họ tên chuẩn từ danh sách Khoa, nếu không có thì lấy tên profile
    const officialName = whitelistRecord?.fullName || bankInput.profileFullName;
    bankResult = verifyBankAccountName(
      {
        ...bankInput,
        profileFullName: officialName,
      },
      MOCK_KNOWN_USED_ACCOUNTS
    );

    if (bankResult.isMatch && !bankResult.isSuspiciousDuplicate) {
      isLevel3Passed = true;
      currentLevel = TrustLevel.LEVEL_3_PAYOUT_ELIGIBLE;
      notes.push(`Cấp 3 ĐẠT: So khớp tên rút tiền "${bankResult.normalizedBankName}" trùng khớp với hồ sơ "${bankResult.normalizedProfileName}".`);
    } else {
      notes.push(...bankResult.reasons);
    }
  }

  // Thiết lập ma trận quyền tương ứng với cấp độ
  const permissions = {
    canViewContent: true, // Mọi cấp đều xem được 8 trang
    canDoBasicSurveys: currentLevel >= TrustLevel.LEVEL_1_VERIFIED_EMAIL,
    canDoTargetedSurveys: currentLevel >= TrustLevel.LEVEL_2_OFFICIAL_STUDENT,
    canInstantApproveReward: currentLevel >= TrustLevel.LEVEL_2_OFFICIAL_STUDENT,
    canWithdraw: currentLevel >= TrustLevel.LEVEL_3_PAYOUT_ELIGIBLE,
  };

  return {
    currentLevel,
    profile,
    authMethod,
    whitelistRecord,
    bankVerification: bankResult,
    permissions,
    holdingPeriodDays: currentLevel === TrustLevel.LEVEL_3_PAYOUT_ELIGIBLE ? 7 : 0,
    notes,
  };
}
