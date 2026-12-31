/**
 * Unified client-side survey validation and BigInt integer-VND quote preview.
 * Mirrors backend SurveyValidationRules.java, ExternalFormUrlValidator.java, and PricingEngine.java 1:1.
 */

import type { PublicPricingConfig } from './surveyApi';

export const SURVEY_LIMITS = {
  TITLE_MIN: 5,
  TITLE_MAX: 250,
  DESCRIPTION_MAX: 2000,
  PURPOSE_MIN: 20,
  PURPOSE_MAX: 2000,
  CONSENT_MIN: 20,
  CONSENT_MAX: 2000,
  URL_MAX: 1000,
  TARGET_TEXT_MAX: 255,
  ACADEMIC_YEAR_MIN: 1,
  ACADEMIC_YEAR_MAX: 6,
  BATCH_MIN: 1,
  BATCH_MAX: 99,
  SECRET_CODE_MIN: 6,
  SECRET_CODE_MAX: 100,
  DURATION_MIN: 1,
  DURATION_MAX: 20,
  RESPONSES_MIN: 10,
  RESPONSES_MAX: 100_000,
  MIN_DEADLINE_LEAD_HOURS: 1,
  MAX_DEADLINE_DAYS: 180,
} as const;

const IPV4_REGEX = /^\d{1,3}(\.\d{1,3}){3}$/;
const ALL_DIGITS_REGEX = /^\d+$/;
const DNS_LABEL_REGEX = /^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$/;
const ALPHA_TLD_REGEX = /^[a-z]{2,63}$/;
const FORBIDDEN_URL_CHAR_REGEX = /[\u0000-\u001F\u007F-\u009F\u200B-\u200D\u202A-\u202E\u2066-\u2069\uFEFF\\\s]/;
const CUSTOM_SECRET_CODE_REGEX = /^[A-Za-z0-9_-]{6,100}$/;

export interface SurveyFormInput {
  title: string;
  description: string;
  researchPurpose: string;
  consentText: string;
  externalFormUrl: string;
  durationMinutes: string;
  targetResponses: string;
  researchGroupId: string;
  targetFaculty: string;
  targetMajor: string;
  targetAcademicYear: string;
  targetBatch: string;
  deadlineLocal: string;
  secretCompletionCode: string;
}

export type SurveyFieldErrors = Partial<Record<keyof SurveyFormInput | 'form', string>>;

export function validateExternalFormUrl(rawUrl: string): string | null {
  const trimmed = rawUrl.trim();
  if (!trimmed) {
    return 'Liên kết form khảo sát không được để trống.';
  }
  if (trimmed.length > SURVEY_LIMITS.URL_MAX) {
    return `Liên kết form khảo sát không được vượt quá ${SURVEY_LIMITS.URL_MAX} ký tự.`;
  }
  if (FORBIDDEN_URL_CHAR_REGEX.test(trimmed)) {
    return 'Liên kết form khảo sát không được chứa khoảng trắng, dấu gạch chéo ngược hoặc ký tự điều khiển/ẩn.';
  }

  let parsed: URL;
  try {
    parsed = new URL(trimmed);
  } catch {
    return 'Liên kết form khảo sát không đúng định dạng URL hợp lệ.';
  }

  if (parsed.protocol !== 'https:') {
    return 'Liên kết form khảo sát bắt buộc phải sử dụng giao thức HTTPS (https://).';
  }
  if (parsed.username || parsed.password || hasAuthorityUserInfo(trimmed)) {
    return 'Liên kết form khảo sát không được chứa thông tin đăng nhập (user:pass@).';
  }
  const explicitPort = extractExplicitPort(trimmed);
  if (explicitPort !== null && explicitPort !== '443') {
    return 'Liên kết form khảo sát chỉ hỗ trợ cổng HTTPS mặc định (443).';
  }

  const host = parsed.hostname.toLowerCase();
  if (!host) {
    return 'Liên kết form khảo sát thiếu tên miền hợp lệ.';
  }
  if (host.startsWith('[') || host.endsWith(']') || host.includes(':')) {
    return 'Không chấp nhận địa chỉ IPv6 trực tiếp làm liên kết form khảo sát.';
  }
  if (host.endsWith('.')) {
    return 'Tên miền liên kết form khảo sát không hợp lệ.';
  }
  if (
    host === 'localhost' ||
    host.endsWith('.localhost') ||
    host.endsWith('.local') ||
    host.endsWith('.internal') ||
    host.endsWith('.home.arpa')
  ) {
    return 'Không chấp nhận tên miền nội bộ hoặc localhost cho form khảo sát.';
  }
  if (IPV4_REGEX.test(host) || ALL_DIGITS_REGEX.test(host)) {
    return 'Không chấp nhận địa chỉ IP trực tiếp làm liên kết form khảo sát.';
  }
  if (!host.includes('.') || host.length > 253) {
    return 'Tên miền liên kết form khảo sát không hợp lệ.';
  }
  const labels = host.split('.');
  for (const label of labels) {
    if (!DNS_LABEL_REGEX.test(label)) {
      return 'Tên miền liên kết form khảo sát chứa nhãn không hợp lệ.';
    }
  }
  const tld = labels[labels.length - 1];
  if (!ALPHA_TLD_REGEX.test(tld)) {
    return 'Tên miền liên kết form khảo sát phải có phần mở rộng (TLD) hợp lệ.';
  }
  return null;
}

function extractAuthority(trimmed: string): string {
  const sep = trimmed.indexOf('://');
  if (sep < 0) return '';
  const start = sep + 3;
  let end = trimmed.length;
  for (let i = start; i < trimmed.length; i++) {
    const ch = trimmed[i];
    if (ch === '/' || ch === '?' || ch === '#') {
      end = i;
      break;
    }
  }
  return trimmed.slice(start, end);
}

function hasAuthorityUserInfo(trimmed: string): boolean {
  return extractAuthority(trimmed).includes('@');
}

function extractExplicitPort(trimmed: string): string | null {
  const authority = extractAuthority(trimmed);
  const colonIdx = authority.lastIndexOf(':');
  if (colonIdx < 0) return null;
  return authority.slice(colonIdx + 1);
}

function parseStrictPositiveInt(raw: string): number | null {
  const trimmed = raw.trim();
  if (!/^\d+$/.test(trimmed)) return null;
  const num = Number(trimmed);
  if (!Number.isSafeInteger(num)) return null;
  return num;
}

export function validateSurveyDraft(
  input: SurveyFormInput,
  tierLMaxMinutes: number = SURVEY_LIMITS.DURATION_MAX
): SurveyFieldErrors {
  const errors: SurveyFieldErrors = {};

  const title = input.title.trim();
  if (title.length < SURVEY_LIMITS.TITLE_MIN || title.length > SURVEY_LIMITS.TITLE_MAX) {
    errors.title = `Tiêu đề khảo sát phải từ ${SURVEY_LIMITS.TITLE_MIN} đến ${SURVEY_LIMITS.TITLE_MAX} ký tự.`;
  }

  if (input.description.trim().length > SURVEY_LIMITS.DESCRIPTION_MAX) {
    errors.description = `Mô tả khảo sát không được vượt quá ${SURVEY_LIMITS.DESCRIPTION_MAX} ký tự.`;
  }

  if (input.researchPurpose.trim().length > SURVEY_LIMITS.PURPOSE_MAX) {
    errors.researchPurpose = `Mục đích nghiên cứu không được vượt quá ${SURVEY_LIMITS.PURPOSE_MAX} ký tự.`;
  }

  if (input.consentText.trim().length > SURVEY_LIMITS.CONSENT_MAX) {
    errors.consentText = `Nội dung đồng ý tham gia không được vượt quá ${SURVEY_LIMITS.CONSENT_MAX} ký tự.`;
  }

  const urlError = validateExternalFormUrl(input.externalFormUrl);
  if (urlError) {
    errors.externalFormUrl = urlError;
  }

  const duration = parseStrictPositiveInt(input.durationMinutes);
  const maxDuration = Math.min(SURVEY_LIMITS.DURATION_MAX, tierLMaxMinutes);
  if (duration === null || duration < SURVEY_LIMITS.DURATION_MIN) {
    errors.durationMinutes = `Thời lượng ước tính phải là số nguyên từ ${SURVEY_LIMITS.DURATION_MIN} phút trở lên.`;
  } else if (duration > maxDuration) {
    errors.durationMinutes = `Chưa hỗ trợ khảo sát có thời lượng trên ${maxDuration} phút khi chưa có chính sách giá tương ứng.`;
  }

  const targetResponses = parseStrictPositiveInt(input.targetResponses);
  if (targetResponses === null || targetResponses < SURVEY_LIMITS.RESPONSES_MIN) {
    errors.targetResponses = `Cần thu thập tối thiểu ${SURVEY_LIMITS.RESPONSES_MIN} mẫu (số nguyên).`;
  } else if (targetResponses > SURVEY_LIMITS.RESPONSES_MAX) {
    errors.targetResponses = `Số lượng mẫu không được vượt quá ${SURVEY_LIMITS.RESPONSES_MAX.toLocaleString('vi-VN')} mẫu.`;
  }

  if (input.targetFaculty.trim().length > SURVEY_LIMITS.TARGET_TEXT_MAX) {
    errors.targetFaculty = `Khoa mục tiêu không được vượt quá ${SURVEY_LIMITS.TARGET_TEXT_MAX} ký tự.`;
  }

  if (input.targetMajor.trim().length > SURVEY_LIMITS.TARGET_TEXT_MAX) {
    errors.targetMajor = `Ngành mục tiêu không được vượt quá ${SURVEY_LIMITS.TARGET_TEXT_MAX} ký tự.`;
  }

  if (input.targetAcademicYear.trim() !== '') {
    const year = parseStrictPositiveInt(input.targetAcademicYear);
    if (year === null || year < SURVEY_LIMITS.ACADEMIC_YEAR_MIN || year > SURVEY_LIMITS.ACADEMIC_YEAR_MAX) {
      errors.targetAcademicYear = `Năm học mục tiêu phải từ năm ${SURVEY_LIMITS.ACADEMIC_YEAR_MIN} đến năm ${SURVEY_LIMITS.ACADEMIC_YEAR_MAX}.`;
    }
  }

  if (input.targetBatch.trim() !== '') {
    const batch = parseStrictPositiveInt(input.targetBatch);
    if (batch === null || batch < SURVEY_LIMITS.BATCH_MIN || batch > SURVEY_LIMITS.BATCH_MAX) {
      errors.targetBatch = `Khóa mục tiêu phải từ ${SURVEY_LIMITS.BATCH_MIN} đến ${SURVEY_LIMITS.BATCH_MAX}.`;
    }
  }

  if (input.deadlineLocal.trim() !== '') {
    const parsed = new Date(input.deadlineLocal);
    if (Number.isNaN(parsed.getTime())) {
      errors.deadlineLocal = 'Hạn chót thu thập không hợp lệ.';
    } else {
      const nowMs = Date.now();
      const minMs = nowMs + SURVEY_LIMITS.MIN_DEADLINE_LEAD_HOURS * 3_600_000;
      const maxMs = nowMs + SURVEY_LIMITS.MAX_DEADLINE_DAYS * 86_400_000;
      if (parsed.getTime() < minMs) {
        errors.deadlineLocal = `Hạn chót thu thập phải sau hiện tại ít nhất ${SURVEY_LIMITS.MIN_DEADLINE_LEAD_HOURS} giờ.`;
      } else if (parsed.getTime() > maxMs) {
        errors.deadlineLocal = `Hạn chót thu thập không được quá ${SURVEY_LIMITS.MAX_DEADLINE_DAYS} ngày kể từ hôm nay.`;
      }
    }
  }

  const trimmedSecret = input.secretCompletionCode.trim();
  if (trimmedSecret !== '' && !CUSTOM_SECRET_CODE_REGEX.test(trimmedSecret)) {
    errors.secretCompletionCode = `Mã xác nhận hoàn thành phải từ ${SURVEY_LIMITS.SECRET_CODE_MIN} đến ${SURVEY_LIMITS.SECRET_CODE_MAX} ký tự và chỉ gồm chữ cái, số, dấu gạch nối (-) hoặc gạch dưới (_).`;
  }

  return errors;
}

export function validateSurveyForSubmission(
  input: SurveyFormInput,
  tierLMaxMinutes: number = SURVEY_LIMITS.DURATION_MAX
): SurveyFieldErrors {
  const errors = validateSurveyDraft(input, tierLMaxMinutes);
  const purpose = input.researchPurpose.trim();
  if (purpose.length < SURVEY_LIMITS.PURPOSE_MIN) {
    errors.researchPurpose = `Vui lòng nhập mục đích nghiên cứu tối thiểu ${SURVEY_LIMITS.PURPOSE_MIN} ký tự trước khi gửi duyệt.`;
  }
  const consent = input.consentText.trim();
  if (consent.length < SURVEY_LIMITS.CONSENT_MIN) {
    errors.consentText = `Vui lòng nhập nội dung đồng ý tham gia tối thiểu ${SURVEY_LIMITS.CONSENT_MIN} ký tự trước khi gửi duyệt.`;
  }
  return errors;
}

export interface QuotePreviewBigInt {
  pricingConfigVersion: number;
  pricingTier: 'S' | 'M' | 'L';
  pricePerResponse: bigint;
  rewardPerResponse: bigint;
  platformFeePerResponse: bigint;
  totalBudget: bigint;
  totalRewardBudget: bigint;
  totalPlatformFee: bigint;
}

export function computeIntegerVndQuotePreview(
  config: PublicPricingConfig | null,
  rawDuration: string,
  rawResponses: string
): QuotePreviewBigInt | null {
  if (!config) return null;
  const duration = parseStrictPositiveInt(rawDuration);
  const responses = parseStrictPositiveInt(rawResponses);
  if (
    duration === null ||
    duration < SURVEY_LIMITS.DURATION_MIN ||
    duration > Math.min(SURVEY_LIMITS.DURATION_MAX, config.tierLMaxMinutes)
  ) {
    return null;
  }
  if (
    responses === null ||
    responses < SURVEY_LIMITS.RESPONSES_MIN ||
    responses > SURVEY_LIMITS.RESPONSES_MAX
  ) {
    return null;
  }

  let pricingTier: 'S' | 'M' | 'L';
  let pricePerResponse: bigint;
  if (duration <= config.tierSMaxMinutes) {
    pricingTier = 'S';
    pricePerResponse = BigInt(config.priceSVnd);
  } else if (duration <= config.tierMMaxMinutes) {
    pricingTier = 'M';
    pricePerResponse = BigInt(config.priceMVnd);
  } else {
    pricingTier = 'L';
    pricePerResponse = BigInt(config.priceLVnd);
  }

  const bps = BigInt(config.rewardRateBps);
  const rewardPerResponse = (pricePerResponse * bps + 5000n) / 10000n;
  const platformFeePerResponse = pricePerResponse - rewardPerResponse;
  const count = BigInt(responses);

  return {
    pricingConfigVersion: config.version,
    pricingTier,
    pricePerResponse,
    rewardPerResponse,
    platformFeePerResponse,
    totalBudget: pricePerResponse * count,
    totalRewardBudget: rewardPerResponse * count,
    totalPlatformFee: platformFeePerResponse * count,
  };
}

export function formatVnd(amount: number | bigint): string {
  return `${amount.toLocaleString('vi-VN')}đ`;
}

export function toLocalDateTimeInputValue(isoString: string | null): string {
  if (!isoString) return '';
  const date = new Date(isoString);
  if (Number.isNaN(date.getTime())) return '';
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}T${pad(
    date.getHours()
  )}:${pad(date.getMinutes())}`;
}
