import React, { useCallback, useEffect, useId, useRef, useState } from 'react';
import {
  AlertCircle,
  AlertTriangle,
  CheckCircle2,
  ChevronLeft,
  ChevronRight,
  Copy,
  RefreshCw,
  Search,
  ShieldAlert,
  X,
  XCircle,
} from 'lucide-react';
import { AuthApiError } from '../services/auth/authApi';
import {
  REJECTION_REASON_LABELS,
  approveSurveySubmission,
  fetchSurveySubmissions,
  rejectSurveySubmission,
  type RejectionReasonCode,
  type SubmissionStatus,
  type SurveySubmissionReviewItem,
  type SurveySubmissionsPageData,
} from '../services/survey/surveyApi';
import { formatVnd } from '../services/survey/surveyValidation';

interface CreatorSubmissionsModalProps {
  surveyId: number | null;
  onClose: () => void;
  onSessionExpired: () => void;
  onReviewed?: () => void;
}

const STATUS_FILTERS: Array<{ value: string; label: string }> = [
  { value: 'ALL', label: 'Tất cả' },
  { value: 'PENDING', label: 'Chờ duyệt' },
  { value: 'MANUAL_REVIEW', label: 'Kiểm duyệt Admin' },
  { value: 'APPROVED', label: 'Đã duyệt' },
  { value: 'REJECTED', label: 'Đã từ chối' },
];

const STATUS_STYLES: Record<SubmissionStatus, { label: string; className: string }> = {
  PENDING: { label: 'Chờ duyệt', className: 'bg-amber-50 text-amber-900 border-amber-300' },
  MANUAL_REVIEW: { label: 'Chờ Admin độc lập', className: 'bg-purple-50 text-purple-900 border-purple-300' },
  APPROVED: { label: 'Đã duyệt', className: 'bg-emerald-50 text-emerald-900 border-emerald-300' },
  AUTO_APPROVED: { label: 'Tự duyệt (72h)', className: 'bg-emerald-50 text-emerald-900 border-emerald-300' },
  REJECTED: { label: 'Đã từ chối (chờ khiếu nại)', className: 'bg-rose-50 text-rose-900 border-rose-300' },
  DISPUTED: { label: 'Đang khiếu nại', className: 'bg-orange-50 text-orange-900 border-orange-300' },
  REJECTED_FINAL: { label: 'Từ chối cuối', className: 'bg-slate-200 text-slate-700 border-slate-300' },
};

const REASON_CODES = Object.keys(REJECTION_REASON_LABELS) as RejectionReasonCode[];

function createIdempotencyKey(prefix: string): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return `${prefix}-${crypto.randomUUID()}`;
  }
  return `${prefix}-${Date.now()}-${Math.floor(Math.random() * 1_000_000)}`;
}

function formatDateTime(iso: string | null | undefined): string {
  if (!iso) return '—';
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return iso;
  return date.toLocaleString('vi-VN', {
    timeZone: 'Asia/Ho_Chi_Minh',
    day: '2-digit',
    month: '2-digit',
    year: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  });
}

export const CreatorSubmissionsModal: React.FC<CreatorSubmissionsModalProps> = ({
  surveyId,
  onClose,
  onSessionExpired,
  onReviewed,
}) => {
  const dialogRef = useRef<HTMLDialogElement>(null);
  const titleId = useId();
  const tableCaptionId = useId();
  const searchInputId = useId();
  const rejectReasonId = useId();
  const rejectErrorId = useId();
  const reqSeqRef = useRef(0);
  const mutationEpochRef = useRef(0);
  const busyRef = useRef(false);
  const mountedRef = useRef(true);
  const onSessionExpiredRef = useRef(onSessionExpired);

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
      reqSeqRef.current += 1;
      mutationEpochRef.current += 1;
    };
  }, []);
  onSessionExpiredRef.current = onSessionExpired;
  const onReviewedRef = useRef(onReviewed);
  onReviewedRef.current = onReviewed;

  const [statusFilter, setStatusFilter] = useState<string>('ALL');
  const [searchInput, setSearchInput] = useState('');
  const [appliedSearch, setAppliedSearch] = useState('');
  const [page, setPage] = useState(0);
  const [data, setData] = useState<SurveySubmissionsPageData | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [busyId, setBusyId] = useState<number | null>(null);
  const [copiedRef, setCopiedRef] = useState<string | null>(null);
  const [copyFailedRef, setCopyFailedRef] = useState<string | null>(null);

  const [rejectTarget, setRejectTarget] = useState<SurveySubmissionReviewItem | null>(null);
  const [rejectReasonCode, setRejectReasonCode] = useState<RejectionReasonCode>('MISSING_EXTERNAL_RESPONSE');
  const [rejectReasonText, setRejectReasonText] = useState('');
  const [rejectError, setRejectError] = useState<string | null>(null);
  const [actionKeyMap, setActionKeyMap] = useState<Record<string, string>>({});

  const isOpen = surveyId !== null;

  const loadSubmissions = useCallback(async () => {
    if (surveyId === null) return;
    const seq = ++reqSeqRef.current;
    setLoading(true);
    setError(null);
    try {
      const result = await fetchSurveySubmissions(surveyId, {
        status: statusFilter,
        search: appliedSearch,
        page,
        size: 15,
      });
      if (!mountedRef.current || seq !== reqSeqRef.current) return;
      const maxPage = result.page.totalPages > 0 ? result.page.totalPages - 1 : 0;
      if (page > maxPage) {
        setPage(maxPage);
        return;
      }
      setData(result);
    } catch (err) {
      if (!mountedRef.current || seq !== reqSeqRef.current) return;
      if (err instanceof AuthApiError && (err.status === 401 || err.errorCode === 'MFA_REQUIRED')) {
        onSessionExpiredRef.current();
        return;
      }
      setError(err instanceof Error ? err.message : 'Không thể tải danh sách phản hồi.');
    } finally {
      if (mountedRef.current && seq === reqSeqRef.current) setLoading(false);
    }
  }, [surveyId, statusFilter, appliedSearch, page]);

  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog) return;
    if (isOpen) {
      if (!dialog.open) dialog.showModal();
    } else if (dialog.open) {
      dialog.close();
    }
  }, [isOpen]);

  useEffect(() => {
    reqSeqRef.current += 1;
    mutationEpochRef.current += 1;
    busyRef.current = false;
    setBusyId(null);
    setData(null);
    setError(null);
    setNotice(null);
    setRejectTarget(null);
    setRejectReasonText('');
    setRejectError(null);
    setActionKeyMap({});
    setCopiedRef(null);
    setCopyFailedRef(null);
    setStatusFilter('ALL');
    setSearchInput('');
    setAppliedSearch('');
    setPage(0);
  }, [isOpen, surveyId]);

  useEffect(() => {
    if (!isOpen) return;
    void loadSubmissions();
  }, [isOpen, loadSubmissions]);

  const getOrCreateKey = (actionKey: string, prefix: string): string => {
    const existing = actionKeyMap[actionKey];
    if (existing) return existing;
    const next = createIdempotencyKey(prefix);
    setActionKeyMap((prev) => ({ ...prev, [actionKey]: next }));
    return next;
  };

  const clearKey = (actionKey: string) => {
    setActionKeyMap((prev) => {
      const next = { ...prev };
      delete next[actionKey];
      return next;
    });
  };

  const handleCopyRef = async (attemptRef: string) => {
    try {
      await navigator.clipboard.writeText(attemptRef);
      setCopyFailedRef(null);
      setCopiedRef(attemptRef);
      window.setTimeout(() => setCopiedRef((cur) => (cur === attemptRef ? null : cur)), 1800);
    } catch {
      setCopiedRef(null);
      setCopyFailedRef(attemptRef);
    }
  };

  const handleApprove = async (item: SurveySubmissionReviewItem) => {
    if (surveyId === null || busyRef.current) return;
    const epoch = mutationEpochRef.current;
    const mapKey = `approve-${item.submissionId}`;
    const idempotencyKey = getOrCreateKey(mapKey, 'apr');
    busyRef.current = true;
    setBusyId(item.submissionId);
    setError(null);
    setNotice(null);
    try {
      const res = await approveSurveySubmission(surveyId, item.submissionId, { idempotencyKey });
      if (!mountedRef.current || epoch !== mutationEpochRef.current) return;
      clearKey(mapKey);
      setNotice(res.message);
      try {
        await loadSubmissions();
        if (mountedRef.current && epoch === mutationEpochRef.current) onReviewedRef.current?.();
      } catch {
        if (mountedRef.current && epoch === mutationEpochRef.current) {
          setNotice(`${res.message} (Vui lòng làm mới danh sách để cập nhật dữ liệu mới nhất.)`);
        }
      }
    } catch (err) {
      if (!mountedRef.current || epoch !== mutationEpochRef.current) return;
      if (err instanceof AuthApiError && (err.status === 401 || err.errorCode === 'MFA_REQUIRED')) {
        clearKey(mapKey);
        onSessionExpiredRef.current();
        return;
      }
      if (err instanceof AuthApiError && err.status >= 400 && err.status < 500) {
        clearKey(mapKey);
      }
      setError(err instanceof Error ? err.message : 'Không thể duyệt phản hồi.');
    } finally {
      if (mountedRef.current && epoch === mutationEpochRef.current) {
        busyRef.current = false;
        setBusyId(null);
      }
    }
  };

  const handleConfirmReject = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!rejectTarget || surveyId === null || busyRef.current) return;
    const trimmed = rejectReasonText.trim();
    const codePoints = Array.from(trimmed).length;
    if (codePoints < 10 || codePoints > 500) {
      setRejectError('Lý do từ chối phải từ 10 đến 500 ký tự.');
      return;
    }
    const epoch = mutationEpochRef.current;
    const mapKey = `reject-${rejectTarget.submissionId}`;
    const idempotencyKey = getOrCreateKey(mapKey, 'rej');
    busyRef.current = true;
    setBusyId(rejectTarget.submissionId);
    setRejectError(null);
    setError(null);
    setNotice(null);
    try {
      const res = await rejectSurveySubmission(surveyId, rejectTarget.submissionId, {
        reasonCode: rejectReasonCode,
        reason: trimmed,
        idempotencyKey,
      });
      if (!mountedRef.current || epoch !== mutationEpochRef.current) return;
      clearKey(mapKey);
      setRejectTarget(null);
      setRejectReasonText('');
      setNotice(res.message);
      try {
        await loadSubmissions();
        if (mountedRef.current && epoch === mutationEpochRef.current) onReviewedRef.current?.();
      } catch {
        if (mountedRef.current && epoch === mutationEpochRef.current) {
          setNotice(`${res.message} (Vui lòng làm mới danh sách để cập nhật dữ liệu mới nhất.)`);
        }
      }
    } catch (err) {
      if (!mountedRef.current || epoch !== mutationEpochRef.current) return;
      if (err instanceof AuthApiError && (err.status === 401 || err.errorCode === 'MFA_REQUIRED')) {
        clearKey(mapKey);
        onSessionExpiredRef.current();
        return;
      }
      if (err instanceof AuthApiError && err.status >= 400 && err.status < 500) {
        clearKey(mapKey);
      }
      setRejectError(err instanceof Error ? err.message : 'Không thể từ chối phản hồi.');
    } finally {
      if (mountedRef.current && epoch === mutationEpochRef.current) {
        busyRef.current = false;
        setBusyId(null);
      }
    }
  };

  if (!isOpen) return null;

  return (
    <dialog
      ref={dialogRef}
      aria-labelledby={titleId}
      onClose={onClose}
      className="app-dialog m-auto w-[min(1100px,95vw)] max-h-[90vh] rounded-2xl border border-slate-200 bg-white p-0 shadow-2xl text-slate-900 overflow-hidden"
    >
      <div className="flex flex-col max-h-[90vh]">
        {/* Header */}
        <div className="flex items-start justify-between gap-4 px-6 py-4 border-b border-slate-200 bg-slate-50">
          <div className="space-y-1 min-w-0">
            <h2 id={titleId} className="text-lg font-bold font-academic text-slate-900 truncate">
              Danh sách phản hồi — {data?.surveyTitle ?? `Khảo sát #${surveyId}`}
            </h2>
            <p className="text-xs text-slate-600">
              Đối chiếu mã lượt làm (<strong>attemptRef</strong>) trên biểu mẫu ngoài. Nền tảng không lưu câu trả lời chi tiết và không hiển thị mã hoàn thành gốc.
            </p>
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="Đóng danh sách phản hồi"
            className="p-1.5 rounded-lg text-slate-500 hover:text-slate-900 hover:bg-slate-200/70 shrink-0"
          >
            <X className="w-5 h-5" aria-hidden="true" />
          </button>
        </div>

        {/* Body */}
        <div className="p-6 space-y-4 overflow-y-auto flex-1 text-xs">
          {/* Summary KPI strip */}
          {data && (
            <div className="grid grid-cols-2 sm:grid-cols-4 gap-3">
              <div className="rounded-xl border border-amber-200 bg-amber-50/70 p-3">
                <div className="text-amber-900 font-medium">Chờ bạn duyệt</div>
                <div className="text-xl font-bold text-amber-950 tabular-nums mt-0.5">{data.pendingCount}</div>
              </div>
              <div className="rounded-xl border border-purple-200 bg-purple-50/70 p-3">
                <div className="text-purple-900 font-medium">Kiểm duyệt Admin</div>
                <div className="text-xl font-bold text-purple-950 tabular-nums mt-0.5">{data.manualReviewCount}</div>
              </div>
              <div className="rounded-xl border border-emerald-200 bg-emerald-50/70 p-3">
                <div className="text-emerald-900 font-medium">Đã duyệt</div>
                <div className="text-xl font-bold text-emerald-950 tabular-nums mt-0.5">
                  {data.approvedCount} / {data.targetResponses}
                </div>
              </div>
              <div className="rounded-xl border border-rose-200 bg-rose-50/70 p-3">
                <div className="text-rose-900 font-medium">Từ chối / Khiếu nại</div>
                <div className="text-xl font-bold text-rose-950 tabular-nums mt-0.5">{data.rejectedCount}</div>
              </div>
            </div>
          )}

          {/* Alerts */}
          {notice && (
            <div role="status" className="rounded-lg border border-emerald-300 bg-emerald-50 px-3.5 py-2.5 text-emerald-900 flex items-center gap-2">
              <CheckCircle2 className="w-4 h-4 shrink-0" aria-hidden="true" />
              <span>{notice}</span>
            </div>
          )}
          {error && (
            <div role="alert" className="rounded-lg border border-rose-300 bg-rose-50 px-3.5 py-2.5 text-rose-900 flex items-center gap-2">
              <AlertCircle className="w-4 h-4 shrink-0" aria-hidden="true" />
              <span>{error}</span>
            </div>
          )}

          {/* Filter & Search bar */}
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div className="flex flex-wrap items-center gap-1.5" role="group" aria-label="Lọc trạng thái phản hồi">
              {STATUS_FILTERS.map((opt) => (
                <button
                  key={opt.value}
                  type="button"
                  aria-pressed={statusFilter === opt.value}
                  onClick={() => {
                    setStatusFilter(opt.value);
                    setPage(0);
                  }}
                  className={`px-3 py-1.5 rounded-full border font-medium transition-colors ${
                    statusFilter === opt.value
                      ? 'bg-indigo-950 text-white border-indigo-950'
                      : 'bg-white text-slate-700 border-slate-300 hover:bg-slate-50'
                  }`}
                >
                  {opt.label}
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
              <label htmlFor={searchInputId} className="visually-hidden">
                Tìm theo mã lượt làm, tên hoặc MSSV
              </label>
              <input
                id={searchInputId}
                type="search"
                value={searchInput}
                onChange={(e) => setSearchInput(e.target.value)}
                placeholder="Tìm attemptRef, tên, MSSV..."
                className="px-3 py-1.5 rounded-lg border border-slate-300 w-52 focus:ring-1 focus:ring-indigo-900"
              />
              <button
                type="submit"
                className="px-3 py-1.5 rounded-lg border border-slate-300 hover:bg-slate-50 inline-flex items-center gap-1 font-medium"
              >
                <Search className="w-3.5 h-3.5" aria-hidden="true" />
                <span>Tìm</span>
              </button>
              <button
                type="button"
                disabled={loading}
                onClick={() => void loadSubmissions()}
                aria-label="Làm mới danh sách phản hồi"
                className="p-1.5 rounded-lg border border-slate-300 hover:bg-slate-50 disabled:opacity-50"
              >
                <RefreshCw className={`w-3.5 h-3.5 ${loading ? 'animate-spin' : ''}`} aria-hidden="true" />
              </button>
            </form>
          </div>

          {/* Inline Reject Form */}
          {rejectTarget && (
            <form
              onSubmit={handleConfirmReject}
              className="rounded-xl border border-rose-300 bg-rose-50/60 p-4 space-y-3"
              noValidate
            >
              <div className="flex items-start justify-between gap-2">
                <div className="space-y-0.5">
                  <h2 className="font-semibold text-rose-950 text-sm">
                    Từ chối phản hồi {rejectTarget.attemptRef ?? `#${rejectTarget.submissionId}`}
                  </h2>
                  <p className="text-rose-900">
                    Theo <strong>FR-33</strong>: từ chối <strong>không</strong> ghi thưởng khả dụng và <strong>không</strong> thu phí. Khoản ngân sách giữ trong dự phòng khiếu nại 3 ngày làm việc.
                  </p>
                </div>
                <button
                  type="button"
                  onClick={() => {
                    setRejectTarget(null);
                    setRejectError(null);
                  }}
                  aria-label="Hủy biểu mẫu từ chối"
                  className="p-1 rounded hover:bg-rose-100 text-rose-800"
                >
                  <X className="w-4 h-4" aria-hidden="true" />
                </button>
              </div>
              <div className="grid grid-cols-1 md:grid-cols-2 gap-3">
                <div className="space-y-1">
                  <label className="block font-medium text-slate-800">
                    Nhóm lý do
                    <select
                      value={rejectReasonCode}
                      onChange={(e) => {
                        setRejectReasonCode(e.target.value as RejectionReasonCode);
                        clearKey(`reject-${rejectTarget.submissionId}`);
                      }}
                      className="mt-1 w-full px-3 py-2 rounded-lg border border-slate-300 bg-white text-slate-900"
                    >
                      {REASON_CODES.map((code) => (
                        <option key={code} value={code}>
                          {REJECTION_REASON_LABELS[code]}
                        </option>
                      ))}
                    </select>
                  </label>
                </div>
                <div className="space-y-1">
                  <label htmlFor={rejectReasonId} className="block font-medium text-slate-800">
                    Giải thích cụ thể (10–500 ký tự)
                  </label>
                  <textarea
                    id={rejectReasonId}
                    rows={3}
                    maxLength={500}
                    required
                    value={rejectReasonText}
                    aria-invalid={rejectError ? 'true' : 'false'}
                    aria-describedby={rejectError ? rejectErrorId : undefined}
                    onChange={(e) => {
                      setRejectReasonText(e.target.value);
                      clearKey(`reject-${rejectTarget.submissionId}`);
                      if (rejectError) setRejectError(null);
                    }}
                    placeholder="Ví dụ: Không tìm thấy mã lượt làm ATT-... trong bảng phản hồi Google Form lúc 14:05."
                    className="w-full px-3 py-2 rounded-lg border border-slate-300 bg-white text-slate-900"
                  />
                  {rejectError && (
                    <p id={rejectErrorId} role="alert" className="text-rose-800 font-medium">
                      {rejectError}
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
                    setRejectError(null);
                  }}
                  className="px-3.5 py-1.5 rounded-lg border border-slate-300 bg-white text-slate-700 hover:bg-slate-50 font-medium"
                >
                  Quay lại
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

          {/* Table */}
          <div
            tabIndex={0}
            role="region"
            aria-labelledby={tableCaptionId}
            className="overflow-auto max-h-[48vh] rounded-xl border border-slate-200"
          >
            <table className="w-full text-left border-separate border-spacing-0">
              <caption id={tableCaptionId} className="visually-hidden">
                Bảng danh sách phản hồi khảo sát cần đối chiếu bằng attemptRef
              </caption>
              <thead className="sticky top-0 z-10 bg-slate-100 text-slate-700 font-semibold">
                <tr>
                  <th scope="col" className="px-3 py-2.5 border-b border-slate-200 whitespace-nowrap">Mã lượt làm</th>
                  <th scope="col" className="px-3 py-2.5 border-b border-slate-200">Sinh viên</th>
                  <th scope="col" className="px-3 py-2.5 border-b border-slate-200 whitespace-nowrap">Thời gian làm</th>
                  <th scope="col" className="px-3 py-2.5 border-b border-slate-200 whitespace-nowrap">Nộp lúc</th>
                  <th scope="col" className="px-3 py-2.5 border-b border-slate-200">Trạng thái</th>
                  <th scope="col" className="px-3 py-2.5 border-b border-slate-200 text-right whitespace-nowrap">Thao tác</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-200 bg-white">
                {loading && !data ? (
                  <tr>
                    <td colSpan={6} className="px-4 py-8 text-center text-slate-500">
                      Đang tải danh sách phản hồi...
                    </td>
                  </tr>
                ) : !data || data.page.items.length === 0 ? (
                  <tr>
                    <td colSpan={6} className="px-4 py-8 text-center text-slate-500">
                      Chưa có phản hồi nào khớp bộ lọc hiện tại.
                    </td>
                  </tr>
                ) : (
                  data.page.items.map((item) => {
                    const badge = STATUS_STYLES[item.status] ?? {
                      label: item.status,
                      className: 'bg-slate-100 text-slate-700 border-slate-300',
                    };
                    return (
                      <tr key={item.submissionId} className="hover:bg-slate-50/70">
                        <th scope="row" className="px-3 py-3 font-mono font-semibold text-slate-900 whitespace-nowrap align-top">
                          <div className="flex items-center gap-1.5">
                            <span>{item.attemptRef ?? `SUB-${item.submissionId}`}</span>
                            {item.attemptRef && (
                              <button
                                type="button"
                                onClick={() => void handleCopyRef(item.attemptRef!)}
                                aria-label={`Sao chép mã lượt ${item.attemptRef}`}
                                className="p-1 rounded hover:bg-slate-200 text-slate-500 hover:text-slate-900"
                              >
                                <Copy className="w-3.5 h-3.5" aria-hidden="true" />
                              </button>
                            )}
                          </div>
                          {copiedRef === item.attemptRef && (
                            <span className="text-[10px] font-sans text-emerald-700 block">Đã sao chép</span>
                          )}
                          {copyFailedRef === item.attemptRef && (
                            <span className="text-[10px] font-sans text-rose-700 block">Không thể sao chép tự động</span>
                          )}
                        </th>
                        <td className="px-3 py-3 align-top">
                          <div className="font-medium text-slate-900">{item.studentDisplayName}</div>
                          <div className="text-slate-500">
                            {item.studentMssv ? `MSSV ${item.studentMssv} · ` : ''}
                            {item.studentMaskedEmail}
                          </div>
                        </td>
                        <td className="px-3 py-3 whitespace-nowrap align-top tabular-nums">
                          <span className={item.tooFastFlag ? 'text-purple-900 font-semibold' : 'text-slate-800'}>
                            {item.durationSeconds}s
                          </span>
                          {item.minDurationSeconds !== null && (
                            <span className="text-slate-500"> / tối thiểu {item.minDurationSeconds}s</span>
                          )}
                          {item.tooFastFlag && (
                            <div className="flex items-center gap-1 text-[11px] text-purple-800 mt-0.5">
                              <AlertTriangle className="w-3 h-3 shrink-0" aria-hidden="true" /> Quá nhanh
                            </div>
                          )}
                        </td>
                        <td className="px-3 py-3 whitespace-nowrap align-top tabular-nums text-slate-700">
                          <div>{formatDateTime(item.submittedAt)}</div>
                          {item.status === 'PENDING' && item.autoApproveDueAt && (
                            <div className="text-[11px] text-slate-500">
                              Tự duyệt: {formatDateTime(item.autoApproveDueAt)}
                            </div>
                          )}
                        </td>
                        <td className="px-3 py-3 align-top">
                          <span className={`inline-flex px-2 py-0.5 rounded-full border text-[11px] font-semibold ${badge.className}`}>
                            {badge.label}
                          </span>
                          {item.reservedRewardVnd !== null && (
                            <div className="text-[11px] text-slate-500 mt-1 tabular-nums">
                              Thưởng: {formatVnd(item.reservedRewardVnd)} (mô phỏng)
                            </div>
                          )}
                          {item.rejectionReason && (
                            <div className="text-[11px] text-rose-800 mt-1 max-w-xs">
                              {item.rejectionReason}
                            </div>
                          )}
                        </td>
                        <td className="px-3 py-3 text-right align-top whitespace-nowrap">
                          {item.status === 'PENDING' ? (
                            <div className="inline-flex items-center gap-1.5">
                              <button
                                type="button"
                                disabled={busyId !== null}
                                onClick={() => void handleApprove(item)}
                                className="px-2.5 py-1.5 rounded-lg bg-emerald-700 hover:bg-emerald-800 text-white font-semibold inline-flex items-center gap-1 disabled:opacity-60"
                              >
                                <CheckCircle2 className="w-3.5 h-3.5" aria-hidden="true" />
                                <span>{busyId === item.submissionId ? 'Đang duyệt...' : 'Duyệt'}</span>
                              </button>
                              <button
                                type="button"
                                disabled={busyId !== null}
                                onClick={() => {
                                  setRejectTarget(item);
                                  setRejectReasonCode('MISSING_EXTERNAL_RESPONSE');
                                  setRejectReasonText('');
                                  setRejectError(null);
                                }}
                                className="px-2.5 py-1.5 rounded-lg border border-rose-300 text-rose-800 hover:bg-rose-50 font-semibold inline-flex items-center gap-1 disabled:opacity-60"
                              >
                                <XCircle className="w-3.5 h-3.5" aria-hidden="true" />
                                <span>Từ chối</span>
                              </button>
                            </div>
                          ) : item.status === 'MANUAL_REVIEW' ? (
                            <span className="inline-flex items-center gap-1 text-[11px] text-purple-900 font-medium">
                              <ShieldAlert className="w-3.5 h-3.5" aria-hidden="true" />
                              Chỉ Admin độc lập xử lý
                            </span>
                          ) : (
                            <span className="text-[11px] text-slate-500">
                              {item.reviewedAt ? `Xử lý ${formatDateTime(item.reviewedAt)}` : 'Đã khóa'}
                            </span>
                          )}
                        </td>
                      </tr>
                    );
                  })
                )}
              </tbody>
            </table>
          </div>

          {/* Pagination */}
          {data && (data.page.totalPages > 0 || page > 0) && (
            <div className="flex flex-wrap items-center justify-between gap-3 text-slate-600">
              <span className="tabular-nums">
                Trang <strong>{page + 1}</strong> / {Math.max(1, data.page.totalPages)} ({data.page.totalElements} phản hồi)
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
                  disabled={page + 1 >= data.page.totalPages || loading}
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
      </div>
    </dialog>
  );
};
