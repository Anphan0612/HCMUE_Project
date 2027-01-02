import React, { useCallback, useEffect, useId, useRef, useState } from 'react';
import {
  AlertCircle,
  AlertTriangle,
  CheckCircle2,
  ChevronLeft,
  ChevronRight,
  RefreshCw,
  Search,
  ShieldAlert,
  XCircle,
} from 'lucide-react';
import { AuthApiError } from '../services/auth/authApi';
import {
  approveAdminSubmission,
  fetchAdminSubmissions,
  rejectAdminSubmission,
} from '../services/admin/adminApi';
import {
  REJECTION_REASON_LABELS,
  type PagedResult,
  type RejectionReasonCode,
  type SubmissionStatus,
  type SurveySubmissionReviewItem,
} from '../services/survey/surveyApi';
import { formatVnd } from '../services/survey/surveyValidation';

interface AdminManualSubmissionsTabProps {
  currentAdminUserId: number | null;
  onApiError: (err: unknown, fallback: string) => void;
  onStatus: (message: string | null) => void;
  onError: (message: string | null) => void;
}

const REASON_CODES = Object.keys(REJECTION_REASON_LABELS) as RejectionReasonCode[];

const STATUS_LABELS: Record<SubmissionStatus, string> = {
  PENDING: 'Chờ chủ khảo sát',
  MANUAL_REVIEW: 'Chờ Admin độc lập',
  APPROVED: 'Đã duyệt',
  AUTO_APPROVED: 'Tự duyệt (72h)',
  REJECTED: 'Đã từ chối (chờ khiếu nại)',
  DISPUTED: 'Đang khiếu nại',
  REJECTED_FINAL: 'Từ chối cuối',
};

function makeKey(prefix: string): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return `${prefix}-${crypto.randomUUID()}`;
  }
  return `${prefix}-${Date.now()}-${Math.floor(Math.random() * 1_000_000)}`;
}

function formatDateTime(iso: string | null | undefined): string {
  if (!iso) return '—';
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return iso;
  return d.toLocaleString('vi-VN', {
    timeZone: 'Asia/Ho_Chi_Minh',
    day: '2-digit',
    month: '2-digit',
    year: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  });
}

export const AdminManualSubmissionsTab: React.FC<AdminManualSubmissionsTabProps> = ({
  currentAdminUserId,
  onApiError,
  onStatus,
  onError,
}) => {
  const searchId = useId();
  const reasonInputId = useId();
  const reasonErrorId = useId();
  const reqSeqRef = useRef(0);
  const mutationEpochRef = useRef(0);
  const busyRef = useRef(false);
  const mountedRef = useRef(true);
  const onApiErrorRef = useRef(onApiError);
  onApiErrorRef.current = onApiError;

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
      reqSeqRef.current += 1;
      mutationEpochRef.current += 1;
    };
  }, []);

  const [statusFilter, setStatusFilter] = useState<'MANUAL_REVIEW' | 'ALL' | 'APPROVED' | 'REJECTED'>('MANUAL_REVIEW');
  const [searchInput, setSearchInput] = useState('');
  const [appliedSearch, setAppliedSearch] = useState('');
  const [page, setPage] = useState(0);
  const [paged, setPaged] = useState<PagedResult<SurveySubmissionReviewItem> | null>(null);
  const [loading, setLoading] = useState(false);
  const [busyId, setBusyId] = useState<number | null>(null);
  const [rejectTarget, setRejectTarget] = useState<SurveySubmissionReviewItem | null>(null);
  const [reasonCode, setReasonCode] = useState<RejectionReasonCode>('FAILED_ATTENTION_CHECK');
  const [reasonText, setReasonText] = useState('');
  const [reasonError, setReasonError] = useState<string | null>(null);
  const [actionKeys, setActionKeys] = useState<Record<string, string>>({});

  const loadQueue = useCallback(async (suppressGenericError = false): Promise<boolean> => {
    const seq = ++reqSeqRef.current;
    setLoading(true);
    try {
      const res = await fetchAdminSubmissions({
        status: statusFilter,
        search: appliedSearch,
        page,
        size: 15,
      });
      if (!mountedRef.current || seq !== reqSeqRef.current) return false;
      const maxPage = res.totalPages > 0 ? res.totalPages - 1 : 0;
      if (page > maxPage) {
        setPage(maxPage);
        return true;
      }
      setPaged(res);
      return true;
    } catch (err) {
      if (!mountedRef.current || seq !== reqSeqRef.current) return false;
      if (err instanceof AuthApiError && (err.status === 401 || err.errorCode === 'MFA_REQUIRED')) {
        onApiErrorRef.current(err, 'Phiên quản trị đã hết hạn.');
        return false;
      }
      if (!suppressGenericError) {
        onApiErrorRef.current(err, 'Không thể tải hàng chờ kiểm duyệt phản hồi.');
      }
      return false;
    } finally {
      if (mountedRef.current && seq === reqSeqRef.current) setLoading(false);
    }
  }, [statusFilter, appliedSearch, page]);

  useEffect(() => {
    void loadQueue();
  }, [loadQueue]);

  const getKey = (slot: string, prefix: string): string => {
    const cur = actionKeys[slot];
    if (cur) return cur;
    const next = makeKey(prefix);
    setActionKeys((prev) => ({ ...prev, [slot]: next }));
    return next;
  };

  const clearKey = (slot: string) => {
    setActionKeys((prev) => {
      const next = { ...prev };
      delete next[slot];
      return next;
    });
  };

  const handleApprove = async (item: SurveySubmissionReviewItem) => {
    if (busyRef.current) return;
    const epoch = mutationEpochRef.current;
    const slot = `adm-apr-${item.submissionId}`;
    const idempotencyKey = getKey(slot, 'adm-apr');
    busyRef.current = true;
    setBusyId(item.submissionId);
    onError(null);
    onStatus(null);
    try {
      const res = await approveAdminSubmission(item.submissionId, { idempotencyKey });
      if (!mountedRef.current || epoch !== mutationEpochRef.current) return;
      clearKey(slot);
      onStatus(res.message);
      const refreshed = await loadQueue(true);
      if (!refreshed && mountedRef.current && epoch === mutationEpochRef.current) {
        onStatus(`${res.message} (Vui lòng làm mới hàng chờ.)`);
      }
    } catch (err) {
      if (!mountedRef.current || epoch !== mutationEpochRef.current) return;
      if (err instanceof AuthApiError && (err.status === 401 || err.errorCode === 'MFA_REQUIRED')) {
        clearKey(slot);
        onApiErrorRef.current(err, 'Phiên quản trị đã hết hạn.');
        return;
      }
      if (err instanceof AuthApiError && err.status >= 400 && err.status < 500) {
        clearKey(slot);
      }
      onApiErrorRef.current(err, 'Không thể duyệt phản hồi kiểm duyệt thủ công.');
    } finally {
      if (mountedRef.current && epoch === mutationEpochRef.current) {
        busyRef.current = false;
        setBusyId(null);
      }
    }
  };

  const handleRejectSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!rejectTarget || busyRef.current) return;
    const trimmed = reasonText.trim();
    const codePoints = Array.from(trimmed).length;
    if (codePoints < 10 || codePoints > 500) {
      setReasonError('Lý do từ chối phải từ 10 đến 500 ký tự.');
      return;
    }
    const epoch = mutationEpochRef.current;
    const slot = `adm-rej-${rejectTarget.submissionId}`;
    const idempotencyKey = getKey(slot, 'adm-rej');
    busyRef.current = true;
    setBusyId(rejectTarget.submissionId);
    setReasonError(null);
    onError(null);
    onStatus(null);
    try {
      const res = await rejectAdminSubmission(rejectTarget.submissionId, {
        reasonCode,
        reason: trimmed,
        idempotencyKey,
      });
      if (!mountedRef.current || epoch !== mutationEpochRef.current) return;
      clearKey(slot);
      setRejectTarget(null);
      setReasonText('');
      onStatus(res.message);
      const refreshed = await loadQueue(true);
      if (!refreshed && mountedRef.current && epoch === mutationEpochRef.current) {
        onStatus(`${res.message} (Vui lòng làm mới hàng chờ.)`);
      }
    } catch (err) {
      if (!mountedRef.current || epoch !== mutationEpochRef.current) return;
      if (err instanceof AuthApiError && (err.status === 401 || err.errorCode === 'MFA_REQUIRED')) {
        clearKey(slot);
        onApiErrorRef.current(err, 'Phiên quản trị đã hết hạn.');
        return;
      }
      if (err instanceof AuthApiError && err.status >= 400 && err.status < 500) {
        clearKey(slot);
      }
      setReasonError(err instanceof Error ? err.message : 'Không thể từ chối phản hồi.');
    } finally {
      if (mountedRef.current && epoch === mutationEpochRef.current) {
        busyRef.current = false;
        setBusyId(null);
      }
    }
  };

  return (
    <div className="space-y-4 text-xs">
      <div className="rounded-xl border border-purple-200 bg-purple-50/70 px-4 py-3 text-purple-950 flex items-start gap-2">
        <ShieldAlert className="w-4 h-4 shrink-0 mt-0.5 text-purple-800" aria-hidden="true" />
        <span>
          <strong>Hàng chờ kiểm duyệt thủ công (MANUAL_REVIEW):</strong> Chỉ quản trị viên độc lập đã xác thực MFA mới có quyền duyệt/từ chối phản hồi bị gắn cờ quá nhanh (&lt;50% thời gian ước tính). Hệ thống tự chặn xung đột lợi ích.
        </span>
      </div>

      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex flex-wrap items-center gap-1.5" role="group" aria-label="Lọc trạng thái kiểm duyệt phản hồi">
          {(['MANUAL_REVIEW', 'ALL', 'APPROVED', 'REJECTED'] as const).map((st) => (
            <button
              key={st}
              type="button"
              aria-pressed={statusFilter === st}
              onClick={() => {
                setStatusFilter(st);
                setPage(0);
              }}
              className={`px-3 py-1.5 rounded-full border font-medium ${
                statusFilter === st
                  ? 'bg-slate-900 text-white border-slate-900'
                  : 'bg-white text-slate-700 border-slate-300 hover:bg-slate-50'
              }`}
            >
              {st === 'MANUAL_REVIEW' ? 'Chờ duyệt' : st === 'ALL' ? 'Tất cả' : STATUS_LABELS[st]}
            </button>
          ))}
        </div>
        <form
          onSubmit={(e) => {
            e.preventDefault();
            setPage(0);
            setAppliedSearch(searchInput.trim());
          }}
          className="flex items-center gap-2"
        >
          <label htmlFor={searchId} className="visually-hidden">Tìm mã lượt làm</label>
          <input
            id={searchId}
            type="search"
            value={searchInput}
            onChange={(e) => setSearchInput(e.target.value)}
            placeholder="Tìm attemptRef, MSSV..."
            className="px-3 py-1.5 rounded-lg border border-slate-300 w-48"
          />
          <button type="submit" className="px-3 py-1.5 rounded-lg border border-slate-300 hover:bg-slate-50 inline-flex items-center gap-1 font-medium">
            <Search className="w-3.5 h-3.5" aria-hidden="true" />
            <span>Tìm</span>
          </button>
          <button
            type="button"
            disabled={loading}
            onClick={() => void loadQueue()}
            aria-label="Làm mới hàng chờ"
            className="p-1.5 rounded-lg border border-slate-300 hover:bg-slate-50 disabled:opacity-50"
          >
            <RefreshCw className={`w-3.5 h-3.5 ${loading ? 'animate-spin' : ''}`} aria-hidden="true" />
          </button>
        </form>
      </div>

      {rejectTarget && (
        <form onSubmit={handleRejectSubmit} className="rounded-xl border border-rose-300 bg-rose-50/70 p-4 space-y-3" noValidate>
          <div className="font-semibold text-rose-950">
            Từ chối phản hồi {rejectTarget.attemptRef ?? `#${rejectTarget.submissionId}`} — {rejectTarget.surveyTitle}
          </div>
          <div className="grid grid-cols-1 md:grid-cols-2 gap-3">
            <label className="block font-medium text-slate-800">
              Nhóm lý do
              <select
                value={reasonCode}
                onChange={(e) => {
                  setReasonCode(e.target.value as RejectionReasonCode);
                  clearKey(`adm-rej-${rejectTarget.submissionId}`);
                }}
                className="mt-1 w-full px-3 py-2 rounded-lg border border-slate-300 bg-white"
              >
                {REASON_CODES.map((code) => (
                  <option key={code} value={code}>
                    {REJECTION_REASON_LABELS[code]}
                  </option>
                ))}
              </select>
            </label>
            <div className="space-y-1">
              <label htmlFor={reasonInputId} className="block font-medium text-slate-800">
                Lý do cụ thể (10–500 ký tự)
              </label>
              <textarea
                id={reasonInputId}
                rows={2}
                maxLength={500}
                value={reasonText}
                aria-invalid={reasonError ? 'true' : 'false'}
                aria-describedby={reasonError ? reasonErrorId : undefined}
                onChange={(e) => {
                  setReasonText(e.target.value);
                  clearKey(`adm-rej-${rejectTarget.submissionId}`);
                  if (reasonError) setReasonError(null);
                }}
                className="w-full px-3 py-2 rounded-lg border border-slate-300 bg-white"
              />
              {reasonError && (
                <p id={reasonErrorId} role="alert" className="text-rose-800 font-medium flex items-center gap-1">
                  <AlertCircle className="w-3.5 h-3.5 shrink-0" aria-hidden="true" />
                  <span>{reasonError}</span>
                </p>
              )}
            </div>
          </div>
          <div className="flex justify-end gap-2">
            <button
              type="button"
              disabled={busyId !== null}
              onClick={() => {
                setRejectTarget(null);
                setReasonError(null);
              }}
              className="px-3 py-1.5 rounded-lg border border-slate-300 bg-white text-slate-700"
            >
              Hủy
            </button>
            <button
              type="submit"
              disabled={busyId !== null}
              className="px-4 py-1.5 rounded-lg bg-rose-700 hover:bg-rose-800 text-white font-semibold disabled:opacity-60"
            >
              {busyId === rejectTarget.submissionId ? 'Đang xử lý...' : 'Xác nhận từ chối'}
            </button>
          </div>
        </form>
      )}

      {loading && !paged ? (
        <div className="py-8 text-center text-slate-500">Đang tải hàng chờ kiểm duyệt...</div>
      ) : !paged || paged.items.length === 0 ? (
        <div className="py-8 text-center text-slate-500 rounded-xl border border-slate-200 bg-slate-50">
          Không có phản hồi nào trong hàng chờ hiện tại.
        </div>
      ) : (
        <div className="space-y-2.5">
          {paged.items.map((item) => {
            const isSelfConflict = currentAdminUserId !== null && item.studentId === currentAdminUserId;
            return (
              <div key={item.submissionId} className="rounded-xl border border-slate-200 bg-white p-4 space-y-2">
                <div className="flex flex-wrap items-start justify-between gap-2">
                  <div className="space-y-0.5 min-w-0">
                    <div className="font-semibold text-slate-900">
                      <span className="font-mono">{item.attemptRef ?? `SUB-${item.submissionId}`}</span>
                      <span className="text-slate-400 mx-1.5">·</span>
                      <span>{item.surveyTitle}</span>
                    </div>
                    <div className="text-slate-600">
                      SV: {item.studentDisplayName} ({item.studentMaskedEmail})
                      {item.studentMssv ? ` · MSSV ${item.studentMssv}` : ''}
                    </div>
                  </div>
                  <span className="px-2.5 py-0.5 rounded-full border text-[11px] font-semibold bg-slate-100 text-slate-800 border-slate-300">
                    {STATUS_LABELS[item.status] ?? item.status}
                  </span>
                </div>

                <div className="flex flex-wrap items-center gap-x-4 gap-y-1 text-slate-700 tabular-nums">
                  <span>
                    Thời gian làm: <strong>{item.durationSeconds}s</strong>
                    {item.minDurationSeconds !== null ? ` / tối thiểu ${item.minDurationSeconds}s` : ''}
                  </span>
                  {item.tooFastFlag && (
                    <span className="inline-flex items-center gap-1 text-purple-900 font-semibold">
                      <AlertTriangle className="w-3.5 h-3.5" aria-hidden="true" /> Cờ quá nhanh (&lt;50%)
                    </span>
                  )}
                  {item.reservedRewardVnd !== null && (
                    <span>Thưởng: <strong>{formatVnd(item.reservedRewardVnd)}</strong></span>
                  )}
                  <span>Nộp: {formatDateTime(item.submittedAt)}</span>
                </div>

                {item.status === 'MANUAL_REVIEW' && (
                  <div className="flex flex-wrap items-center justify-end gap-2 pt-1">
                    {isSelfConflict ? (
                      <span className="text-rose-800 font-medium">
                        Xung đột lợi ích: bạn không thể tự duyệt phản hồi của chính mình.
                      </span>
                    ) : (
                      <>
                        <button
                          type="button"
                          disabled={busyId !== null}
                          onClick={() => void handleApprove(item)}
                          className="px-3 py-1.5 rounded-lg bg-emerald-700 hover:bg-emerald-800 text-white font-semibold inline-flex items-center gap-1 disabled:opacity-60"
                        >
                          <CheckCircle2 className="w-3.5 h-3.5" aria-hidden="true" />
                          <span>{busyId === item.submissionId ? 'Đang duyệt...' : 'Duyệt (JA)'}</span>
                        </button>
                        <button
                          type="button"
                          disabled={busyId !== null}
                          onClick={() => {
                            setRejectTarget(item);
                            setReasonCode('FAILED_ATTENTION_CHECK');
                            setReasonText('');
                            setReasonError(null);
                          }}
                          className="px-3 py-1.5 rounded-lg border border-rose-300 text-rose-800 hover:bg-rose-50 font-semibold inline-flex items-center gap-1 disabled:opacity-60"
                        >
                          <XCircle className="w-3.5 h-3.5" aria-hidden="true" />
                          <span>Từ chối (JR)</span>
                        </button>
                      </>
                    )}
                  </div>
                )}
              </div>
            );
          })}
        </div>
      )}

      {paged && (paged.totalPages > 0 || page > 0) && (
        <div className="flex items-center justify-between text-slate-600 pt-1">
          <span className="tabular-nums">
            Trang <strong>{page + 1}</strong> / {Math.max(1, paged.totalPages)} ({paged.totalElements} mục)
          </span>
          <div className="flex items-center gap-2">
            <button
              type="button"
              disabled={page <= 0 || loading}
              onClick={() => setPage((p) => Math.max(0, p - 1))}
              className="px-3 py-1.5 rounded-lg border border-slate-300 hover:bg-slate-50 inline-flex items-center gap-1 disabled:opacity-40"
            >
              <ChevronLeft className="w-3.5 h-3.5" aria-hidden="true" />
              <span>Trước</span>
            </button>
            <button
              type="button"
              disabled={page + 1 >= paged.totalPages || loading}
              onClick={() => setPage((p) => p + 1)}
              className="px-3 py-1.5 rounded-lg border border-slate-300 hover:bg-slate-50 inline-flex items-center gap-1 disabled:opacity-40"
            >
              <span>Sau</span>
              <ChevronRight className="w-3.5 h-3.5" aria-hidden="true" />
            </button>
          </div>
        </div>
      )}
    </div>
  );
};
