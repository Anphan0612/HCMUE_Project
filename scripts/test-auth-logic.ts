/**
 * Automated Test Runner for HCMUE Authentication & Trust Level Engine
 * Chạy bằng: npx tsx scripts/test-auth-logic.ts
 */

import { parseHcmueEmail } from '../src/services/auth/emailParser';
import { verifyBankAccountName, removeVietnameseDiacritics } from '../src/services/auth/nameNormalizer';
import { evaluateStudentTrust, MOCK_KNOWN_USED_ACCOUNTS } from '../src/services/auth/trustEngine';
import { TrustLevel } from '../src/services/auth/types';

interface TestCase {
  id: number;
  category: string;
  name: string;
  fn: () => boolean;
}

const tests: TestCase[] = [
  // --- Category: Email Parser (10 tests) ---
  {
    id: 1,
    category: 'Email Parser',
    name: 'Bóc tách email K49 có dấu chấm (49.01.104.056@student.hcmue.edu.vn)',
    fn: () => {
      const res = parseHcmueEmail('49.01.104.056@student.hcmue.edu.vn');
      return res.isValidFormat && res.batch === 49 && res.academicYear === 3 && res.majorCode === '104';
    },
  },
  {
    id: 2,
    category: 'Email Parser',
    name: 'Bóc tách email K48 viết liền không chấm (4801104012@student.hcmue.edu.vn)',
    fn: () => {
      const res = parseHcmueEmail('4801104012@student.hcmue.edu.vn');
      return res.isValidFormat && res.batch === 48 && res.academicYear === 4 && res.mssv === '48.01.104.012';
    },
  },
  {
    id: 3,
    category: 'Email Parser',
    name: 'Bóc tách email K50 sinh viên Năm 2 (50.01.104.088)',
    fn: () => {
      const res = parseHcmueEmail('50.01.104.088@student.hcmue.edu.vn');
      return res.isValidFormat && res.academicYear === 2 && res.batch === 50;
    },
  },
  {
    id: 4,
    category: 'Email Parser',
    name: 'Bóc tách email K51 sinh viên Năm 1 (51.01.101.001)',
    fn: () => {
      const res = parseHcmueEmail('51.01.101.001@student.hcmue.edu.vn');
      return res.isValidFormat && res.academicYear === 1 && res.facultyName.includes('Toán');
    },
  },
  {
    id: 5,
    category: 'Email Parser',
    name: 'Từ chối email cán bộ/giảng viên (@hcmue.edu.vn)',
    fn: () => {
      const res = parseHcmueEmail('annt@hcmue.edu.vn');
      return !res.isStudentDomain && res.isFacultyDomain && !res.isValidFormat;
    },
  },
  {
    id: 6,
    category: 'Email Parser',
    name: 'Từ chối email ngoài hệ thống (@gmail.com)',
    fn: () => {
      const res = parseHcmueEmail('someone@gmail.com');
      return !res.isStudentDomain && !res.isFacultyDomain && !res.isValidFormat;
    },
  },
  {
    id: 7,
    category: 'Email Parser',
    name: 'Xử lý email viết hoa lẫn lộn',
    fn: () => {
      const res = parseHcmueEmail('49.01.104.056@STUDENT.HCMUE.EDU.VN');
      return res.isValidFormat && res.mssv === '49.01.104.056';
    },
  },
  {
    id: 8,
    category: 'Email Parser',
    name: 'Xử lý khoảng trắng thừa hai đầu email',
    fn: () => {
      const res = parseHcmueEmail('   49.01.104.056@student.hcmue.edu.vn   ');
      return res.isValidFormat;
    },
  },
  {
    id: 9,
    category: 'Email Parser',
    name: 'Từ chối email sinh viên chứa ký tự lạ (49.01.abc.056)',
    fn: () => {
      const res = parseHcmueEmail('49.01.abc.056@student.hcmue.edu.vn');
      return !res.isValidFormat;
    },
  },
  {
    id: 10,
    category: 'Email Parser',
    name: 'Nhận diện đúng khối Khoa học Giáo dục (mã 104)',
    fn: () => {
      const res = parseHcmueEmail('49.01.104.099@student.hcmue.edu.vn');
      return res.facultyName.includes('Khoa học Giáo dục');
    },
  },

  // --- Category: Name Normalization & Bank Matching (8 tests) ---
  {
    id: 11,
    category: 'Name Normalizer',
    name: 'Khớp chính xác 100% cùng thứ tự (Phan Quốc An vs PHAN QUOC AN)',
    fn: () => {
      const r = verifyBankAccountName({
        profileFullName: 'Phan Quốc An',
        bankAccountOwnerName: 'PHAN QUOC AN',
        bankAccountNumber: '123456',
        bankName: 'VCB',
      });
      return r.isMatch && r.matchType === 'exact' && r.matchScore === 1.0;
    },
  },
  {
    id: 12,
    category: 'Name Normalizer',
    name: 'Khớp hoán vị Họ - Tên (Phan Quốc An vs AN PHAN QUOC)',
    fn: () => {
      const r = verifyBankAccountName({
        profileFullName: 'Phan Quốc An',
        bankAccountOwnerName: 'AN PHAN QUOC',
        bankAccountNumber: '123456',
        bankName: 'VCB',
      });
      return r.isMatch && r.matchType === 'permuted' && r.matchScore >= 0.95;
    },
  },
  {
    id: 13,
    category: 'Name Normalizer',
    name: 'Khớp chữ có đ/Đ (Đặng Tuấn Kiệt vs DANG TUAN KIET)',
    fn: () => {
      const r = verifyBankAccountName({
        profileFullName: 'Đặng Tuấn Kiệt',
        bankAccountOwnerName: 'DANG TUAN KIET',
        bankAccountNumber: '123456',
        bankName: 'VCB',
      });
      return r.isMatch;
    },
  },
  {
    id: 14,
    category: 'Name Normalizer',
    name: 'Khớp tên đệm viết tắt (Nguyễn Văn An vs NGUYEN V AN)',
    fn: () => {
      const r = verifyBankAccountName({
        profileFullName: 'Nguyễn Văn An',
        bankAccountOwnerName: 'NGUYEN V AN',
        bankAccountNumber: '123456',
        bankName: 'VCB',
      });
      return r.isMatch && r.matchType === 'fuzzy' && r.matchScore >= 0.85;
    },
  },
  {
    id: 15,
    category: 'Name Normalizer',
    name: 'Phát hiện lệch tên hoàn toàn - Chặn rút hộ (Phan Quốc An vs TRAN THI B)',
    fn: () => {
      const r = verifyBankAccountName({
        profileFullName: 'Phan Quốc An',
        bankAccountOwnerName: 'TRAN THI B',
        bankAccountNumber: '123456',
        bankName: 'VCB',
      });
      return !r.isMatch && r.matchType === 'mismatch';
    },
  },
  {
    id: 16,
    category: 'Name Normalizer',
    name: 'Cảnh báo trùng số tài khoản ngân hàng với MSSV khác',
    fn: () => {
      const r = verifyBankAccountName(
        {
          profileFullName: 'Phan Quốc An',
          bankAccountOwnerName: 'PHAN QUOC AN',
          bankAccountNumber: '0123456789', // STK của Trần Thị Mai
          bankName: 'VCB',
        },
        MOCK_KNOWN_USED_ACCOUNTS
      );
      return r.isSuspiciousDuplicate === true;
    },
  },
  {
    id: 17,
    category: 'Name Normalizer',
    name: 'Xử lý ký tự gạch nối và nhiều khoảng trắng thừa',
    fn: () => {
      const r = verifyBankAccountName({
        profileFullName: 'Lê-Hoàng Nam',
        bankAccountOwnerName: 'LE   HOANG   NAM',
        bankAccountNumber: '123456',
        bankName: 'VCB',
      });
      return r.isMatch;
    },
  },
  {
    id: 18,
    category: 'Name Normalizer',
    name: 'Từ chối khi thông tin họ tên rỗng',
    fn: () => {
      const r = verifyBankAccountName({
        profileFullName: '',
        bankAccountOwnerName: '',
        bankAccountNumber: '123456',
        bankName: 'VCB',
      });
      return !r.isMatch;
    },
  },

  // --- Category: Trust Engine & Trust Levels (7 tests) ---
  {
    id: 19,
    category: 'Trust Engine',
    name: 'Khách chưa đăng nhập xếp Cấp 0 (Chỉ xem 8 trang)',
    fn: () => {
      const res = evaluateStudentTrust({
        email: '49.01.104.056@student.hcmue.edu.vn',
        authMethod: 'none',
      });
      return res.currentLevel === TrustLevel.LEVEL_0_GUEST && !res.permissions.canDoBasicSurveys;
    },
  },
  {
    id: 20,
    category: 'Trust Engine',
    name: 'Đăng nhập Microsoft SSO thành công thăng lên Cấp 1',
    fn: () => {
      const res = evaluateStudentTrust({
        email: '51.01.999.001@student.hcmue.edu.vn',
        authMethod: 'sso_microsoft',
      });
      return res.currentLevel === TrustLevel.LEVEL_1_VERIFIED_EMAIL && res.permissions.canDoBasicSurveys;
    },
  },
  {
    id: 21,
    category: 'Trust Engine',
    name: 'Nhập mã OTP Outlook 6 số hợp lệ thăng lên Cấp 1',
    fn: () => {
      const res = evaluateStudentTrust({
        email: '51.01.999.001@student.hcmue.edu.vn',
        authMethod: 'otp_outlook',
        otpCodeEntered: '123456',
      });
      return res.currentLevel === TrustLevel.LEVEL_1_VERIFIED_EMAIL;
    },
  },
  {
    id: 22,
    category: 'Trust Engine',
    name: 'Khớp danh sách Khoa đang theo học thăng lên Cấp 2',
    fn: () => {
      const res = evaluateStudentTrust({
        email: '49.01.104.056@student.hcmue.edu.vn',
        authMethod: 'sso_microsoft',
      });
      return res.currentLevel === TrustLevel.LEVEL_2_OFFICIAL_STUDENT && res.permissions.canDoTargetedSurveys;
    },
  },
  {
    id: 23,
    category: 'Trust Engine',
    name: 'Sinh viên đã tốt nghiệp bị dừng ở Cấp 1 (Không lên Cấp 2)',
    fn: () => {
      const res = evaluateStudentTrust({
        email: '46.01.104.005@student.hcmue.edu.vn', // Võ Minh Trí - Graduated
        authMethod: 'sso_microsoft',
      });
      return res.currentLevel === TrustLevel.LEVEL_1_VERIFIED_EMAIL && !res.permissions.canDoTargetedSurveys;
    },
  },
  {
    id: 24,
    category: 'Trust Engine',
    name: 'Khớp tên tài khoản ngân hàng thăng lên Cấp 3 (Được phép rút tiền)',
    fn: () => {
      const res = evaluateStudentTrust({
        email: '49.01.104.056@student.hcmue.edu.vn',
        authMethod: 'sso_microsoft',
        bankInput: {
          profileFullName: 'Phan Quốc An',
          bankAccountOwnerName: 'AN PHAN QUOC',
          bankAccountNumber: '9999888877',
          bankName: 'Vietcombank',
        },
      });
      return res.currentLevel === TrustLevel.LEVEL_3_PAYOUT_ELIGIBLE && res.permissions.canWithdraw;
    },
  },
  {
    id: 25,
    category: 'Trust Engine',
    name: 'Cấp 3 lần đầu áp dụng quy tắc giữ tiền 7 ngày',
    fn: () => {
      const res = evaluateStudentTrust({
        email: '49.01.104.056@student.hcmue.edu.vn',
        authMethod: 'sso_microsoft',
        bankInput: {
          profileFullName: 'Phan Quốc An',
          bankAccountOwnerName: 'PHAN QUOC AN',
          bankAccountNumber: '9999888877',
          bankName: 'Vietcombank',
        },
      });
      return res.holdingPeriodDays === 7;
    },
  },
];

console.log('================================================================');
console.log(' BẮT ĐẦU CHẠY 25 TEST CASES KIỂM THỬ XÁC THỰC SINH VIÊN HCMUE');
console.log('================================================================\n');

let passedCount = 0;
let failedCount = 0;

for (const t of tests) {
  try {
    const passed = t.fn();
    if (passed) {
      console.log(`[PASS] #${t.id.toString().padStart(2, '0')} [${t.category}] ${t.name}`);
      passedCount++;
    } else {
      console.error(`[FAIL] #${t.id.toString().padStart(2, '0')} [${t.category}] ${t.name}`);
      failedCount++;
    }
  } catch (err: any) {
    console.error(`[ERROR] #${t.id.toString().padStart(2, '0')} [${t.category}] ${t.name} -> ${err.message}`);
    failedCount++;
  }
}

console.log('\n================================================================');
console.log(` TỔNG KẾT: ${passedCount} / ${tests.length} tests ĐẠT (${Math.round((passedCount / tests.length) * 100)}%)`);
console.log(` THẤT BẠI: ${failedCount}`);
console.log('================================================================\n');

if (failedCount > 0) {
  process.exit(1);
} else {
  process.exit(0);
}
