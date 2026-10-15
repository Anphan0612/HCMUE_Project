/**
 * Email Parser & Demographic Classification for HCMUE Students
 */

import { StudentProfile } from './types';

// Bảng ánh xạ mã ngành tiêu biểu của HCMUE
export const MAJOR_MAPPING: Record<string, { major: string; faculty: string }> = {
  '101': { major: 'Sư phạm Toán học', faculty: 'Khoa Toán - Tin học' },
  '102': { major: 'Sư phạm Tin học', faculty: 'Khoa Toán - Tin học' },
  '104': { major: 'Khoa học Giáo dục / Tâm lý học', faculty: 'Khoa Khoa học Giáo dục' },
  '107': { major: 'Sư phạm Vật lý', faculty: 'Khoa Vật lý' },
  '108': { major: 'Sư phạm Hóa học', faculty: 'Khoa Hóa học' },
  '109': { major: 'Sư phạm Sinh học', faculty: 'Khoa Sinh học' },
  '111': { major: 'Sư phạm Ngữ văn', faculty: 'Khoa Ngữ văn' },
  '112': { major: 'Sư phạm Lịch sử', faculty: 'Khoa Lịch sử' },
  '113': { major: 'Sư phạm Địa lý', faculty: 'Khoa Địa lý' },
  '115': { major: 'Sư phạm Tiếng Anh', faculty: 'Khoa Tiếng Anh' },
  '116': { major: 'Sư phạm Tiếng Pháp', faculty: 'Khoa Tiếng Pháp' },
  '117': { major: 'Sư phạm Tiếng Nga', faculty: 'Khoa Tiếng Nga' },
  '118': { major: 'Sư phạm Tiếng Trung', faculty: 'Khoa Tiếng Trung' },
  '201': { major: 'Giáo dục Mầm non', faculty: 'Khoa Giáo dục Mầm non' },
  '202': { major: 'Giáo dục Tiểu học', faculty: 'Khoa Giáo dục Tiểu học' },
  '203': { major: 'Giáo dục Đặc biệt', faculty: 'Khoa Giáo dục Đặc biệt' },
  '205': { major: 'Giáo dục Chính trị', faculty: 'Khoa Giáo dục Chính trị' },
  '206': { major: 'Giáo dục Thể chất', faculty: 'Khoa Giáo dục Thể chất' },
  '601': { major: 'Công nghệ thông tin', faculty: 'Khoa Công nghệ thông tin' },
  '609': { major: 'Tâm lý học ứng dụng', faculty: 'Khoa Tâm lý học' },
};

/**
 * Phân tích cú pháp chuỗi email để trích xuất thông tin sinh viên HCMUE
 * @param email Email sinh viên hoặc cán bộ
 * @param referenceYear Năm hiện tại của niên khóa khảo sát (mặc định 2026)
 */
export function parseHcmueEmail(email: string, referenceYear = 2026): StudentProfile {
  const cleanEmail = (email || '').trim().toLowerCase();
  const errors: string[] = [];

  const isStudentDomain = cleanEmail.endsWith('@student.hcmue.edu.vn');
  const isFacultyDomain = cleanEmail.endsWith('@hcmue.edu.vn') && !isStudentDomain;

  // Trường hợp không thuộc domain trường
  if (!isStudentDomain && !isFacultyDomain) {
    errors.push('Tên miền email không thuộc hệ thống trường ĐH Sư phạm TP.HCM (@student.hcmue.edu.vn hoặc @hcmue.edu.vn)');
    return {
      rawEmail: email,
      mssv: '',
      batch: 0,
      academicYear: 0,
      enrollmentYear: 0,
      programType: 'Không xác định',
      majorCode: '',
      facultyName: '',
      isStudentDomain: false,
      isFacultyDomain: false,
      isValidFormat: false,
      validationErrors: errors,
    };
  }

  // Trường hợp tài khoản giảng viên / cán bộ
  if (isFacultyDomain) {
    errors.push('Tài khoản thuộc tên miền giảng viên/cán bộ (@hcmue.edu.vn). Vui lòng sử dụng tài khoản sinh viên (@student.hcmue.edu.vn) để tham gia khảo sát.');
    return {
      rawEmail: email,
      mssv: cleanEmail.replace('@hcmue.edu.vn', ''),
      batch: 0,
      academicYear: 0,
      enrollmentYear: 0,
      programType: 'Không xác định',
      majorCode: '',
      facultyName: 'Cán bộ / Giảng viên',
      isStudentDomain: false,
      isFacultyDomain: true,
      isValidFormat: false,
      validationErrors: errors,
    };
  }

  // Bóc tách tên tài khoản sinh viên trước dấu @
  const localPart = cleanEmail.replace('@student.hcmue.edu.vn', '');

  // Regex hỗ trợ cả 2 dạng:
  // Dạng 1 (chuẩn): 49.01.104.056
  // Dạng 2 (viết liền): 4901104056
  const regex = /^(\d{2})\.?(\d{2})\.?(\d{3})\.?(\d{3,4})$/;
  const match = localPart.match(regex);

  if (!match) {
    errors.push('Cú pháp mã số sinh viên không đúng định dạng HCMUE chuẩn: [Khóa].[Hệ].[Mã ngành].[Số thứ tự]');
    return {
      rawEmail: email,
      mssv: localPart,
      batch: 0,
      academicYear: 0,
      enrollmentYear: 0,
      programType: 'Không xác định',
      majorCode: '',
      facultyName: '',
      isStudentDomain: true,
      isFacultyDomain: false,
      isValidFormat: false,
      validationErrors: errors,
    };
  }

  const [_, batchStr, programStr, majorStr, studentNumber] = match;
  const batch = parseInt(batchStr, 10);
  
  // Kiểm tra tính hợp lệ của Khóa học (K40 đến K55)
  if (batch < 38 || batch > 55) {
    errors.push(`Số khóa ${batch} nằm ngoài dải niên khóa sinh viên hiện hành của trường.`);
  }

  // Năm nhập học = Khóa + 1974 (Vì K1 tuyển sinh 1975, K48 = 2022, K49 = 2023, K50 = 2024, K51 = 2025)
  const enrollmentYear = 1974 + batch;

  // Tính năm học tại thời điểm tham chiếu:
  // Ví dụ năm 2026: K51 (vào 2025) -> Năm 1, K50 (2024) -> Năm 2, K49 (2023) -> Năm 3, K48 (2022) -> Năm 4
  const computedYear = referenceYear - enrollmentYear;
  let academicYear = computedYear;
  if (academicYear < 1) academicYear = 1;
  if (academicYear > 5) academicYear = 5; // Cựu sinh viên / Quá hạn

  // Xác định hệ đào tạo
  let programType: StudentProfile['programType'] = 'Không xác định';
  if (programStr === '01') {
    programType = 'Chính quy';
  } else if (['02', '03', '05'].includes(programStr)) {
    programType = 'Hệ khác';
  }

  // Xác định Khoa / Ngành
  const majorInfo = MAJOR_MAPPING[majorStr];
  const facultyName = majorInfo ? majorInfo.faculty : `Khoa chuyên môn (Mã ${majorStr})`;

  const standardMssv = `${batchStr}.${programStr}.${majorStr}.${studentNumber}`;

  return {
    rawEmail: email,
    mssv: standardMssv,
    batch,
    academicYear,
    enrollmentYear,
    programType,
    majorCode: majorStr,
    facultyName,
    isStudentDomain: true,
    isFacultyDomain: false,
    isValidFormat: errors.length === 0,
    validationErrors: errors,
  };
}
