import React, { useCallback, useEffect, useId, useRef, useState } from 'react';
import { AlertCircle, History, Lock, RefreshCw, ShieldCheck, Unlock, Users, X } from 'lucide-react';
import { AuthApiError, AuthSessionUser } from '../services/auth/authApi';
import {
  AdminUserSummary,
  AuditLogEntry,
  fetchAdminAuditLogs,
  fetchAdminUsers,
  lockUserAccount,
  regenerateAdminRecoveryCodes,
  unlockUserAccount,
} from '../services/admin/adminApi';

interface AdminManagementPanelProps {
  isOpen: boolean;
  onClose: () => void;
  sessionUser: AuthSessionUser | null;
  onMfaOrSessionLost: (reason: 'session-expired' | 'mfa-required') => void;
}

type Tab = 'users' | 'audit' | 'recovery';

export const AdminManagementPanel: React.FC<AdminManagementPanelProps> = ({
  isOpen,
  onClose,
  sessionUser,
  onMfaOrSessionLost,
}) => {
  const dialogRef = useRef<HTMLDialogElement>(null);
  const titleId = useId();
  const [tab, setTab] = useState<Tab>('users');
  const [users, setUsers] = useState<AdminUserSummary[]>([]);
  const [auditLogs, setAuditLogs] = useState<AuditLogEntry[]>([]);
  const [search, setSearch] = useState('');
  const [reasonByUser, setReasonByUser] = useState<Record<number, string>>({});
  const [totpCode, setTotpCode] = useState('');
  const [newRecoveryCodes, setNewRecoveryCodes] = useState<string[]>([]);
  const [loading, setLoading] = useState(false);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);
  const [statusMessage, setStatusMessage] = useState<string | null>(null);

  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog) return;
    if (isOpen && !dialog.open) {
      dialog.showModal();
    } else if (!isOpen && dialog.open) {
      dialog.close();
    }
  }, [isOpen]);

  const handleApiError = useCallback(
    (err: unknown, fallback: string) => {
      if (err instanceof AuthApiError) {
        if (err.status === 401 && (err.errorCode === 'UNAUTHORIZED' || err.errorCode === 'ACCOUNT_LOCKED')) {
          setNewRecoveryCodes([]);
          onMfaOrSessionLost('session-expired');
          return;
        }
        if (err.errorCode === 'MFA_REQUIRED') {
          setNewRecoveryCodes([]);
          onMfaOrSessionLost('mfa-required');
          return;
        }
        setErrorMessage(err.message);
      } else {
        setErrorMessage(fallback);
      }
    },
    [onMfaOrSessionLost]
  );

  const handleTabChange = (nextTab: Tab) => {
    setNewRecoveryCodes([]);
    setErrorMessage(null);
    setStatusMessage(null);
    setTab(nextTab);
  };

  const loadUsers = useCallback(async (query = '') => {
    setLoading(true);
    setErrorMessage(null);
    try {
      const result = await fetchAdminUsers({ page: 0, size: 30, search: query });
      setUsers(result.items);
    } catch (err) {
      handleApiError(err, 'Không thể tải danh sách tài khoản.');
    } finally {
      setLoading(false);
    }
  }, [handleApiError]);

  const loadAuditLogs = useCallback(async () => {
    setLoading(true);
    setErrorMessage(null);
    try {
      const result = await fetchAdminAuditLogs({ page: 0, size: 30 });
      setAuditLogs(result.items);
    } catch (err) {
      handleApiError(err, 'Không thể tải nhật ký kiểm toán.');
    } finally {
      setLoading(false);
    }
  }, [handleApiError]);

  useEffect(() => {
    if (!isOpen || sessionUser?.role !== 'ADMIN' || !sessionUser.mfaVerified) return;
    if (tab === 'users') {
      loadUsers();
    } else if (tab === 'audit') {
      loadAuditLogs();
    }
  }, [isOpen, tab, sessionUser?.role, sessionUser?.mfaVerified, loadUsers, loadAuditLogs]);

  const handleLockToggle = async (target: AdminUserSummary) => {
    const reason = (reasonByUser[target.id] || '').trim();
    if (reason.length < 3) {
      setErrorMessage('Vui lòng nhập lý do tối thiểu 3 ký tự trước khi khóa/mở khóa tài khoản.');
      return;
    }
    setLoading(true);
    setErrorMessage(null);
    setStatusMessage(null);
    try {
      if (target.accountStatus === 'ACTIVE') {
        await lockUserAccount(target.id, reason);
        setStatusMessage(`Đã khóa tài khoản ${target.email} và thu hồi toàn bộ phiên.`);
      } else {
        await unlockUserAccount(target.id, reason);
        setStatusMessage(`Đã mở khóa tài khoản ${target.email}.`);
      }
      setReasonByUser((prev) => ({ ...prev, [target.id]: '' }));
      await loadUsers(search);
    } catch (err) {
      handleApiError(err, 'Thao tác khóa/mở khóa thất bại.');
    } finally {
      setLoading(false);
    }
  };

  const handleRegenerateCodes = async (e: React.FormEvent) => {
    e.preventDefault();
    setLoading(true);
    setErrorMessage(null);
    setStatusMessage(null);
    try {
      const codes = await regenerateAdminRecoveryCodes(totpCode);
      setTotpCode('');
      setNewRecoveryCodes(codes);
      setStatusMessage('Đã tạo 8 mã khôi phục mới. Vui lòng lưu lại ngay (chỉ hiển thị một lần).');
    } catch (err) {
      handleApiError(err, 'Không thể tạo lại mã khôi phục.');
    } finally {
      setLoading(false);
    }
  };

  return (
    <dialog
      ref={dialogRef}
      aria-labelledby={titleId}
      onCancel={(e) => {
        e.preventDefault();
        setNewRecoveryCodes([]);
        onClose();
      }}
      className="m-auto w-full max-w-4xl rounded-2xl border border-slate-200 bg-white p-0 shadow-2xl backdrop:bg-slate-900/60"
    >
      <div className="flex items-center justify-between border-b border-slate-200 px-5 py-4 bg-slate-900 text-white rounded-t-2xl">
        <div className="flex items-center gap-2.5">
          <ShieldCheck className="w-5 h-5 text-amber-400" aria-hidden="true" />
          <div>
            <h2 id={titleId} className="text-base font-bold">
              Quản trị tài khoản &amp; Nhật ký bảo mật
            </h2>
            <p className="text-xs text-slate-300">{sessionUser?.email} (MFA đã xác thực)</p>
          </div>
        </div>
        <button
          type="button"
          onClick={() => {
            setNewRecoveryCodes([]);
            onClose();
          }}
          className="rounded-lg p-1 text-slate-300 hover:bg-slate-800 hover:text-white"
          aria-label="Đóng bảng quản trị"
        >
          <X className="w-5 h-5" />
        </button>
      </div>

      <div className="border-b border-slate-200 bg-slate-50 px-5 py-2 flex items-center gap-2">
        <button
          type="button"
          onClick={() => handleTabChange('users')}
          className={`inline-flex items-center gap-1.5 rounded-lg px-3 py-1.5 text-xs font-semibold ${
            tab === 'users' ? 'bg-indigo-950 text-white' : 'text-slate-700 hover:bg-slate-200'
          }`}
        >
          <Users className="w-3.5 h-3.5" aria-hidden="true" />
          Tài khoản
        </button>
        <button
          type="button"
          onClick={() => handleTabChange('audit')}
          className={`inline-flex items-center gap-1.5 rounded-lg px-3 py-1.5 text-xs font-semibold ${
            tab === 'audit' ? 'bg-indigo-950 text-white' : 'text-slate-700 hover:bg-slate-200'
          }`}
        >
          <History className="w-3.5 h-3.5" aria-hidden="true" />
          Audit logs
        </button>
        <button
          type="button"
          onClick={() => handleTabChange('recovery')}
          className={`inline-flex items-center gap-1.5 rounded-lg px-3 py-1.5 text-xs font-semibold ${
            tab === 'recovery' ? 'bg-indigo-950 text-white' : 'text-slate-700 hover:bg-slate-200'
          }`}
        >
          <RefreshCw className="w-3.5 h-3.5" aria-hidden="true" />
          Mã khôi phục MFA
        </button>
      </div>

      <div className="max-h-[70vh] overflow-y-auto p-5 space-y-4">
        {errorMessage && (
          <div role="alert" className="flex items-start gap-2 rounded-lg border border-red-200 bg-red-50 p-3 text-xs text-red-800">
            <AlertCircle className="w-4 h-4 shrink-0 mt-0.5" aria-hidden="true" />
            <span>{errorMessage}</span>
          </div>
        )}
        {statusMessage && (
          <div role="status" className="rounded-lg border border-emerald-200 bg-emerald-50 p-3 text-xs text-emerald-900">
            {statusMessage}
          </div>
        )}

        {tab === 'users' && (
          <div className="space-y-3">
            <form
              onSubmit={(e) => {
                e.preventDefault();
                loadUsers(search);
              }}
              className="flex gap-2"
            >
              <input
                type="search"
                value={search}
                onChange={(e) => setSearch(e.target.value)}
                placeholder="Tìm theo email, họ tên hoặc MSSV tự khai..."
                className="flex-1 rounded-lg border border-slate-300 px-3 py-2 text-xs focus:border-indigo-600 focus:outline-none"
              />
              <button
                type="submit"
                disabled={loading}
                className="rounded-lg bg-slate-900 px-4 py-2 text-xs font-semibold text-white hover:bg-slate-800 disabled:opacity-60"
              >
                Tìm
              </button>
            </form>

            <div className="overflow-x-auto rounded-lg border border-slate-200">
              <table className="min-w-full divide-y divide-slate-200 text-xs">
                <thead className="bg-slate-50 text-left text-slate-600">
                  <tr>
                    <th className="px-3 py-2 font-semibold">Email / Tên</th>
                    <th className="px-3 py-2 font-semibold">Vai trò</th>
                    <th className="px-3 py-2 font-semibold">Trạng thái</th>
                    <th className="px-3 py-2 font-semibold">Thao tác khóa / mở khóa</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100 bg-white">
                  {users.map((u) => (
                    <tr key={u.id}>
                      <td className="px-3 py-2">
                        <div className="font-semibold text-slate-900">{u.email}</div>
                        <div className="text-slate-500">{u.fullName}</div>
                      </td>
                      <td className="px-3 py-2 font-mono text-[11px]">{u.role}</td>
                      <td className="px-3 py-2">
                        <span
                          className={`inline-block rounded-full px-2 py-0.5 text-[11px] font-semibold ${
                            u.accountStatus === 'ACTIVE'
                              ? 'bg-emerald-100 text-emerald-800'
                              : 'bg-red-100 text-red-800'
                          }`}
                        >
                          {u.accountStatus}
                        </span>
                      </td>
                      <td className="px-3 py-2">
                        {u.role === 'ADMIN' ? (
                          <span className="text-slate-400 italic">Bảo vệ</span>
                        ) : (
                          <div className="flex items-center gap-2">
                            <input
                              type="text"
                              maxLength={500}
                              placeholder="Lý do (≥3 ký tự)"
                              value={reasonByUser[u.id] || ''}
                              onChange={(e) =>
                                setReasonByUser((prev) => ({ ...prev, [u.id]: e.target.value }))
                              }
                              className="w-40 rounded border border-slate-300 px-2 py-1 text-[11px]"
                            />
                            <button
                              type="button"
                              disabled={loading}
                              onClick={() => handleLockToggle(u)}
                              className={`inline-flex items-center gap-1 rounded px-2.5 py-1 text-[11px] font-semibold text-white disabled:opacity-60 ${
                                u.accountStatus === 'ACTIVE'
                                  ? 'bg-red-700 hover:bg-red-800'
                                  : 'bg-emerald-700 hover:bg-emerald-800'
                              }`}
                            >
                              {u.accountStatus === 'ACTIVE' ? (
                                <>
                                  <Lock className="w-3 h-3" aria-hidden="true" /> Khóa
                                </>
                              ) : (
                                <>
                                  <Unlock className="w-3 h-3" aria-hidden="true" /> Mở
                                </>
                              )}
                            </button>
                          </div>
                        )}
                      </td>
                    </tr>
                  ))}
                  {users.length === 0 && !loading && (
                    <tr>
                      <td colSpan={4} className="px-3 py-6 text-center text-slate-500">
                        Không có tài khoản phù hợp.
                      </td>
                    </tr>
                  )}
                </tbody>
              </table>
            </div>
          </div>
        )}

        {tab === 'audit' && (
          <div className="overflow-x-auto rounded-lg border border-slate-200">
            <table className="min-w-full divide-y divide-slate-200 text-xs">
              <thead className="bg-slate-50 text-left text-slate-600">
                <tr>
                  <th className="px-3 py-2 font-semibold">Thời gian</th>
                  <th className="px-3 py-2 font-semibold">Hành động</th>
                  <th className="px-3 py-2 font-semibold">Actor</th>
                  <th className="px-3 py-2 font-semibold">Target</th>
                  <th className="px-3 py-2 font-semibold">Lý do</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100 bg-white">
                {auditLogs.map((log) => (
                  <tr key={log.id}>
                    <td className="px-3 py-2 whitespace-nowrap text-slate-500">
                      {log.createdAt ? new Date(log.createdAt).toLocaleString('vi-VN') : '-'}
                    </td>
                    <td className="px-3 py-2 font-mono text-[11px] font-semibold text-indigo-950">
                      {log.action}
                    </td>
                    <td className="px-3 py-2">{log.actorEmail || '-'}</td>
                    <td className="px-3 py-2">{log.targetEmail || '-'}</td>
                    <td className="px-3 py-2 text-slate-600">{log.reason || '-'}</td>
                  </tr>
                ))}
                {auditLogs.length === 0 && !loading && (
                  <tr>
                    <td colSpan={5} className="px-3 py-6 text-center text-slate-500">
                      Chưa có bản ghi kiểm toán.
                    </td>
                  </tr>
                )}
              </tbody>
            </table>
          </div>
        )}

        {tab === 'recovery' && (
          <div className="space-y-4 max-w-md">
            <p className="text-xs text-slate-600">
              Tạo lại bộ 8 mã khôi phục mới (toàn bộ mã cũ sẽ bị vô hiệu hóa ngay). Bắt buộc nhập mã TOTP mới từ ứng dụng xác thực.
            </p>
            <form onSubmit={handleRegenerateCodes} className="flex gap-2">
              <input
                type="text"
                inputMode="numeric"
                required
                placeholder="Mã TOTP 6 số"
                value={totpCode}
                onChange={(e) => setTotpCode(e.target.value)}
                className="flex-1 rounded-lg border border-slate-300 px-3 py-2 text-center font-mono text-sm tracking-widest"
              />
              <button
                type="submit"
                disabled={loading}
                className="rounded-lg bg-amber-600 px-4 py-2 text-xs font-semibold text-white hover:bg-amber-700 disabled:opacity-60"
              >
                Tạo lại mã
              </button>
            </form>
            {newRecoveryCodes.length > 0 && (
              <div className="grid grid-cols-2 gap-2 rounded-lg border border-amber-200 bg-amber-50 p-3 font-mono text-sm font-semibold text-amber-950">
                {newRecoveryCodes.map((rc) => (
                  <div key={rc} className="rounded bg-white px-2.5 py-1.5 text-center border border-amber-200">
                    {rc}
                  </div>
                ))}
              </div>
            )}
          </div>
        )}
      </div>
    </dialog>
  );
};
