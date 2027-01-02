import React, { useCallback, useEffect, useId, useRef, useState } from 'react';
import {
  Ban,
  CalendarPlus,
  ChevronLeft,
  ChevronRight,
  ExternalLink,
  Eye,
  Inbox,
  PauseCircle,
  Pencil,
  PlayCircle,
  PlusCircle,
  RefreshCw,
  Search,
  Send,
} from 'lucide-react';
import { AuthApiError } from '../services/auth/authApi';
import { ExtendDeadlineModal } from './ExtendDeadlineModal';
import { CreatorSubmissionsModal } from './CreatorSubmissionsModal';
import {
  cancelSurvey,
  fetchCreatorDashboard,
  isSafeHttpsUrl,
  pauseSurvey,
  resumeSurvey,
  type BackendSurvey,
  type CreatorDashboardData,
  type CreatorSurveyDashboardItem,
  type SurveyStatus,
} from '../services/survey/surveyApi';
import { formatVnd } from '../services/survey/surveyValidation';

interface CreatorDashboardSectionProps {
  refreshKey: number;
  notice: string | null;
  onNotice: (message: string | null) => void;
  onCreateNew: () => void;
  onEditDraft: (survey: BackendSurvey) => void;
  onSubmitDraft: (survey: BackendSurvey) => void;
  onViewDetail: (surveyId: number) => void;
  onSessionExpired: () => void;
}

const STATUS_BADGES: Record<SurveyStatus, { label: string; className: string }> = {
  DRAFT: { label: 'Bản nháp', className: 'bg-slate-100 text-slate-800 border-slate-300' },
  PENDING_APPROVAL: { label: 'Chờ duyệt', className: 'bg-amber-50 text-amber-900 border-amber-300' },
  ACTIVE: { label: 'Đang mở', className: 'bg-emerald-50 text-emerald-900 border-emerald-300' },
  PAUSED: { label: 'Tạm dừng', className: 'bg-sky-50 text-sky-900 border-sky-300' },
  COMPLETED: { label: 'Hoàn thành', className: 'bg-indigo-50 text-indigo-900 border-indigo-200' },
  CLOSED: { label: 'Đã đóng', className: 'bg-slate-200 text-slate-700 border-slate-300' },
  REJECTED: { label: 'Bị từ chối', className: 'bg-rose-50 text-rose-900 border-rose-300' },
  CANCELLED: { label: 'Đã hủy', className: 'bg-slate-100 text-slate-600 border-slate-300' },
};

const PAGE_SIZE = 10;

function toBackendSurveyStub(item: CreatorSurveyDashboardItem): BackendSurvey {
  return {
    id: item.id,
    creatorId: item.creatorId,
    researchGroupId: item.researchGroupId,
    title: item.title,
    description: item.description,
    researchPurpose: item.researchPurpose,
    consentText: item.consentText,
    externalFormUrl: item.externalFormUrl,
    durationMinutes: item.durationMinutes,
    targetResponses: item.targetResponses,
    currentResponses: item.currentResponses,
    pricePerResponse: item.pricePerResponse,
    rewardPerResponse: item.rewardPerResponse,
    platformFeePerResponse: item.platformFeePerResponse,
    totalBudget: item.totalBudget,
    pricingTier: item.pricingTier,
    pricingConfigVersion: item.pricingConfigVersion,
    rewardRateBpsSnapshot: item.rewardRateBpsSnapshot,
    pricingSnapshotAt: item.pricingSnapshotAt,
    status: item.status,
    targetFaculty: item.targetFaculty,
    targetMajor: item.targetMajor,
    targetAcademicYear: item.targetAcademicYear,
    targetBatch: item.targetBatch,
    deadlineAt: item.deadlineAt,
    submittedAt: item.submittedAt,
    quoteConfirmedAt: item.quoteConfirmedAt,
    quoteConfirmedBudgetVnd: item.quoteConfirmedBudgetVnd,
    approvedAt: item.approvedAt,
    approvalHoldId: item.approvalHoldId,
    rejectedAt: item.rejectedAt,
    rejectionReason: item.rejectionReason,
    cancelledAt: item.cancelledAt,
    releaseMode: item.releaseMode,
    secretCompletionCode: item.secretCompletionCode ?? undefined,
    createdAt: item.createdAt,
    updatedAt: item.updatedAt,
  };
}

function formatDateTime(iso: string | null | undefined): string {
  if (!iso) return 'Không giới hạn';
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return iso;
  return date.toLocaleString('vi-VN', {
    day: '2-digit',
    month: '2-digit',
    year: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  });
}

export const CreatorDashboardSection: React.FC<CreatorDashboardSectionProps> = ({
  refreshKey,
  notice,
  onNotice,
  onCreateNew,
  onEditDraft,
  onSubmitDraft,
  onViewDetail,
  onSessionExpired,
}) => {
  const statusSelectId = useId();
  const searchInputId = useId();
  const reqSeqRef = useRef(0);
  const mountedRef = useRef(true);
  const onSessionExpiredRef = useRef(onSessionExpired);
  onSessionExpiredRef.current = onSessionExpired;
  const onNoticeRef = useRef(onNotice);
  onNoticeRef.current = onNotice;

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
    };
  }, []);

  const [statusFilter, setStatusFilter] = useState<'ALL' | SurveyStatus>('ALL');
  const [searchInput, setSearchInput] = useState('');
  const [appliedSearch, setAppliedSearch] = useState('');
  const [page, setPage] = useState(0);

  const [data, setData] = useState<CreatorDashboardData | null>(null);
  const [loading, setLoading] = useState(false);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [actionError, setActionError] = useState<string | null>(null);
  const [cancellingSurveyId, setCancellingSurveyId] = useState<number | null>(null);
  const [confirmCancelSurveyId, setConfirmCancelSurveyId] = useState<number | null>(null);
  const [confirmPauseSurveyId, setConfirmPauseSurveyId] = useState<number | null>(null);
  const [busySurveyId, setBusySurveyId] = useState<number | null>(null);
  const [extendTargetSurvey, setExtendTargetSurvey] = useState<CreatorSurveyDashboardItem | null>(null);
  const [submissionsSurveyId, setSubmissionsSurveyId] = useState<number | null>(null);

  const loadDashboard = useCallback(async () => {
    const seq = ++reqSeqRef.current;
    setLoading(true);
    setLoadError(null);
    try {
      const result = await fetchCreatorDashboard({
        page,
        size: PAGE_SIZE,
        status: statusFilter,
        search: appliedSearch,
      });
      if (seq !== reqSeqRef.current) return;
      if (result.surveys.totalPages > 0 && page >= result.surveys.totalPages) {
        setPage(result.surveys.totalPages - 1);
        return;
      }
      if (result.surveys.totalPages === 0 && page > 0) {
        setPage(0);
        return;
      }
      setData(result);
    } catch (err) {
      if (seq !== reqSeqRef.current) return;
      if (err instanceof AuthApiError && (err.status === 401 || err.errorCode === 'MFA_REQUIRED')) {
        onSessionExpiredRef.current();
        return;
      }
      setLoadError(err instanceof Error ? err.message : 'Không thể tải dashboard người đăng.');
    } finally {
      if (seq === reqSeqRef.current) {
        setLoading(false);
      }
    }
  }, [page, statusFilter, appliedSearch]);

  useEffect(() => {
    void loadDashboard();
    return () => {
      reqSeqRef.current += 1;
    };
  }, [loadDashboard, refreshKey]);

  const handleSearchSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    setPage(0);
    setAppliedSearch(searchInput.trim());
  };

  const handleCancelSurvey = async (item: CreatorSurveyDashboardItem) => {
    setActionError(null);
    onNoticeRef.current(null);
    setConfirmCancelSurveyId(null);
    setCancellingSurveyId(item.id);
    try {
      const result = await cancelSurvey(item.id);
      if (!mountedRef.current) return;
      onNoticeRef.current(result.message);
      await loadDashboard();
    } catch (err) {
      if (!mountedRef.current) return;
      if (err instanceof AuthApiError && (err.status === 401 || err.errorCode === 'MFA_REQUIRED')) {
        onSessionExpiredRef.current();
        return;
      }
      setActionError(err instanceof Error ? err.message : 'Không thể hủy khảo sát.');
    } finally {
      if (mountedRef.current) {
        setCancellingSurveyId(null);
      }
    }
  };

  const handlePauseSurvey = async (item: CreatorSurveyDashboardItem) => {
    setActionError(null);
    onNoticeRef.current(null);
    setConfirmPauseSurveyId(null);
    setBusySurveyId(item.id);
    try {
      const result = await pauseSurvey(item.id);
      if (!mountedRef.current) return;
      onNoticeRef.current(result.message);
      await loadDashboard();
    } catch (err) {
      if (!mountedRef.current) return;
      if (err instanceof AuthApiError && (err.status === 401 || err.errorCode === 'MFA_REQUIRED')) {
        onSessionExpiredRef.current();
        return;
      }
      setActionError(err instanceof Error ? err.message : 'Không thể tạm dừng khảo sát.');
    } finally {
      if (mountedRef.current) {
        setBusySurveyId(null);
      }
    }
  };

  const handleResumeSurvey = async (item: CreatorSurveyDashboardItem) => {
    setActionError(null);
    onNoticeRef.current(null);
    setBusySurveyId(item.id);
    try {
      const result = await resumeSurvey(item.id);
      if (!mountedRef.current) return;
      onNoticeRef.current(result.message);
      await loadDashboard();
    } catch (err) {
      if (!mountedRef.current) return;
      if (err instanceof AuthApiError && (err.status === 401 || err.errorCode === 'MFA_REQUIRED')) {
        onSessionExpiredRef.current();
        return;
      }
      setActionError(err instanceof Error ? err.message : 'Không thể mở lại khảo sát.');
    } finally {
      if (mountedRef.current) {
        setBusySurveyId(null);
      }
    }
  };

  const summary = data?.summary;
  const paged = data?.surveys;

  return (
    <section
      aria-label="Dashboard người đăng"
      className="bg-white rounded-2xl border border-slate-200 p-6 shadow-xs space-y-5"
    >
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h2 className="text-base font-bold text-slate-900">
            Dashboard người đăng khảo sát
          </h2>
          <p className="text-xs text-slate-600 mt-0.5">
            Chỉ hiển thị khảo sát, số dư ví và ngân sách tạm giữ thuộc chính tài khoản của bạn (chế độ <code>SIMULATED</code>).
          </p>
        </div>
        <div className="flex items-center gap-2">
          <button
            type="button"
            onClick={() => void loadDashboard()}
            disabled={loading}
            className="px-3 py-1.5 rounded-lg border border-slate-300 text-xs font-medium text-slate-700 hover:bg-slate-50 inline-flex items-center gap-1.5 disabled:opacity-50"
          >
            <RefreshCw className={`w-3.5 h-3.5 ${loading ? 'animate-spin' : ''}`} aria-hidden="true" />
            <span>Làm mới</span>
          </button>
          <button
            type="button"
            onClick={onCreateNew}
            className="px-3 py-1.5 rounded-lg bg-indigo-950 hover:bg-indigo-900 text-white text-xs font-semibold inline-flex items-center gap-1.5"
          >
            <PlusCircle className="w-3.5 h-3.5" aria-hidden="true" />
            <span>Tạo bản nháp</span>
          </button>
        </div>
      </div>

      {/* Summary KPI cards */}
      {summary && (
        <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-3 text-xs tabular-nums">
          <div className="rounded-xl border border-slate-200 bg-slate-50 p-4 space-y-1">
            <div className="text-slate-600 font-medium">Tổng khảo sát</div>
            <div className="text-2xl font-bold text-slate-900">{summary.totalSurveys}</div>
            <div className="text-[11px] text-slate-600">
              Nháp: {summary.draftCount} · Chờ duyệt: {summary.pendingApprovalCount} · Đang mở: {summary.activeCount} · Từ chối: {summary.rejectedCount} · Đóng: {summary.closedCount} · Hủy: {summary.cancelledCount}
            </div>
          </div>
          <div className="rounded-xl border border-indigo-200 bg-indigo-50/70 p-4 space-y-1">
            <div className="text-indigo-900 font-medium">Tiến độ mẫu đã công khai</div>
            <div className="text-2xl font-bold font-mono text-indigo-950">
              {summary.publishedCurrentResponses} / {summary.publishedTargetResponses}
            </div>
            <div className="text-[11px] text-indigo-800">
              Hoàn thành: {summary.completedCount} · Tạm dừng: {summary.pausedCount}
            </div>
          </div>
          <div className="rounded-xl border border-emerald-200 bg-emerald-50 p-4 space-y-1">
            <div className="text-emerald-900 font-medium">Số dư ví khả dụng ({summary.releaseMode})</div>
            <div className="text-xl font-bold font-mono text-emerald-950">
              {formatVnd(summary.walletAvailableBalanceVnd)}
            </div>
            <div className="text-[11px] text-emerald-800">
              Chờ xử lý: {formatVnd(summary.walletPendingBalanceVnd)}
            </div>
          </div>
          <div className="rounded-xl border border-amber-200 bg-amber-50 p-4 space-y-1">
            <div className="text-amber-900 font-medium">Ngân sách đang tạm giữ</div>
            <div className="text-xl font-bold font-mono text-amber-950">
              {formatVnd(summary.totalActiveHoldRemainingVnd)}
            </div>
            <div className="text-[11px] text-amber-800">
              Tổng hold gốc: {formatVnd(summary.totalActiveHoldAmountVnd)}
            </div>
          </div>
        </div>
      )}

      {/* Filter & search controls */}
      <form onSubmit={handleSearchSubmit} className="grid grid-cols-1 md:grid-cols-12 gap-3 text-xs items-end">
        <div className="md:col-span-4 space-y-1">
          <label htmlFor={statusSelectId} className="block font-medium text-slate-700">
            Trạng thái
          </label>
          <select
            id={statusSelectId}
            value={statusFilter}
            onChange={(e) => {
              setStatusFilter(e.target.value as 'ALL' | SurveyStatus);
              setPage(0);
            }}
            className="w-full px-3 py-2 border border-slate-300 rounded-lg bg-white text-slate-900 focus:ring-1 focus:ring-indigo-900"
          >
            <option value="ALL">Tất cả trạng thái</option>
            <option value="DRAFT">Bản nháp (DRAFT)</option>
            <option value="PENDING_APPROVAL">Chờ duyệt (PENDING_APPROVAL)</option>
            <option value="ACTIVE">Đang mở (ACTIVE)</option>
            <option value="PAUSED">Tạm dừng (PAUSED)</option>
            <option value="COMPLETED">Hoàn thành (COMPLETED)</option>
            <option value="CLOSED">Đã đóng (CLOSED)</option>
            <option value="REJECTED">Bị từ chối (REJECTED)</option>
            <option value="CANCELLED">Đã hủy (CANCELLED)</option>
          </select>
        </div>

        <div className="md:col-span-6 space-y-1">
          <label htmlFor={searchInputId} className="block font-medium text-slate-700">
            Tìm kiếm
          </label>
          <input
            id={searchInputId}
            type="search"
            maxLength={200}
            value={searchInput}
            onChange={(e) => setSearchInput(e.target.value)}
            placeholder="Tìm theo tiêu đề, nhóm NCKH, khoa hoặc ngành..."
            className="w-full px-3 py-2 border border-slate-300 rounded-lg text-slate-900 focus:ring-1 focus:ring-indigo-900"
          />
        </div>

        <div className="md:col-span-2 flex gap-2">
          <button
            type="submit"
            className="flex-1 px-3 py-2 rounded-lg bg-indigo-950 hover:bg-indigo-900 text-white font-semibold inline-flex items-center justify-center gap-1.5"
          >
            <Search className="w-3.5 h-3.5" aria-hidden="true" />
            <span>Lọc</span>
          </button>
        </div>
      </form>

      {notice && (
        <div role="status" className="rounded-xl border border-emerald-200 bg-emerald-50 px-4 py-2.5 text-xs text-emerald-950">
          {notice}
        </div>
      )}

      {actionError && (
        <div role="alert" className="rounded-xl border border-rose-200 bg-rose-50 px-4 py-2.5 text-xs text-rose-900">
          {actionError}
        </div>
      )}

      {loadError ? (
        <div role="alert" className="rounded-xl border border-rose-200 bg-rose-50 px-4 py-2.5 text-xs text-rose-900">
          {loadError}
        </div>
      ) : !paged || paged.items.length === 0 ? (
        <div role={loading ? 'status' : undefined} className="rounded-xl border border-dashed border-slate-300 bg-slate-50 px-4 py-8 text-center text-xs text-slate-600">
          {loading
            ? 'Đang tải danh sách khảo sát...'
            : 'Không có khảo sát nào khớp bộ lọc. Nhấn "Tạo bản nháp" để bắt đầu.'}
        </div>
      ) : (
        <div className="divide-y divide-slate-200 border border-slate-200 rounded-xl overflow-hidden">
          {paged.items.map((item) => {
            const badge = STATUS_BADGES[item.status] ?? {
              label: item.status,
              className: 'bg-slate-100 text-slate-800 border-slate-300',
            };
            return (
              <div
                key={item.id}
                className="p-4 bg-white flex flex-col xl:flex-row xl:items-center justify-between gap-4 text-xs"
              >
                <div className="space-y-1.5 min-w-0">
                  <div className="flex flex-wrap items-center gap-2">
                    <span className={`inline-flex items-center px-2 py-0.5 rounded-full border font-semibold text-[11px] ${badge.className}`}>
                      {badge.label}
                    </span>
                    {item.pricingTier && (
                      <span className="font-mono text-[11px] bg-indigo-50 text-indigo-900 border border-indigo-200 px-2 py-0.5 rounded">
                        Bậc {item.pricingTier} · v{item.pricingConfigVersion ?? '?'}
                      </span>
                    )}
                    <span className="font-mono text-[11px] text-slate-500">#{item.id}</span>
                  </div>

                  <h3 className="text-sm font-bold text-slate-900 break-words">
                    {item.title}
                  </h3>

                  <div className="flex flex-wrap items-center gap-x-4 gap-y-1 text-slate-600 tabular-nums">
                    <span>
                      Suất:{' '}
                      <strong className="font-mono text-slate-900">
                        {item.currentResponses}/{item.targetResponses}
                      </strong>{' '}
                      (còn {item.remainingSlots})
                    </span>
                    <span>
                      Thưởng:{' '}
                      <strong className="font-mono text-emerald-800">{formatVnd(item.rewardPerResponse)}</strong>
                    </span>
                    <span>{item.durationMinutes} phút</span>
                    <span>
                      Ngân sách:{' '}
                      <strong className="font-mono text-slate-900">{formatVnd(item.totalBudget)}</strong>
                    </span>
                    <span>Hạn: {formatDateTime(item.deadlineAt)}</span>
                    {isSafeHttpsUrl(item.externalFormUrl) && (
                      <a
                        href={item.externalFormUrl}
                        target="_blank"
                        rel="noopener noreferrer"
                        className="inline-flex items-center gap-1 text-indigo-700 hover:underline"
                      >
                        <span>Mở form ngoài</span>
                        <ExternalLink className="w-3 h-3" aria-hidden="true" />
                      </a>
                    )}
                  </div>

                  <div className="text-[11px] text-slate-500">
                    Đối tượng: {item.targetFaculty || 'Mọi khoa'} · {item.targetMajor || 'Mọi ngành'} ·{' '}
                    {item.targetAcademicYear ? `Năm ${item.targetAcademicYear}` : 'Mọi năm'}
                  </div>

                  {(item.status === 'ACTIVE' || item.status === 'PAUSED') && item.approvalHoldId != null && (
                    <p className="text-[11px] font-medium text-emerald-800 tabular-nums">
                      Đã duyệt · Hold #{item.approvalHoldId} ({item.holdRemainingVnd != null ? formatVnd(item.holdRemainingVnd) : '—'})
                    </p>
                  )}

                  {(item.deadlineExtensionCount ?? 0) > 0 && (
                    <p className="text-[11px] font-medium text-indigo-800 tabular-nums">
                      Đã gia hạn {item.deadlineExtensionCount} lần (giữ nguyên giá &amp; ngân sách tạm giữ)
                    </p>
                  )}

                  {item.status === 'REJECTED' && item.rejectionReason && (
                    <div className="rounded-lg border border-rose-200 bg-rose-50 px-3 py-1.5 text-[11px] text-rose-900">
                      <strong>Lý do từ chối:</strong> {item.rejectionReason}
                    </div>
                  )}
                </div>

                <div className="flex flex-wrap items-center gap-2 shrink-0">
                  <button
                    type="button"
                    onClick={() => onViewDetail(item.id)}
                    className="px-3 py-1.5 rounded-lg border border-slate-300 text-slate-800 hover:bg-slate-50 font-medium inline-flex items-center gap-1.5"
                  >
                    <Eye className="w-3.5 h-3.5" aria-hidden="true" />
                    <span>Chi tiết</span>
                  </button>
                  {(item.status === 'ACTIVE' || item.status === 'PAUSED' || item.status === 'COMPLETED' || item.status === 'CLOSED') && (
                    <button
                      type="button"
                      onClick={() => setSubmissionsSurveyId(item.id)}
                      className="px-3 py-1.5 rounded-lg border border-indigo-300 bg-indigo-50 text-indigo-950 hover:bg-indigo-100 font-semibold inline-flex items-center gap-1.5"
                    >
                      <Inbox className="w-3.5 h-3.5" aria-hidden="true" />
                      <span>Phản hồi</span>
                    </button>
                  )}
                  {item.status === 'DRAFT' && (
                    <>
                      <button
                        type="button"
                        onClick={() => onEditDraft(toBackendSurveyStub(item))}
                        className="px-3 py-1.5 rounded-lg border border-slate-300 text-slate-800 hover:bg-slate-50 font-medium inline-flex items-center gap-1.5"
                      >
                        <Pencil className="w-3.5 h-3.5" aria-hidden="true" />
                        <span>Sửa nháp</span>
                      </button>
                      <button
                        type="button"
                        onClick={() => onSubmitDraft(toBackendSurveyStub(item))}
                        className="px-3 py-1.5 rounded-lg bg-indigo-950 hover:bg-indigo-900 text-white font-semibold inline-flex items-center gap-1.5"
                      >
                        <Send className="w-3.5 h-3.5" aria-hidden="true" />
                        <span>Báo giá &amp; Gửi duyệt</span>
                      </button>
                    </>
                  )}
                  {item.status === 'ACTIVE' && !item.deadlinePassed && (
                    confirmPauseSurveyId === item.id ? (
                      <div className="inline-flex items-center gap-1.5">
                        <button
                          type="button"
                          disabled={busySurveyId === item.id}
                          onClick={() => void handlePauseSurvey(item)}
                          className="px-3 py-1.5 rounded-lg bg-sky-700 hover:bg-sky-800 text-white font-semibold disabled:opacity-50"
                        >
                          {busySurveyId === item.id ? 'Đang tạm dừng...' : 'Xác nhận tạm dừng'}
                        </button>
                        <button
                          type="button"
                          disabled={busySurveyId === item.id}
                          onClick={() => setConfirmPauseSurveyId(null)}
                          className="px-2.5 py-1.5 rounded-lg border border-slate-300 text-slate-700 hover:bg-slate-50 font-medium"
                        >
                          Giữ mở
                        </button>
                      </div>
                    ) : (
                      <button
                        type="button"
                        disabled={busySurveyId === item.id}
                        onClick={() => setConfirmPauseSurveyId(item.id)}
                        className="px-3 py-1.5 rounded-lg border border-sky-300 text-sky-900 hover:bg-sky-50 font-medium inline-flex items-center gap-1.5 disabled:opacity-50"
                      >
                        <PauseCircle className="w-3.5 h-3.5" aria-hidden="true" />
                        <span>Tạm dừng</span>
                      </button>
                    )
                  )}
                  {item.status === 'PAUSED' && !item.deadlinePassed && item.remainingSlots > 0 && (
                    <button
                      type="button"
                      disabled={busySurveyId === item.id}
                      onClick={() => void handleResumeSurvey(item)}
                      className="px-3 py-1.5 rounded-lg bg-emerald-700 hover:bg-emerald-800 text-white font-semibold inline-flex items-center gap-1.5 disabled:opacity-50"
                    >
                      <PlayCircle className="w-3.5 h-3.5" aria-hidden="true" />
                      <span>{busySurveyId === item.id ? 'Đang mở...' : 'Mở lại'}</span>
                    </button>
                  )}
                  {(item.status === 'ACTIVE' || item.status === 'PAUSED') && !item.deadlinePassed && item.remainingSlots > 0 && (
                    <button
                      type="button"
                      disabled={busySurveyId === item.id}
                      onClick={() => setExtendTargetSurvey(item)}
                      className="px-3 py-1.5 rounded-lg border border-indigo-300 text-indigo-900 hover:bg-indigo-50 font-medium inline-flex items-center gap-1.5 disabled:opacity-50"
                    >
                      <CalendarPlus className="w-3.5 h-3.5" aria-hidden="true" />
                      <span>Gia hạn</span>
                    </button>
                  )}
                  {(item.status === 'DRAFT' || item.status === 'PENDING_APPROVAL') && (
                    confirmCancelSurveyId === item.id ? (
                      <div className="inline-flex items-center gap-1.5">
                        <button
                          type="button"
                          disabled={cancellingSurveyId === item.id}
                          onClick={() => void handleCancelSurvey(item)}
                          className="px-3 py-1.5 rounded-lg bg-rose-700 hover:bg-rose-800 text-white font-semibold disabled:opacity-50"
                        >
                          {cancellingSurveyId === item.id ? 'Đang hủy...' : 'Xác nhận hủy'}
                        </button>
                        <button
                          type="button"
                          disabled={cancellingSurveyId === item.id}
                          onClick={() => setConfirmCancelSurveyId(null)}
                          className="px-2.5 py-1.5 rounded-lg border border-slate-300 text-slate-700 hover:bg-slate-50 font-medium"
                        >
                          Giữ lại
                        </button>
                      </div>
                    ) : (
                      <button
                        type="button"
                        disabled={cancellingSurveyId === item.id}
                        onClick={() => setConfirmCancelSurveyId(item.id)}
                        className="px-3 py-1.5 rounded-lg border border-rose-300 text-rose-800 hover:bg-rose-50 font-medium inline-flex items-center gap-1.5 disabled:opacity-50"
                      >
                        <Ban className="w-3.5 h-3.5" aria-hidden="true" />
                        <span>Hủy</span>
                      </button>
                    )
                  )}
                </div>
              </div>
            );
          })}
        </div>
      )}

      {/* Pagination */}
      {paged && (paged.totalPages > 0 || page > 0) && (
        <div className="flex flex-wrap items-center justify-between gap-3 text-xs text-slate-600 pt-1">
          <span className="tabular-nums">
            Trang <strong>{page + 1}</strong> / {Math.max(1, paged.totalPages)} ({paged.totalElements} khảo sát)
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
      <ExtendDeadlineModal
        survey={extendTargetSurvey}
        onClose={() => setExtendTargetSurvey(null)}
        onExtended={(_survey, message) => {
          onNoticeRef.current(message);
          void loadDashboard();
        }}
        onSessionExpired={() => onSessionExpiredRef.current()}
      />
      <CreatorSubmissionsModal
        surveyId={submissionsSurveyId}
        onClose={() => setSubmissionsSurveyId(null)}
        onSessionExpired={() => onSessionExpiredRef.current()}
        onReviewed={() => {
          void loadDashboard();
        }}
      />
    </section>
  );
};
