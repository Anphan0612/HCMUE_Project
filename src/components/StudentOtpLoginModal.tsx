import React, { useEffect, useId, useRef, useState } from 'react';
import { Mail, KeyRound, ShieldCheck, AlertCircle, CheckCircle2, X, LogOut, RefreshCw } from 'lucide-react';
import {
  AuthApiError,
  AuthSessionUser,
  fetchCurrentSession,
  logoutStudentSession,
  requestStudentOtp,
  verifyStudentOtp,
} from '../services/auth/authApi';

interface StudentOtpLoginModalProps {
  isOpen: boolean;
  onClose: () => void;
  sessionUser: AuthSessionUser | null;
  onAuthenticated: (user: AuthSessionUser) => void;
  onSignedOut: () => void;
}

type Step = 'email' | 'otp';

export const StudentOtpLoginModal: React.FC<StudentOtpLoginModalProps> = ({
  isOpen,
  onClose,
  sessionUser,
  onAuthenticated,
  onSignedOut,
}) => {
  const dialogRef = useRef<HTMLDialogElement>(null);
  const emailInputRef = useRef<HTMLInputElement>(null);
  const otpInputRef = useRef<HTMLInputElement>(null);

  const titleId = useId();
  const emailId = useId();
  const emailHelpId = useId();
  const fullNameId = useId();
  const otpId = useId();
  const otpHelpId = useId();
  const errorId = useId();

  const [step, setStep] = useState<Step>('email');
  const [email, setEmail] = useState('');
  const [normalizedEmail, setNormalizedEmail] = useState('');
  const [fullName, setFullName] = useState('');
  const [otpCode, setOtpCode] = useState('');
  const [expiresInSeconds, setExpiresInSeconds] = useState<number>(300);
  const [resendRemainingSeconds, setResendRemainingSeconds] = useState<number>(0);
  const [submitting, setSubmitting] = useState(false);
  const [resending, setResending] = useState(false);
  const [verifyingSession, setVerifyingSession] = useState(false);
  const [signingOut, setSigningOut] = useState(false);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);
  const [statusMessage, setStatusMessage] = useState<string | null>(null);

  // Sync native <dialog> showModal()/close() with React state
  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog) return;

    if (isOpen && !dialog.open) {
      dialog.showModal();
    } else if (!isOpen && dialog.open) {
      dialog.close();
    }
  }, [isOpen]);

  // Fallback light-dismiss for browsers without native <dialog closedby="any">
  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog || 'closedBy' in HTMLDialogElement.prototype) return;

    const isOutside = (e: PointerEvent) => {
      const rect = dialog.getBoundingClientRect();
      return (
        e.clientX < rect.left ||
        e.clientX > rect.right ||
        e.clientY < rect.top ||
        e.clientY > rect.bottom
      );
    };

    let pressedOutside = false;
    const onPointerDown = (e: PointerEvent) => {
      pressedOutside = isOutside(e);
    };
    const onPointerUp = (e: PointerEvent) => {
      if (pressedOutside && isOutside(e)) {
        dialog.close();
      }
      pressedOutside = false;
    };

    dialog.addEventListener('pointerdown', onPointerDown);
    dialog.addEventListener('pointerup', onPointerUp);
    return () => {
      dialog.removeEventListener('pointerdown', onPointerDown);
      dialog.removeEventListener('pointerup', onPointerUp);
    };
  }, []);

  // Move focus to the OTP field when advancing to step 2
  useEffect(() => {
    if (isOpen && !sessionUser && step === 'otp') {
      requestAnimationFrame(() => otpInputRef.current?.focus());
    }
  }, [isOpen, sessionUser, step]);

  // 1-second resend cooldown ticker (not inside aria-live to avoid per-second screen-reader spam)
  useEffect(() => {
    if (resendRemainingSeconds <= 0) return;
    const timer = window.setInterval(() => {
      setResendRemainingSeconds((prev) => (prev > 1 ? prev - 1 : 0));
    }, 1000);
    return () => window.clearInterval(timer);
  }, [resendRemainingSeconds > 0]);

  const handleDialogClose = () => {
    const dialog = dialogRef.current;
    if (dialog) {
      dialog.returnValue = '';
    }
    onClose();
  };

  const handleSendOtp = async (e: React.FormEvent<HTMLFormElement>) => {
    e.preventDefault();
    const trimmed = email.trim();
    if (!trimmed) {
      setErrorMessage('Vui lòng nhập email sinh viên @student.hcmue.edu.vn.');
      emailInputRef.current?.focus();
      return;
    }

    setSubmitting(true);
    setErrorMessage(null);
    setStatusMessage(null);

    try {
      const result = await requestStudentOtp(trimmed);
      setNormalizedEmail(result.data.email);
      setExpiresInSeconds(result.data.expiresInSeconds);
      setResendRemainingSeconds(result.data.resendCooldownSeconds ?? 60);
      setOtpCode('');
      setStep('otp');
      setStatusMessage(result.message);
    } catch (err) {
      if (err instanceof AuthApiError) {
        setErrorMessage(err.message);
      } else {
        setErrorMessage('Không thể kết nối máy chủ xác thực (/api/auth/send-otp).');
      }
      emailInputRef.current?.focus();
    } finally {
      setSubmitting(false);
    }
  };

  const handleResendOtp = async () => {
    const targetEmail = (normalizedEmail || email).trim();
    if (!targetEmail || resending || submitting || resendRemainingSeconds > 0) {
      return;
    }

    setResending(true);
    setErrorMessage(null);
    setStatusMessage(null);

    try {
      const result = await requestStudentOtp(targetEmail);
      setNormalizedEmail(result.data.email);
      setExpiresInSeconds(result.data.expiresInSeconds);
      setResendRemainingSeconds(result.data.resendCooldownSeconds ?? 60);
      setOtpCode('');
      setStatusMessage('Đã gửi mã OTP mới. Mã trước đó đã bị vô hiệu hóa.');
      requestAnimationFrame(() => otpInputRef.current?.focus());
    } catch (err) {
      if (err instanceof AuthApiError) {
        setErrorMessage(err.message);
      } else {
        setErrorMessage('Không thể kết nối máy chủ xác thực (/api/auth/send-otp).');
      }
    } finally {
      setResending(false);
    }
  };

  const handleVerifyOtp = async (e: React.FormEvent<HTMLFormElement>) => {
    e.preventDefault();
    const cleanedOtp = otpCode.trim();
    if (!/^\d{6}$/.test(cleanedOtp)) {
      setErrorMessage('Mã OTP phải gồm đúng 6 chữ số.');
      otpInputRef.current?.focus();
      return;
    }

    setSubmitting(true);
    setErrorMessage(null);
    setStatusMessage(null);

    try {
      const result = await verifyStudentOtp({
        email: normalizedEmail || email.trim(),
        otpCode: cleanedOtp,
        fullName: fullName.trim() || undefined,
      });
      setStatusMessage(result.message);
      setOtpCode('');
      onAuthenticated(result.user);
    } catch (err) {
      if (err instanceof AuthApiError) {
        setErrorMessage(err.message);
      } else {
        setErrorMessage('Không thể kết nối máy chủ xác thực (/api/auth/verify-otp).');
      }
      otpInputRef.current?.focus();
    } finally {
      setSubmitting(false);
    }
  };

  const handleCheckSession = async () => {
    setVerifyingSession(true);
    setErrorMessage(null);
    setStatusMessage(null);
    try {
      const fresh = await fetchCurrentSession();
      onAuthenticated(fresh);
      setStatusMessage('Phiên đăng nhập hợp lệ (/api/auth/me → 200 OK).');
    } catch (err) {
      if (err instanceof AuthApiError) {
        if (err.status === 401) {
          onSignedOut();
        }
        setErrorMessage(err.message);
      } else {
        setErrorMessage('Không thể kiểm tra phiên với máy chủ.');
      }
    } finally {
      setVerifyingSession(false);
    }
  };

  const handleSignOut = async () => {
    setSigningOut(true);
    setErrorMessage(null);
    setStatusMessage(null);
    try {
      await logoutStudentSession();
    } catch {
      // Clear local UI session even if the server cookie already expired
    } finally {
      setSigningOut(false);
    }
    setStep('email');
    setOtpCode('');
    setResendRemainingSeconds(0);
    setStatusMessage('Đã đăng xuất khỏi phiên hiện tại.');
    onSignedOut();
  };

  return (
    <dialog
      ref={dialogRef}
      {...({ closedby: 'any' } as Record<string, string>)}
      aria-labelledby={titleId}
      onClose={handleDialogClose}
      className="m-auto w-[min(92vw,28rem)] rounded-2xl border border-slate-200 bg-white p-0 text-slate-900 shadow-2xl"
    >
      <div className="flex items-start justify-between gap-4 border-b border-slate-200 px-6 py-4">
        <div className="flex items-center gap-2.5">
          <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-lg bg-indigo-950 text-amber-400">
            <ShieldCheck className="h-5 w-5" aria-hidden="true" />
          </div>
          <div>
            <h1 id={titleId} className="text-lg font-bold text-slate-900 leading-tight">
              {sessionUser ? 'Phiên đăng nhập sinh viên' : 'Đăng nhập bằng OTP sinh viên'}
            </h1>
            <p className="text-xs text-slate-500">
              Dự án cá nhân NCKH · Chế độ mô phỏng
            </p>
          </div>
        </div>
        <button
          type="button"
          onClick={() => dialogRef.current?.close()}
          aria-label="Đóng hộp thoại đăng nhập"
          className="rounded-lg p-1.5 text-slate-500 hover:bg-slate-100 hover:text-slate-900"
        >
          <X className="h-5 w-5" aria-hidden="true" />
        </button>
      </div>

      <div className="space-y-4 px-6 py-5">
        <p className="rounded-lg border border-amber-200 bg-amber-50 px-3.5 py-2.5 text-xs text-amber-900">
          OTP gửi đến <strong>@student.hcmue.edu.vn</strong> chỉ xác minh quyền truy cập hộp thư tại thời điểm đăng nhập; không phải hệ thống chính thức của Trường/Khoa và không tự suy đoán MSSV hay trạng thái sinh viên.
        </p>

        {errorMessage && (
          <div
            id={errorId}
            role="alert"
            className="flex items-start gap-2 rounded-lg border border-red-200 bg-red-50 px-3.5 py-2.5 text-sm text-red-800"
          >
            <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-red-600" aria-hidden="true" />
            <span>{errorMessage}</span>
          </div>
        )}

        {statusMessage && (
          <div
            role="status"
            aria-live="polite"
            className="flex items-start gap-2 rounded-lg border border-emerald-200 bg-emerald-50 px-3.5 py-2.5 text-sm text-emerald-900"
          >
            <CheckCircle2 className="mt-0.5 h-4 w-4 shrink-0 text-emerald-600" aria-hidden="true" />
            <span>{statusMessage}</span>
          </div>
        )}

        {sessionUser ? (
          <div className="space-y-4">
            <dl className="divide-y divide-slate-100 rounded-xl border border-slate-200 bg-slate-50 text-sm">
              <div className="flex justify-between gap-3 px-4 py-2.5">
                <dt className="text-slate-500">Email đã xác thực</dt>
                <dd className="font-medium text-slate-900 break-all text-right">{sessionUser.email}</dd>
              </div>
              <div className="flex justify-between gap-3 px-4 py-2.5">
                <dt className="text-slate-500">Tên hiển thị</dt>
                <dd className="font-medium text-slate-900">{sessionUser.fullName}</dd>
              </div>
              <div className="flex justify-between gap-3 px-4 py-2.5">
                <dt className="text-slate-500">Vai trò / Mức xác thực</dt>
                <dd className="font-medium text-slate-900">
                  {sessionUser.role} · Cấp {sessionUser.trustLevel}
                </dd>
              </div>
            </dl>

            <div className="flex flex-wrap items-center justify-end gap-2">
              <button
                type="button"
                onClick={handleCheckSession}
                disabled={verifyingSession}
                className="inline-flex min-h-11 items-center gap-1.5 rounded-lg border border-slate-300 bg-white px-4 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50 disabled:opacity-60"
              >
                <RefreshCw className={`h-4 w-4 ${verifyingSession ? 'animate-spin' : ''}`} aria-hidden="true" />
                Kiểm tra /api/auth/me
              </button>
              <button
                type="button"
                onClick={handleSignOut}
                disabled={signingOut || verifyingSession}
                className="inline-flex min-h-11 items-center gap-1.5 rounded-lg bg-red-600 px-4 py-2 text-sm font-medium text-white hover:bg-red-700 disabled:opacity-60"
              >
                <LogOut className="h-4 w-4" aria-hidden="true" />
                {signingOut ? 'Đang đăng xuất...' : 'Đăng xuất'}
              </button>
            </div>
          </div>
        ) : step === 'email' ? (
          <form onSubmit={handleSendOtp} method="POST" action="/api/auth/send-otp" className="space-y-4" noValidate>
            <div className="space-y-1.5">
              <label htmlFor={emailId} className="block text-sm font-medium text-slate-800">
                Email sinh viên <span aria-hidden="true" className="text-red-600">*</span>
              </label>
              <div className="relative">
                <Mail className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-slate-400" aria-hidden="true" />
                <input
                  ref={emailInputRef}
                  id={emailId}
                  name="email"
                  type="email"
                  required
                  autoFocus
                  autoComplete="email"
                  autoCorrect="off"
                  autoCapitalize="none"
                  spellCheck={false}
                  enterKeyHint="next"
                  value={email}
                  onChange={(e) => {
                    setEmail(e.target.value);
                    if (errorMessage) setErrorMessage(null);
                  }}
                  aria-invalid={Boolean(errorMessage)}
                  aria-describedby={errorMessage ? `${emailHelpId} ${errorId}` : emailHelpId}
                  placeholder="tenban@student.hcmue.edu.vn"
                  className="min-h-12 w-full rounded-lg border border-slate-300 bg-white py-2.5 pl-10 pr-3.5 text-base text-slate-900 placeholder:text-slate-400 focus-visible:outline-2 focus-visible:outline-offset-1 focus-visible:outline-indigo-700"
                />
              </div>
              <p id={emailHelpId} className="text-xs text-slate-500">
                Chỉ chấp nhận địa chỉ kết thúc bằng <code>@student.hcmue.edu.vn</code> (tối đa 5 lần gửi/giờ).
              </p>
            </div>

            <div className="flex items-center justify-end gap-2 pt-1">
              <button
                type="button"
                onClick={() => dialogRef.current?.close()}
                className="min-h-11 rounded-lg border border-slate-300 px-4 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50"
              >
                Hủy
              </button>
              <button
                type="submit"
                disabled={submitting}
                className="min-h-11 rounded-lg bg-indigo-950 px-5 py-2 text-sm font-medium text-white hover:bg-indigo-900 disabled:opacity-60"
              >
                {submitting ? 'Đang gửi OTP...' : 'Gửi mã OTP'}
              </button>
            </div>
          </form>
        ) : (
          <form onSubmit={handleVerifyOtp} method="POST" action="/api/auth/verify-otp" className="space-y-4" noValidate>
            <div className="rounded-lg bg-slate-50 px-3.5 py-2 text-xs text-slate-700">
              Đang xác thực cho <strong>{normalizedEmail}</strong> (hiệu lực {Math.floor(expiresInSeconds / 60)} phút, tối đa 3 lần nhập sai).
            </div>

            <div className="space-y-1.5">
              <label htmlFor={otpId} className="block text-sm font-medium text-slate-800">
                Mã OTP 6 chữ số <span aria-hidden="true" className="text-red-600">*</span>
              </label>
              <div className="relative">
                <KeyRound className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-slate-400" aria-hidden="true" />
                <input
                  ref={otpInputRef}
                  id={otpId}
                  name="otpCode"
                  type="text"
                  inputMode="numeric"
                  autoComplete="one-time-code"
                  autoCorrect="off"
                  autoCapitalize="none"
                  spellCheck={false}
                  enterKeyHint="done"
                  pattern="\d{6}"
                  maxLength={6}
                  required
                  value={otpCode}
                  onChange={(e) => {
                    setOtpCode(e.target.value.replace(/\D/g, '').slice(0, 6));
                    if (errorMessage) setErrorMessage(null);
                  }}
                  aria-invalid={Boolean(errorMessage)}
                  aria-describedby={errorMessage ? `${otpHelpId} ${errorId}` : otpHelpId}
                  placeholder="Nhập 6 chữ số"
                  className="min-h-12 w-full rounded-lg border border-slate-300 bg-white py-2.5 pl-10 pr-3.5 font-mono text-base tracking-[0.25em] text-slate-900 placeholder:tracking-normal placeholder:font-sans placeholder:text-slate-400 focus-visible:outline-2 focus-visible:outline-offset-1 focus-visible:outline-indigo-700"
                />
              </div>
              <p id={otpHelpId} className="text-xs text-slate-500">
                Kiểm tra hộp thư (hoặc Mailpit <code>http://localhost:8025</code> ở môi trường dev).
              </p>
            </div>

            <div className="space-y-1.5">
              <label htmlFor={fullNameId} className="block text-sm font-medium text-slate-800">
                Tên hiển thị (tùy chọn)
              </label>
              <input
                id={fullNameId}
                name="fullName"
                type="text"
                autoComplete="name"
                maxLength={100}
                value={fullName}
                onChange={(e) => setFullName(e.target.value)}
                placeholder="Nguyễn Văn A"
                className="min-h-12 w-full rounded-lg border border-slate-300 bg-white px-3.5 py-2.5 text-base text-slate-900 placeholder:text-slate-400 focus-visible:outline-2 focus-visible:outline-offset-1 focus-visible:outline-indigo-700"
              />
            </div>

            <div className="flex flex-wrap items-center justify-between gap-2 pt-1">
              <div className="flex flex-wrap items-center gap-1.5">
                <button
                  type="button"
                  onClick={() => {
                    setStep('email');
                    setErrorMessage(null);
                    setStatusMessage(null);
                  }}
                  className="min-h-11 rounded-lg px-3 py-2 text-sm font-medium text-slate-600 hover:bg-slate-100 hover:text-slate-900"
                >
                  Đổi email
                </button>
                <button
                  type="button"
                  onClick={handleResendOtp}
                  disabled={resending || submitting || resendRemainingSeconds > 0}
                  className="min-h-11 rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50 disabled:cursor-not-allowed disabled:opacity-60"
                >
                  {resending
                    ? 'Đang gửi lại...'
                    : resendRemainingSeconds > 0
                      ? `Gửi mã mới (${resendRemainingSeconds}s)`
                      : 'Gửi mã mới'}
                </button>
              </div>
              <button
                type="submit"
                disabled={submitting || resending}
                className="min-h-11 rounded-lg bg-indigo-950 px-5 py-2 text-sm font-medium text-white hover:bg-indigo-900 disabled:opacity-60"
              >
                {submitting ? 'Đang xác minh...' : 'Xác minh & Đăng nhập'}
              </button>
            </div>
          </form>
        )}
      </div>
    </dialog>
  );
};
