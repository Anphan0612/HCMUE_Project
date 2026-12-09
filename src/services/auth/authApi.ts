/**
 * Real Backend Auth API Client (S1-05)
 * Calls relative /api/auth/* endpoints (proxied by Vite in dev and Nginx in Docker).
 * Holds transitional Bearer JWT in memory only (per ADR-001 §5: no localStorage/sessionStorage).
 */

export interface ApiEnvelope<T> {
  success: boolean;
  message: string;
  data: T | null;
  errorCode: string | null;
  timestamp: string;
}

export interface SendOtpResult {
  email: string;
  expiresInSeconds: number;
  resendCooldownSeconds?: number;
}

export interface AuthSessionUser {
  userId: number;
  email: string;
  fullName: string;
  mssv: string | null;
  batch: number | null;
  academicYear: number | null;
  facultyName: string | null;
  role: string;
  trustLevel: number;
  trustLevelDescription: string;
}

export interface VerifyOtpResult extends AuthSessionUser {
  token: string;
}

export class AuthApiError extends Error {
  readonly status: number;
  readonly errorCode: string;

  constructor(message: string, status: number, errorCode: string) {
    super(message);
    this.name = 'AuthApiError';
    this.status = status;
    this.errorCode = errorCode;
  }
}

// Transitional in-memory token store (ADR-001 §5; cleared on reload or sign-out)
let inMemoryAccessToken: string | null = null;

export function getAccessToken(): string | null {
  return inMemoryAccessToken;
}

export function clearAccessToken(): void {
  inMemoryAccessToken = null;
}

async function parseJsonEnvelope<T>(response: Response): Promise<ApiEnvelope<T>> {
  let payload: ApiEnvelope<T> | null = null;
  try {
    payload = (await response.json()) as ApiEnvelope<T>;
  } catch {
    throw new AuthApiError(
      'Máy chủ phản hồi không hợp lệ. Vui lòng thử lại sau.',
      response.status,
      'INVALID_SERVER_RESPONSE'
    );
  }

  if (!response.ok || !payload.success || payload.data === null) {
    throw new AuthApiError(
      payload?.message || 'Yêu cầu xác thực thất bại.',
      response.status,
      payload?.errorCode || 'AUTH_REQUEST_FAILED'
    );
  }

  return payload;
}

export async function requestStudentOtp(email: string): Promise<{
  data: SendOtpResult;
  message: string;
}> {
  const response = await fetch('/api/auth/send-otp', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ email }),
  });

  const envelope = await parseJsonEnvelope<SendOtpResult>(response);
  return {
    data: envelope.data as SendOtpResult,
    message: envelope.message,
  };
}

export async function verifyStudentOtp(params: {
  email: string;
  otpCode: string;
  fullName?: string;
}): Promise<{ user: AuthSessionUser; message: string }> {
  const response = await fetch('/api/auth/verify-otp', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({
      email: params.email,
      otpCode: params.otpCode,
      fullName: params.fullName?.trim() || undefined,
    }),
  });

  const envelope = await parseJsonEnvelope<VerifyOtpResult>(response);
  const { token, ...user } = envelope.data as VerifyOtpResult;
  inMemoryAccessToken = token;

  return {
    user,
    message: envelope.message,
  };
}

export async function fetchCurrentSession(): Promise<AuthSessionUser> {
  if (!inMemoryAccessToken) {
    throw new AuthApiError('Chưa đăng nhập', 401, 'UNAUTHORIZED');
  }

  const response = await fetch('/api/auth/me', {
    method: 'GET',
    headers: {
      Authorization: `Bearer ${inMemoryAccessToken}`,
    },
  });

  const envelope = await parseJsonEnvelope<AuthSessionUser>(response);
  return envelope.data as AuthSessionUser;
}
