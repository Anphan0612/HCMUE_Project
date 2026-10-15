/**
 * Vietnamese Name Normalization & Bank Account Matching Engine
 * Dùng để đối soát Option E: So khớp Họ tên hồ sơ trường với Tên chủ tài khoản nhận tiền
 */

import { BankVerificationInput, BankVerificationResult } from './types';

/**
 * Xóa dấu tiếng Việt và chuẩn hóa chuỗi về chữ in hoa không dấu
 */
export function removeVietnameseDiacritics(str: string): string {
  if (!str) return '';
  return str
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '') // Xóa các dấu thanh
    .replace(/đ/g, 'd')
    .replace(/Đ/g, 'D')
    .toUpperCase()
    .replace(/[^A-Z\s]/g, ' ') // Xóa ký tự đặc biệt, dấu gạch nối
    .replace(/\s+/g, ' ')
    .trim();
}

/**
 * Tách họ tên thành các từ (tokens) độc lập
 */
export function tokenizeName(str: string): string[] {
  const normalized = removeVietnameseDiacritics(str);
  if (!normalized) return [];
  return normalized.split(' ').filter(Boolean);
}

/**
 * Tính khoảng cách Levenshtein giữa 2 chuỗi
 */
function levenshteinDistance(a: string, b: string): number {
  const m = a.length;
  const n = b.length;
  const dp: number[][] = Array.from({ length: m + 1 }, () => Array(n + 1).fill(0));

  for (let i = 0; i <= m; i++) dp[i][0] = i;
  for (let j = 0; j <= n; j++) dp[0][j] = j;

  for (let i = 1; i <= m; i++) {
    for (let j = 1; j <= n; j++) {
      if (a[i - 1] === b[j - 1]) {
        dp[i][j] = dp[i - 1][j - 1];
      } else {
        dp[i][j] = Math.min(
          dp[i - 1][j] + 1,     // Deletion
          dp[i][j - 1] + 1,     // Insertion
          dp[i - 1][j - 1] + 1  // Substitution
        );
      }
    }
  }

  return dp[m][n];
}

/**
 * Tính điểm tương đồng giữa 2 chuỗi (0.0 đến 1.0)
 */
function stringSimilarity(a: string, b: string): number {
  if (a === b) return 1.0;
  if (!a || !b) return 0.0;
  const maxLen = Math.max(a.length, b.length);
  const dist = levenshteinDistance(a, b);
  return (maxLen - dist) / maxLen;
}

/**
 * So khớp họ tên hồ sơ với tên chủ tài khoản ngân hàng
 * @param input Thông tin hồ sơ và thông tin tài khoản ngân hàng
 * @param knownUsedAccounts Danh sách các STK ngân hàng đã được liên kết với MSSV khác (để phát hiện trùng lặp)
 */
export function verifyBankAccountName(
  input: BankVerificationInput,
  knownUsedAccounts: Record<string, string> = {} // map: accountNumber -> mssv
): BankVerificationResult {
  const normProfile = removeVietnameseDiacritics(input.profileFullName);
  const normBank = removeVietnameseDiacritics(input.bankAccountOwnerName);
  const reasons: string[] = [];

  if (!normProfile || !normBank) {
    return {
      isMatch: false,
      matchScore: 0,
      normalizedProfileName: normProfile,
      normalizedBankName: normBank,
      matchType: 'mismatch',
      reasons: ['Thiếu thông tin họ tên hồ sơ hoặc họ tên chủ tài khoản ngân hàng.'],
    };
  }

  // 1. Kiểm tra cảnh báo trùng số tài khoản với người khác
  const cleanAccNum = (input.bankAccountNumber || '').trim();
  let isSuspiciousDuplicate = false;
  if (cleanAccNum && knownUsedAccounts[cleanAccNum]) {
    isSuspiciousDuplicate = true;
    reasons.push(`CẢNH BÁO: Số tài khoản ${cleanAccNum} đã từng được đăng ký bởi tài khoản MSSV ${knownUsedAccounts[cleanAccNum]}!`);
  }

  // 2. So khớp trực tiếp (Exact match chuỗi)
  if (normProfile === normBank) {
    reasons.push('Khớp chính xác 100% từng ký tự.');
    return {
      isMatch: true,
      matchScore: 1.0,
      normalizedProfileName: normProfile,
      normalizedBankName: normBank,
      matchType: 'exact',
      reasons,
      isSuspiciousDuplicate,
    };
  }

  // 3. So khớp hoán vị từ (Permuted tokens, ví dụ: "PHAN QUOC AN" vs "AN PHAN QUOC")
  const tokensProfile = tokenizeName(input.profileFullName).sort();
  const tokensBank = tokenizeName(input.bankAccountOwnerName).sort();

  if (tokensProfile.length === tokensBank.length && tokensProfile.every((tok, i) => tok === tokensBank[i])) {
    reasons.push('Khớp toàn bộ các thành phần họ, chữ lót và tên (chỉ khác thứ tự sắp xếp họ - tên).');
    return {
      isMatch: true,
      matchScore: 0.98,
      normalizedProfileName: normProfile,
      normalizedBankName: normBank,
      matchType: 'permuted',
      reasons,
      isSuspiciousDuplicate,
    };
  }

  // 4. Kiểm tra trường hợp tên lót viết tắt (ví dụ: "NGUYEN VAN AN" vs "NGUYEN V AN")
  if (tokensProfile.length === tokensBank.length) {
    const isAbbreviationMatch = tokensProfile.every((pTok, i) => {
      const bTok = tokensBank[i];
      return pTok === bTok || (pTok.length === 1 && bTok.startsWith(pTok)) || (bTok.length === 1 && pTok.startsWith(bTok));
    });

    if (isAbbreviationMatch) {
      reasons.push('Khớp họ và tên chính, tên đệm có viết tắt ký tự đầu.');
      return {
        isMatch: true,
        matchScore: 0.90,
        normalizedProfileName: normProfile,
        normalizedBankName: normBank,
        matchType: 'fuzzy',
        reasons,
        isSuspiciousDuplicate,
      };
    }
  }

  // 5. Kiểm tra tương đồng Jaccard & Fuzzy similarity
  const joinedProfileSorted = tokensProfile.join(' ');
  const joinedBankSorted = tokensBank.join(' ');
  const similarity = stringSimilarity(joinedProfileSorted, joinedBankSorted);

  if (similarity >= 0.85) {
    reasons.push(`Độ tương đồng cao (${(similarity * 100).toFixed(0)}%), có thể do lỗi chính tả nhỏ.`);
    return {
      isMatch: true,
      matchScore: similarity,
      normalizedProfileName: normProfile,
      normalizedBankName: normBank,
      matchType: 'fuzzy',
      reasons,
      isSuspiciousDuplicate,
    };
  }

  reasons.push(`Không khớp họ tên: Hồ sơ là "${normProfile}", tài khoản nhận tiền là "${normBank}". Nghi ngờ nhận tiền hộ.`);
  return {
    isMatch: false,
    matchScore: similarity,
    normalizedProfileName: normProfile,
    normalizedBankName: normBank,
    matchType: 'mismatch',
    reasons,
    isSuspiciousDuplicate,
  };
}
