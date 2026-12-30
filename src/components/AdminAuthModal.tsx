import React, { useEffect, useId, useRef, useState } from 'react';
import { AlertCircle, CheckCircle2, KeyRound, ShieldAlert, ShieldCheck, X } from 'lucide-react';
import { AuthApiError, AuthSessionUser } from '../services/auth/authApi';
import {
  AdminMfaSetupData,
  adminPasswordLogin,
  beginAdminMfaSetup,
  confirmAdminMfa,
  recoverAdminMfa,
  verifyAdminMfa,
} from '../services/admin/adminApi';

interface AdminAuthModalProps {
  isOpen: boolean;
  onClose: () => void;
  sessionUser: AuthSessionUser | null;
  onSessionUpdated: (user: AuthSessionUser | null) => void;
  onAdminReady: (user: AuthSessionUser) => void;
}

type Step = 'login' | 'setup' | 'verify' | 'recovery' | 'recovery-display';

export const AdminAuthModal: React.FC<AdminAuthModalProps> = ({
  isOpen,
  onClose,
  sessionUser,
  onSessionUpdated,
  onAdminReady,
}) => {
  const dialogRef = useRef<HTMLDialogElement>(null);
  const titleId = useId();
  const emailId = useId();
  const passwordId = useId();
  const codeId = useId();

  const [step, setStep] = useState<Step>('login');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [code, setCode] = useState('');
  const [setupData, setSetupData] = useState<AdminMfaSetupData | null>(null);
  const [recoveryCodes, setRecoveryCodes] = useState<string[]>([]);
  const [pendingReadyUser, setPendingReadyUser] = useState<AuthSessionUser | null>(null);
  const [busy, setBusy] = useState(false);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);
  const [infoMessage, setInfoMessage] = useState<string | null>(null);

  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog) return;
    if (isOpen && !dialog.open) {
      dialog.showModal();
    } else if (!isOpen && dialog.open) {
      dialog.close();
    }
  }, [isOpen]);

  useEffect(() => {
    if (!isOpen) return;
    setErrorMessage(null);
    setInfoMessage(null);
    setCode('');
  }, [isOpen]);

  useEffect(() => {
    if (!isOpen) return;
    if (sessionUser?.role === 'ADMIN' && !sessionUser.mfaVerified) {
      setStep(sessionUser.mfaEnrolled ? 'verify' : 'setup');
    } else if (!sessionUser || sessionUser.role !== 'ADMIN') {
      setSetupData(null);
      setRecoveryCodes([]);
      setPendingReadyUser(null);
      setStep('login');
    } else if (recoveryCodes.length === 0) {
      setStep('login');
    }
  }, [isOpen, sessionUser?.role, sessionUser?.mfaVerified, sessionUser?.mfaEnrolled, recoveryCodes.length]);

  const handleClose = () => {
    setPassword('');
    setCode('');
    setSetupData(null);
    setRecoveryCodes([]);
    setPendingReadyUser(null);
    setStep('login');
    setErrorMessage(null);
    setInfoMessage(null);
    onClose();
  };

  const handleLogin = async (e: React.FormEvent) => {
    e.preventDefault();
    setBusy(true);
    setErrorMessage(null);
    setInfoMessage(null);
    setSetupData(null);
    setRecoveryCodes([]);
    setPendingReadyUser(null);
    try {
      const { data, message } = await adminPasswordLogin(email, password);
      setPassword('');
      onSessionUpdated(data);
      setInfoMessage(message);
      setStep(data.mfaEnrolled ? 'verify' : 'setup');
    } catch (err) {
      setErrorMessage(err instanceof AuthApiError ? err.message : 'Đăng nhập quản trị thất bại.');
    } finally {
      setBusy(false);
    }
  };

  const handleMfaError = (err: unknown, fallback: string) => {
    if (err instanceof AuthApiError && err.status === 401 && (err.errorCode === 'UNAUTHORIZED' || err.errorCode === 'ACCOUNT_LOCKED')) {
      setCode('');
      setSetupData(null);
      onSessionUpdated(null);
      setStep('login');
      setErrorMessage('Phiên đăng nhập quản trị đã hết hạn. Vui lòng đăng nhập lại.');
      return;
    }
    setErrorMessage(err instanceof AuthApiError ? err.message : fallback);
  };

  const handleStartSetup = async () => {
    setBusy(true);
    setErrorMessage(null);
    try {
      const data = await beginAdminMfaSetup();
      setSetupData(data);
      setInfoMessage('Nhập khóa Base32 vào ứng dụng xác thực (Google/Microsoft Authenticator), sau đó xác nhận mã 6 số.');
    } catch (err) {
      handleMfaError(err, 'Không thể khởi tạo MFA/TOTP.');
    } finally {
      setBusy(false);
    }
  };

  const handleConfirmSetup = async (e: React.FormEvent) => {
    e.preventDefault();
    setBusy(true);
    setErrorMessage(null);
    try {
      const result = await confirmAdminMfa(code);
      setCode('');
      setSetupData(null);
      setRecoveryCodes(result.recoveryCodes);
      setPendingReadyUser(result.user);
      onSessionUpdated(result.user);
      setStep('recovery-display');
    } catch (err) {
      handleMfaError(err, 'Xác nhận mã TOTP thất bại.');
    } finally {
      setBusy(false);
    }
  };

  const handleVerifyTotp = async (e: React.FormEvent) => {
    e.preventDefault();
    setBusy(true);
    setErrorMessage(null);
    try {
      const verifiedUser = await verifyAdminMfa(code);
      setCode('');
      onSessionUpdated(verifiedUser);
      onAdminReady(verifiedUser);
    } catch (err) {
      handleMfaError(err, 'Xác minh mã TOTP thất bại.');
    } finally {
      setBusy(false);
    }
  };

  const handleRecover = async (e: React.FormEvent) => {
    e.preventDefault();
    setBusy(true);
    setErrorMessage(null);
    try {
      const result = await recoverAdminMfa(code);
      setCode('');
      onSessionUpdated(result.user);
      onAdminReady(result.user);
    } catch (err) {
      handleMfaError(err, 'Mã khôi phục không hợp lệ.');
    } finally {
      setBusy(false);
    }
  };

  return (
    <dialog
      ref={dialogRef}
      aria-labelledby={titleId}
      onCancel={(e) => {
        e.preventDefault();
        handleClose();
      }}
      className="m-auto w-full max-w-md rounded-2xl border border-slate-200 bg-white p-0 shadow-2xl backdrop:bg-slate-900/60"
    >
      <div className="flex items-center justify-between border-b border-slate-200 px-5 py-4 bg-slate-900 text-white rounded-t-2xl">
        <div className="flex items-center gap-2.5">
          <ShieldCheck className="w-5 h-5 text-amber-400" aria-hidden="true" />
          <h2 id={titleId} className="text-base font-bold">
            Cổng quản trị &amp; MFA/TOTP
          </h2>
        </div>
        <button
          type="button"
          onClick={handleClose}
          className="rounded-lg p-1 text-slate-300 hover:bg-slate-800 hover:text-white"
          aria-label="Đóng cửa sổ quản trị"
        >
          <X className="w-5 h-5" />
        </button>
      </div>

      <div className="p-5 space-y-4">
        {errorMessage && (
          <div role="alert" className="flex items-start gap-2 rounded-lg border border-red-200 bg-red-50 p-3 text-xs text-red-800">
            <AlertCircle className="w-4 h-4 shrink-0 mt-0.5" aria-hidden="true" />
            <span>{errorMessage}</span>
          </div>
        )}

        {infoMessage && (
          <div role="status" className="flex items-start gap-2 rounded-lg border border-indigo-200 bg-indigo-50 p-3 text-xs text-indigo-900">
            <CheckCircle2 className="w-4 h-4 shrink-0 mt-0.5" aria-hidden="true" />
            <span>{infoMessage}</span>
          </div>
        )}

        {step === 'login' && (
          <form onSubmit={handleLogin} className="space-y-4">
            <p className="text-xs text-slate-600">
              Kênh đăng nhập quản trị tách biệt hoàn toàn với OTP sinh viên và bắt buộc xác thực MFA/TOTP.
            </p>
            <div>
              <label htmlFor={emailId} className="block text-xs font-semibold text-slate-700 mb-1">
                Email quản trị
              </label>
              <input
                id={emailId}
                type="email"
                required
                autoComplete="username"
                value={email}
                onChange={(e) => setEmail(e.target.value)}
                className="w-full rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-indigo-600 focus:outline-none focus:ring-2 focus:ring-indigo-100"
              />
            </div>
            <div>
              <label htmlFor={passwordId} className="block text-xs font-semibold text-slate-700 mb-1">
                Mật khẩu
              </label>
              <input
                id={passwordId}
                type="password"
                required
                autoComplete="current-password"
                value={password}
                onChange={(e) => setPassword(e.target.value)}
                className="w-full rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-indigo-600 focus:outline-none focus:ring-2 focus:ring-indigo-100"
              />
            </div>
            <button
              type="submit"
              disabled={busy}
              className="w-full rounded-lg bg-slate-900 px-4 py-2.5 text-sm font-semibold text-white hover:bg-slate-800 disabled:opacity-60"
            >
              {busy ? 'Đang xác thực...' : 'Tiếp tục sang bước MFA'}
            </button>
          </form>
        )}

        {step === 'setup' && (
          <div className="space-y-4">
            <p className="text-xs text-slate-600">
              Tài khoản quản trị bắt buộc kích hoạt ứng dụng xác thực TOTP (Google Authenticator / Microsoft Authenticator) trước khi truy cập API quản trị.
            </p>
            {!setupData ? (
              <button
                type="button"
                disabled={busy}
                onClick={handleStartSetup}
                className="w-full rounded-lg bg-indigo-950 px-4 py-2.5 text-sm font-semibold text-white hover:bg-indigo-900 disabled:opacity-60"
              >
                {busy ? 'Đang tạo khóa...' : 'Tạo khóa thiết lập TOTP'}
              </button>
            ) : (
              <form onSubmit={handleConfirmSetup} className="space-y-3">
                <div className="rounded-lg border border-slate-200 bg-slate-50 p-3 space-y-2 text-xs">
                  <div className="font-semibold text-slate-800">Khóa thủ công (Base32):</div>
                  <code className="block break-all rounded bg-white px-2.5 py-1.5 font-mono text-sm font-bold text-indigo-950 border border-slate-200">
                    {setupData.base32Secret}
                  </code>
                  <div className="text-slate-500">
                    Issuer: <span className="font-medium text-slate-700">{setupData.issuer}</span> · Tài khoản:{' '}
                    <span className="font-medium text-slate-700">{setupData.accountEmail}</span>
                  </div>
                </div>
                <div>
                  <label htmlFor={codeId} className="block text-xs font-semibold text-slate-700 mb-1">
                    Mã xác thực 6 số từ ứng dụng
                  </label>
                  <input
                    id={codeId}
                    type="text"
                    inputMode="numeric"
                    autoComplete="one-time-code"
                    required
                    placeholder="000000"
                    value={code}
                    onChange={(e) => setCode(e.target.value)}
                    className="w-full rounded-lg border border-slate-300 px-3 py-2 text-center font-mono text-lg tracking-widest focus:border-indigo-600 focus:outline-none focus:ring-2 focus:ring-indigo-100"
                  />
                </div>
                <button
                  type="submit"
                  disabled={busy}
                  className="w-full rounded-lg bg-emerald-700 px-4 py-2.5 text-sm font-semibold text-white hover:bg-emerald-800 disabled:opacity-60"
                >
                  {busy ? 'Đang kích hoạt...' : 'Xác nhận & kích hoạt MFA'}
                </button>
              </form>
            )}
          </div>
        )}

        {step === 'verify' && (
          <form onSubmit={handleVerifyTotp} className="space-y-4">
            <div className="flex items-center gap-2 text-xs font-medium text-slate-700">
              <KeyRound className="w-4 h-4 text-indigo-700" aria-hidden="true" />
              <span>Nhập mã TOTP 6 số để mở phiên quản trị.</span>
            </div>
            <div>
              <label htmlFor={codeId} className="block text-xs font-semibold text-slate-700 mb-1">
                Mã TOTP (6 số)
              </label>
              <input
                id={codeId}
                type="text"
                inputMode="numeric"
                autoComplete="one-time-code"
                required
                placeholder="000000"
                value={code}
                onChange={(e) => setCode(e.target.value)}
                className="w-full rounded-lg border border-slate-300 px-3 py-2 text-center font-mono text-lg tracking-widest focus:border-indigo-600 focus:outline-none focus:ring-2 focus:ring-indigo-100"
              />
            </div>
            <button
              type="submit"
              disabled={busy}
              className="w-full rounded-lg bg-indigo-950 px-4 py-2.5 text-sm font-semibold text-white hover:bg-indigo-900 disabled:opacity-60"
            >
              {busy ? 'Đang xác minh...' : 'Xác minh MFA'}
            </button>
            <button
              type="button"
              onClick={() => {
                setCode('');
                setErrorMessage(null);
                setInfoMessage(null);
                setStep('recovery');
              }}
              className="w-full text-xs font-medium text-slate-600 hover:text-indigo-900 underline"
            >
              Mất thiết bị TOTP? Dùng mã khôi phục một lần
            </button>
          </form>
        )}

        {step === 'recovery' && (
          <form onSubmit={handleRecover} className="space-y-4">
            <p className="text-xs text-slate-600">
              Mỗi mã khôi phục (XXXX-XXXX) chỉ sử dụng được đúng một lần.
            </p>
            <div>
              <label htmlFor={codeId} className="block text-xs font-semibold text-slate-700 mb-1">
                Mã khôi phục
              </label>
              <input
                id={codeId}
                type="text"
                required
                placeholder="XXXX-XXXX"
                value={code}
                onChange={(e) => setCode(e.target.value)}
                className="w-full rounded-lg border border-slate-300 px-3 py-2 text-center font-mono text-base uppercase tracking-wider focus:border-indigo-600 focus:outline-none focus:ring-2 focus:ring-indigo-100"
              />
            </div>
            <button
              type="submit"
              disabled={busy}
              className="w-full rounded-lg bg-amber-600 px-4 py-2.5 text-sm font-semibold text-white hover:bg-amber-700 disabled:opacity-60"
            >
              {busy ? 'Đang kiểm tra...' : 'Xác thực bằng mã khôi phục'}
            </button>
            <button
              type="button"
              onClick={() => {
                setCode('');
                setErrorMessage(null);
                setInfoMessage(null);
                setStep('verify');
              }}
              className="w-full text-xs font-medium text-slate-600 hover:text-indigo-900 underline"
            >
              Quay lại nhập mã TOTP
            </button>
          </form>
        )}

        {step === 'recovery-display' && (
          <div className="space-y-4">
            <div className="flex items-start gap-2 rounded-lg border border-amber-300 bg-amber-50 p-3 text-xs text-amber-950">
              <ShieldAlert className="w-4 h-4 shrink-0 mt-0.5 text-amber-700" aria-hidden="true" />
              <span>
                8 mã khôi phục này <strong>chỉ hiển thị duy nhất một lần</strong>. Hãy lưu vào trình quản lý mật khẩu an toàn ngay bây giờ.
              </span>
            </div>
            <div className="grid grid-cols-2 gap-2 rounded-lg border border-slate-200 bg-slate-50 p-3 font-mono text-sm font-semibold text-slate-900">
              {recoveryCodes.map((rc) => (
                <div key={rc} className="rounded bg-white px-2.5 py-1.5 text-center border border-slate-200">
                  {rc}
                </div>
              ))}
            </div>
            <button
              type="button"
              onClick={() => {
                const user = pendingReadyUser;
                setRecoveryCodes([]);
                setPendingReadyUser(null);
                setStep('login');
                setErrorMessage(null);
                setInfoMessage(null);
                if (user) {
                  onAdminReady(user);
                } else {
                  handleClose();
                }
              }}
              className="w-full rounded-lg bg-emerald-700 px-4 py-2.5 text-sm font-semibold text-white hover:bg-emerald-800"
            >
              Tôi đã lưu mã khôi phục — Mở bảng quản trị
            </button>
          </div>
        )}
      </div>
    </dialog>
  );
};
