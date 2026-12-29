/**
 * Real Backend Auth API Client (S1-05 + S2-01 + S2-02)
 * Calls relative /api/auth/* endpoints (proxied by Vite in dev and Nginx in Docker).
 * Uses server-backed HttpOnly session cookie (HCMUE_SESSION) and CSRF protection
 * (XSRF-TOKEN cookie + X-XSRF-TOKEN header) per ADR-001 §5: zero localStorage/sessionStorage.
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
  majorName?: string | null;
  advisorName?: string | null;
  profileSelfDeclared?: boolean;
  role: string;
  trustLevel: number;
  trustLevelDescription: string;
  mfaVerified?: boolean;
  mfaEnrolled?: boolean;
}

export interface VerifyOtpResult extends AuthSessionUser {
  token?: string | null;
}

interface CsrfBootstrapResult {
  headerName: string;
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

function readCookie(name: string): string | null {
  if (typeof document === 'undefined' || !document.cookie) {
    return null;
  }
  const prefix = `${name}=`;
  for (const part of document.cookie.split(';')) {
    const trimmed = part.trim();
    if (trimmed.startsWith(prefix)) {
      return decodeURIComponent(trimmed.slice(prefix.length));
    }
  }
  return null;
}

export async function parseJsonEnvelope<T>(response: Response): Promise<ApiEnvelope<T>> {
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

async function fetchCsrfToken(forceRefresh = false): Promise<string> {
  if (!forceRefresh) {
    const existingCookie = readCookie('XSRF-TOKEN');
    if (existingCookie) {
      return existingCookie;
    }
  }

  const response = await fetch('/api/auth/csrf', {
    method: 'GET',
    credentials: 'same-origin',
  });
  const envelope = await parseJsonEnvelope<CsrfBootstrapResult>(response);
  return readCookie('XSRF-TOKEN') || envelope.data?.token || '';
}

export async function requestWithCsrf<T>(
  method: 'POST' | 'PUT' | 'DELETE',
  url: string,
  body?: unknown
): Promise<ApiEnvelope<T>> {
  const send = async (csrfToken: string) => {
    const headers: Record<string, string> = {};
    if (body !== undefined) {
      headers['Content-Type'] = 'application/json';
    }
    if (csrfToken) {
      headers['X-XSRF-TOKEN'] = csrfToken;
    }
    return fetch(url, {
      method,
      credentials: 'same-origin',
      headers,
      body: body !== undefined ? JSON.stringify(body) : undefined,
    });
  };

  let csrfToken = await fetchCsrfToken(false);
  let response = await send(csrfToken);

  // If CSRF cookie rotated or expired, refresh token once and retry cleanly
  if (response.status === 403) {
    const cloned = response.clone();
    try {
      const errPayload = (await cloned.json()) as ApiEnvelope<unknown>;
      if (errPayload?.errorCode === 'CSRF_TOKEN_INVALID') {
        csrfToken = await fetchCsrfToken(true);
        response = await send(csrfToken);
      }
    } catch {
      // Fall through to standard envelope error handling
    }
  }

  return parseJsonEnvelope<T>(response);
}

export async function requestStudentOtp(email: string): Promise<{
  data: SendOtpResult;
  message: string;
}> {
  const envelope = await requestWithCsrf<SendOtpResult>('POST', '/api/auth/send-otp', { email });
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
  const envelope = await requestWithCsrf<VerifyOtpResult>('POST', '/api/auth/verify-otp', {
    email: params.email,
    otpCode: params.otpCode,
    fullName: params.fullName?.trim() || undefined,
  });

  const { token: _unused, ...user } = envelope.data as VerifyOtpResult;
  return {
    user,
    message: envelope.message,
  };
}

export async function logoutStudentSession(): Promise<void> {
  await requestWithCsrf<{ loggedOut: boolean }>('POST', '/api/auth/logout');
}

export async function fetchCurrentSession(): Promise<AuthSessionUser> {
  const response = await fetch('/api/auth/me', {
    method: 'GET',
    credentials: 'same-origin',
  });

  const envelope = await parseJsonEnvelope<AuthSessionUser>(response);
  return envelope.data as AuthSessionUser;
}
