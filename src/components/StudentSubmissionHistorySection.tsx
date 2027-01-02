import React, { useCallback, useEffect, useId, useRef, useState } from 'react';
import {
  AlertCircle,
  AlertTriangle,
  ChevronLeft,
  ChevronRight,
  Clock,
  RefreshCw,
  Wallet,
} from 'lucide-react';
import { AuthApiError } from '../services/auth/authApi';
import {
  REJECTION_REASON_LABELS,
  fetchMySubmissions,
  type StudentSubmissionHistoryData,
  type SubmissionStatus,
} from '../services/survey/surveyApi';
import { formatVnd } from '../services/survey/surveyValidation';

interface StudentSubmissionHistorySectionProps {
  refreshKey: number;
  onSessionExpired: () => void;
}

const STATUS_FILTERS: Array<{ value: string; label: string }> = [
  { value: 'ALL', label: 'Tất cả' },
  { value: 'PENDING', label: 'Chờ duyệt' },
  { value: 'MANUAL_REVIEW', label: 'Kiểm duyệt thủ công' },
  { value: 'APPROVED', label: 'Đã duyệt' },
  { value: 'REJECTED', label: 'Bị từ chối' },
];

const STATUS_BADGES: Record<SubmissionStatus, { label: string; className: string }> = {
  PENDING: { label: 'Chờ người đăng duyệt', className: 'bg-amber-50 text-amber-900 border-amber-300' },
  MANUAL_REVIEW: { label: 'Đang kiểm duyệt thủ công', className: 'bg-purple-50 text-purple-900 border-purple-300' },
  APPROVED: { label: 'Đã duyệt', className: 'bg-emerald-50 text-emerald-900 border-emerald-300' },
  AUTO_APPROVED: { label: 'Tự duyệt (72h)', className: 'bg-emerald-50 text-emerald-900 border-emerald-300' },
  REJECTED: { label: 'Từ chối (có quyền khiếu nại)', className: 'bg-rose-50 text-rose-900 border-rose-300' },
  DISPUTED: { label: 'Đang khiếu nại', className: 'bg-orange-50 text-orange-900 border-orange-300' },
  REJECTED_FINAL: { label: 'Từ chối cuối', className: 'bg-slate-200 text-slate-700 border-slate-300' },
};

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

export const StudentSubmissionHistorySection: React.FC<StudentSubmissionHistorySectionProps> = ({
  refreshKey,
  onSessionExpired,
}) => {
  const tableCaptionId = useId();
  const reqSeqRef = useRef(0);
  const mountedRef = useRef(true);
  const onSessionExpiredRef = useRef(onSessionExpired);
  onSessionExpiredRef.current = onSessionExpired;

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
      reqSeqRef.current += 1;
    };
  }, []);

  const [statusFilter, setStatusFilter] = useState('ALL');
  const [page, setPage] = useState(0);
  const [data, setData] = useState<StudentSubmissionHistoryData | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const loadHistory = useCallback(async () => {
    const seq = ++reqSeqRef.current;
    setLoading(true);
    setError(null);
    try {
      const result = await fetchMySubmissions({ status: statusFilter, page, size: 15 });
      if (!mountedRef.current || seq !== reqSeqRef.current) return;
      setData(result);
    } catch (err) {
      if (!mountedRef.current || seq !== reqSeqRef.current) return;
      if (err instanceof AuthApiError && (err.status === 401 || err.errorCode === 'MFA_REQUIRED')) {
        onSessionExpiredRef.current();
        return;
      }
      setError(err instanceof Error ? err.message : 'Không thể tải lịch sử phản hồi.');
    } finally {
      if (mountedRef.current && seq === reqSeqRef.current) setLoading(false);
    }
  }, [statusFilter, page]);

  useEffect(() => {
    void loadHistory();
  }, [loadHistory, refreshKey]);

  return (
    <section className="space-y-5 text-xs">
      {/* SIMULATED Wallet Breakdown */}
      <div className="bg-white rounded-2xl border border-slate-200 p-5 shadow-xs space-y-3">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div className="flex items-center gap-2">
            <Wallet className="w-4 h-4 text-indigo-900" aria-hidden="true" />
            <h2 className="text-sm font-bold text-slate-900">Số dư ví sinh viên (Chế độ mô phỏng SIMULATED)</h2>
          </div>
          <span className="text-[11px] font-medium px-2.5 py-0.5 rounded-full bg-amber-50 border border-amber-300 text-amber-900">
            Gate B tiền thật đang đóng
          </span>
        </div>

        <div className="grid grid-cols-1 sm:grid-cols-3 gap-3">
          <div className="rounded-xl border border-emerald-200 bg-emerald-50/70 p-4">
            <div className="text-emerald-900 font-medium">Số dư khả dụng</div>
            <div className="text-xl font-bold text-emerald-950 tabular-nums mt-1">
              {data ? formatVnd(data.walletAvailableVnd) : '—'}
            </div>
            <div className="text-[11px] text-emerald-800 mt-1">Đã duyệt, đủ điều kiện rút (tối thiểu 30.000đ)</div>
          </div>
          <div className="rounded-xl border border-amber-200 bg-amber-50/70 p-4">
            <div className="text-amber-900 font-medium">Thưởng đang chờ duyệt</div>
            <div className="text-xl font-bold text-amber-950 tabular-nums mt-1">
              {data ? formatVnd(data.studentPendingRewardVnd ?? data.walletPendingVnd) : '—'}
            </div>
            <div className="text-[11px] text-amber-800 mt-1">
              Chưa được rút cho đến khi phản hồi được duyệt.
            </div>
            {data && ((data.studentWithdrawingVnd ?? 0) > 0 || (data.creatorSurveyEscrowVnd ?? 0) > 0) && (
              <div className="text-[11px] text-amber-900/90 mt-1.5 pt-1.5 border-t border-amber-200/80 tabular-nums space-y-0.5">
                {(data.studentWithdrawingVnd ?? 0) > 0 && (
                  <div>Đang giữ rút: {formatVnd(data.studentWithdrawingVnd ?? 0)}</div>
                )}
                {(data.creatorSurveyEscrowVnd ?? 0) > 0 && (
                  <div>Tạm giữ ngân sách khảo sát (vai trò người đăng): {formatVnd(data.creatorSurveyEscrowVnd ?? 0)}</div>
                )}
              </div>
            )}
          </div>
          <div className="rounded-xl border border-slate-200 bg-slate-50 p-4">
            <div className="text-slate-700 font-medium">Tổng thưởng đã nhận</div>
            <div className="text-xl font-bold text-slate-900 tabular-nums mt-1">
              {data ? formatVnd(data.walletTotalEarnedVnd) : '—'}
            </div>
            <div className="text-[11px] text-slate-600 mt-1">Tích lũy các phản hồi đã duyệt hợp lệ</div>
          </div>
        </div>
      </div>

      {/* Filters & Refresh */}
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex flex-wrap items-center gap-1.5" role="group" aria-label="Lọc lịch sử phản hồi">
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
        <button
          type="button"
          disabled={loading}
          onClick={() => void loadHistory()}
          className="px-3 py-1.5 rounded-lg border border-slate-300 bg-white hover:bg-slate-50 text-slate-700 font-medium inline-flex items-center gap-1.5 disabled:opacity-50"
        >
          <RefreshCw className={`w-3.5 h-3.5 ${loading ? 'animate-spin' : ''}`} aria-hidden="true" />
          <span>Làm mới</span>
        </button>
      </div>

      {error && (
        <div role="alert" className="rounded-xl border border-rose-300 bg-rose-50 px-4 py-3 text-rose-900 flex items-center gap-2">
          <AlertCircle className="w-4 h-4 shrink-0" aria-hidden="true" />
          <span>{error}</span>
        </div>
      )}

      {/* History Table */}
      <div
        tabIndex={0}
        role="region"
        aria-labelledby={tableCaptionId}
        className="overflow-auto rounded-2xl border border-slate-200 bg-white shadow-xs"
      >
        <table className="w-full text-left border-separate border-spacing-0">
          <caption id={tableCaptionId} className="visually-hidden">
            Lịch sử các phản hồi khảo sát đã nộp của sinh viên
          </caption>
          <thead className="bg-slate-100 text-slate-700 font-semibold">
            <tr>
              <th scope="col" className="px-4 py-3 border-b border-slate-200">Khảo sát</th>
              <th scope="col" className="px-4 py-3 border-b border-slate-200 whitespace-nowrap">Mã lượt làm</th>
              <th scope="col" className="px-4 py-3 border-b border-slate-200 whitespace-nowrap">Thưởng (mô phỏng)</th>
              <th scope="col" className="px-4 py-3 border-b border-slate-200">Trạng thái &amp; Lý do</th>
              <th scope="col" className="px-4 py-3 border-b border-slate-200 whitespace-nowrap">Thời gian</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-200">
            {loading && !data ? (
              <tr>
                <td colSpan={5} className="px-4 py-8 text-center text-slate-500">
                  Đang tải lịch sử phản hồi...
                </td>
              </tr>
            ) : !data || data.page.items.length === 0 ? (
              <tr>
                <td colSpan={5} className="px-4 py-8 text-center text-slate-500">
                  Bạn chưa có phản hồi khảo sát nào trong mục này.
                </td>
              </tr>
            ) : (
              data.page.items.map((item) => {
                const badge = STATUS_BADGES[item.status] ?? {
                  label: item.status,
                  className: 'bg-slate-100 text-slate-700 border-slate-300',
                };
                return (
                  <tr key={item.submissionId} className="hover:bg-slate-50/70">
                    <th scope="row" className="px-4 py-3.5 font-semibold text-slate-900 align-top">
                      <div>{item.surveyTitle}</div>
                      <div className="text-[11px] font-normal text-slate-500 mt-0.5 tabular-nums">
                        Thời gian làm: {item.durationSeconds}s
                        {item.minDurationSeconds !== null ? ` (tối thiểu ${item.minDurationSeconds}s)` : ''}
                      </div>
                    </th>
                    <td className="px-4 py-3.5 font-mono text-slate-800 whitespace-nowrap align-top">
                      {item.attemptRef ?? `SUB-${item.submissionId}`}
                    </td>
                    <td className="px-4 py-3.5 whitespace-nowrap align-top tabular-nums font-semibold text-slate-900">
                      {item.reservedRewardVnd !== null ? formatVnd(item.reservedRewardVnd) : '—'}
                    </td>
                    <td className="px-4 py-3.5 align-top space-y-1">
                      <span className={`inline-flex px-2.5 py-0.5 rounded-full border text-[11px] font-semibold ${badge.className}`}>
                        {badge.label}
                      </span>
                      {item.tooFastFlag && (
                        <div className="text-[11px] text-purple-800 flex items-center gap-1">
                          <AlertTriangle className="w-3 h-3 shrink-0" aria-hidden="true" />
                          <span>Nộp nhanh hơn 50% ước tính (chờ Admin độc lập)</span>
                        </div>
                      )}
                      {item.status === 'PENDING' && item.autoApproveDueAt && (
                        <div className="text-[11px] text-slate-600 flex items-center gap-1">
                          <Clock className="w-3 h-3 shrink-0" aria-hidden="true" />
                          <span>Dự kiến tự duyệt sau 72h: {formatDateTime(item.autoApproveDueAt)}</span>
                        </div>
                      )}
                      {item.status === 'REJECTED' && (
                        <div className="rounded-lg border border-rose-200 bg-rose-50/70 p-2 text-[11px] text-rose-900 space-y-0.5 max-w-md">
                          {item.rejectionReasonCode && (
                            <div className="font-semibold">
                              {REJECTION_REASON_LABELS[item.rejectionReasonCode] ?? item.rejectionReasonCode}
                            </div>
                          )}
                          {item.rejectionReason && <div>{item.rejectionReason}</div>}
                          {item.appealDeadlineAt && (
                            <div className="text-rose-800 font-medium pt-0.5">
                              Hạn khiếu nại (3 ngày làm việc): {formatDateTime(item.appealDeadlineAt)}
                            </div>
                          )}
                        </div>
                      )}
                    </td>
                    <td className="px-4 py-3.5 whitespace-nowrap align-top tabular-nums text-slate-700">
                      <div>Nộp: {formatDateTime(item.submittedAt)}</div>
                      {item.reviewedAt && (
                        <div className="text-[11px] text-slate-500">
                          Xử lý: {formatDateTime(item.reviewedAt)}
                        </div>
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
              className="px-3 py-1.5 rounded-lg border border-slate-300 bg-white hover:bg-slate-50 inline-flex items-center gap-1 disabled:opacity-40"
            >
              <ChevronLeft className="w-3.5 h-3.5" aria-hidden="true" />
              <span>Trước</span>
            </button>
            <button
              type="button"
              disabled={page + 1 >= data.page.totalPages || loading}
              onClick={() => setPage((p) => p + 1)}
              className="px-3 py-1.5 rounded-lg border border-slate-300 bg-white hover:bg-slate-50 inline-flex items-center gap-1 disabled:opacity-40"
            >
              <span>Sau</span>
              <ChevronRight className="w-3.5 h-3.5" aria-hidden="true" />
            </button>
          </div>
        </div>
      )}
    </section>
  );
};
