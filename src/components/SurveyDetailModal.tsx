import React, { useEffect, useId, useRef, useState } from 'react';
import {
  AlertTriangle,
  CheckCircle2,
  Clock,
  ExternalLink,
  Eye,
  EyeOff,
  Lock,
  ShieldCheck,
  Users,
  X,
} from 'lucide-react';
import { AuthApiError } from '../services/auth/authApi';
import {
  fetchCreatorSurveyDetail,
  fetchSurveyDetail,
  isSafeHttpsUrl,
  type BackendSurvey,
  type CreatorSurveyDashboardItem,
  type SurveyStatus,
} from '../services/survey/surveyApi';
import { formatVnd } from '../services/survey/surveyValidation';

export type SurveyDetailModalMode = 'catalog' | 'creator';

interface SurveyDetailModalProps {
  surveyId: number | null;
  mode: SurveyDetailModalMode;
  onClose: () => void;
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

const BLOCK_REASON_LABELS: Record<string, string> = {
  SURVEY_NOT_ACTIVE: 'Khảo sát hiện không ở trạng thái đang mở (ACTIVE).',
  CREATOR_CANNOT_PARTICIPATE: 'Bạn là chủ sở hữu khảo sát này nên không thể tự tham gia.',
  SURVEY_DEADLINE_PASSED: 'Khảo sát đã quá hạn chót thu thập phản hồi.',
  SURVEY_FULL: 'Khảo sát đã thu thập đủ số lượng mẫu yêu cầu.',
  PROFILE_INCOMPLETE_FOR_TARGETING: 'Bạn cần bổ sung thông tin hồ sơ tự khai để kiểm tra điều kiện.',
  TARGET_CRITERIA_NOT_MET: 'Hồ sơ tự khai hiện chưa đáp ứng điều kiện đối tượng.',
};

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

export const SurveyDetailModal: React.FC<SurveyDetailModalProps> = ({
  surveyId,
  mode,
  onClose,
  onSessionExpired,
}) => {
  const dialogRef = useRef<HTMLDialogElement>(null);
  const reqSeqRef = useRef(0);
  const onSessionExpiredRef = useRef(onSessionExpired);
  onSessionExpiredRef.current = onSessionExpired;
  const titleId = useId();

  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [catalogDetail, setCatalogDetail] = useState<BackendSurvey | null>(null);
  const [creatorDetail, setCreatorDetail] = useState<CreatorSurveyDashboardItem | null>(null);
  const [showSecretCode, setShowSecretCode] = useState(false);

  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog) return;
    if (surveyId !== null) {
      if (!dialog.open) dialog.showModal();
    } else if (dialog.open) {
      dialog.close();
    }
  }, [surveyId]);

  useEffect(() => {
    if (surveyId === null) {
      reqSeqRef.current += 1;
      setLoading(false);
      setCatalogDetail(null);
      setCreatorDetail(null);
      setError(null);
      setShowSecretCode(false);
      return;
    }

    const seq = ++reqSeqRef.current;
    setLoading(true);
    setError(null);
    setCatalogDetail(null);
    setCreatorDetail(null);
    setShowSecretCode(false);

    const load = async () => {
      try {
        if (mode === 'creator') {
          const data = await fetchCreatorSurveyDetail(surveyId);
          if (seq !== reqSeqRef.current) return;
          setCreatorDetail(data);
          setCatalogDetail(null);
        } else {
          const data = await fetchSurveyDetail(surveyId);
          if (seq !== reqSeqRef.current) return;
          setCatalogDetail(data);
          setCreatorDetail(null);
        }
      } catch (err) {
        if (seq !== reqSeqRef.current) return;
        if (err instanceof AuthApiError && (err.status === 401 || err.errorCode === 'MFA_REQUIRED')) {
          onSessionExpiredRef.current();
          return;
        }
        setError(err instanceof Error ? err.message : 'Không thể tải chi tiết khảo sát.');
      } finally {
        if (seq === reqSeqRef.current) {
          setLoading(false);
        }
      }
    };

    void load();
    return () => {
      reqSeqRef.current += 1;
    };
  }, [surveyId, mode]);

  const item = mode === 'creator' ? creatorDetail : catalogDetail;
  const badge = item ? STATUS_BADGES[item.status] : null;
  const remainingSlots = item
    ? item.remainingSlots ?? Math.max(0, item.targetResponses - item.currentResponses)
    : 0;
  const progressPercent = item && item.targetResponses > 0
    ? Math.max(0, Math.min(100, Math.round((item.currentResponses / item.targetResponses) * 100)))
    : 0;

  return (
    <dialog
      ref={dialogRef}
      aria-labelledby={titleId}
      onCancel={(e) => {
        e.preventDefault();
        onClose();
      }}
      onClose={onClose}
      className="app-dialog m-auto bg-white rounded-2xl max-w-2xl w-[calc(100%-2rem)] max-h-[90vh] overflow-hidden shadow-2xl border border-slate-200 p-0"
    >
      <div className="flex flex-col max-h-[90vh]">
        <div className="px-6 py-4 border-b border-slate-200 bg-indigo-950 text-white flex items-start justify-between gap-3 shrink-0">
          <div className="space-y-1 min-w-0">
            <span className="text-[11px] font-semibold uppercase tracking-wider text-amber-300">
              {mode === 'creator' ? 'Chi tiết quản lý khảo sát (Chủ sở hữu)' : 'Chi tiết khảo sát'}
            </span>
            <h2 id={titleId} className="text-base font-bold text-white leading-snug break-words">
              {item ? item.title : 'Đang tải thông tin...'}
            </h2>
          </div>
          <button
            type="button"
            aria-label="Đóng chi tiết khảo sát"
            onClick={onClose}
            className="p-1.5 rounded-md text-white/80 hover:text-white hover:bg-white/10 shrink-0"
          >
            <X className="w-5 h-5" aria-hidden="true" />
          </button>
        </div>

        <div className="p-6 overflow-y-auto space-y-5 text-xs">
          {loading && (
            <div role="status" className="py-10 text-center text-slate-600">
              Đang tải chi tiết khảo sát...
            </div>
          )}

          {error && !loading && (
            <div role="alert" className="rounded-xl border border-rose-200 bg-rose-50 p-4 text-rose-900">
              {error}
            </div>
          )}

          {item && !loading && (
            <>
              <div className="flex flex-wrap items-center gap-2">
                {badge && (
                  <span className={`inline-flex items-center px-2.5 py-0.5 rounded-full border font-semibold ${badge.className}`}>
                    {badge.label}
                  </span>
                )}
                {item.pricingTier && (
                  <span className="font-mono bg-indigo-50 text-indigo-900 border border-indigo-200 px-2 py-0.5 rounded">
                    Bậc {item.pricingTier}
                  </span>
                )}
                <span className="font-mono bg-slate-100 text-slate-700 border border-slate-200 px-2 py-0.5 rounded">
                  {item.releaseMode}
                </span>
                <span className="font-mono text-slate-500">#{item.id}</span>
              </div>

              {/* Key metrics: reward, duration, deadline, slots */}
              <div className="grid grid-cols-2 sm:grid-cols-4 gap-3">
                <div className="rounded-xl border border-emerald-200 bg-emerald-50 p-3">
                  <div className="text-[11px] text-emerald-800 font-medium">Thưởng SV (mô phỏng)</div>
                  <div className="text-sm font-bold font-mono text-emerald-950 tabular-nums mt-0.5">
                    {formatVnd(item.rewardPerResponse)}
                  </div>
                </div>
                <div className="rounded-xl border border-slate-200 bg-slate-50 p-3">
                  <div className="text-[11px] text-slate-600 font-medium flex items-center gap-1">
                    <Clock className="w-3.5 h-3.5" aria-hidden="true" />
                    <span>Thời lượng</span>
                  </div>
                  <div className="text-sm font-bold text-slate-900 tabular-nums mt-0.5">
                    {item.durationMinutes} phút
                  </div>
                </div>
                <div className="rounded-xl border border-slate-200 bg-slate-50 p-3">
                  <div className="text-[11px] text-slate-600 font-medium flex items-center gap-1">
                    <Users className="w-3.5 h-3.5" aria-hidden="true" />
                    <span>Suất còn lại</span>
                  </div>
                  <div className="text-sm font-bold font-mono text-slate-900 tabular-nums mt-0.5">
                    {remainingSlots} / {item.targetResponses}
                  </div>
                </div>
                <div className="rounded-xl border border-slate-200 bg-slate-50 p-3">
                  <div className="text-[11px] text-slate-600 font-medium">Hạn chót</div>
                  <div className={`text-[11px] font-bold mt-1 ${item.deadlinePassed ? 'text-rose-700' : 'text-slate-900'}`}>
                    {formatDateTime(item.deadlineAt)}
                  </div>
                </div>
              </div>

              {/* Progress bar */}
              <div className="space-y-1.5">
                <div className="flex items-center justify-between text-slate-600">
                  <span>Tiến độ thu thập mẫu</span>
                  <span className="font-mono font-semibold text-slate-900 tabular-nums">
                    {item.currentResponses} / {item.targetResponses} ({progressPercent}%)
                  </span>
                </div>
                <div
                  role="progressbar"
                  aria-label="Tiến độ thu thập mẫu"
                  aria-valuenow={progressPercent}
                  aria-valuemin={0}
                  aria-valuemax={100}
                  className="w-full h-2 bg-slate-100 rounded-full overflow-hidden"
                >
                  <div
                    className={`h-full rounded-full ${progressPercent >= 100 ? 'bg-emerald-600' : 'bg-indigo-700'}`}
                    style={{ width: `${progressPercent}%` }}
                  />
                </div>
              </div>

              {/* Catalog participation eligibility panel */}
              {mode === 'catalog' && catalogDetail && (
                <div
                  role="status"
                  className={`rounded-xl border p-4 space-y-1.5 ${
                    catalogDetail.acceptingParticipation
                      ? 'border-emerald-200 bg-emerald-50 text-emerald-950'
                      : 'border-amber-300 bg-amber-50 text-amber-950'
                  }`}
                >
                  <div className="flex items-center gap-2 font-semibold">
                    {catalogDetail.acceptingParticipation ? (
                      <>
                        <CheckCircle2 className="w-4 h-4 text-emerald-700 shrink-0" aria-hidden="true" />
                        <span>Đủ điều kiện tham gia (luồng nộp mã hoàn chỉnh triển khai ở Sprint 4).</span>
                      </>
                    ) : (
                      <>
                        <AlertTriangle className="w-4 h-4 text-amber-700 shrink-0" aria-hidden="true" />
                        <span>
                          {BLOCK_REASON_LABELS[catalogDetail.participationBlockReason ?? ''] ??
                            'Khảo sát hiện chưa sẵn sàng nhận thêm lượt tham gia.'}
                        </span>
                      </>
                    )}
                  </div>
                  {catalogDetail.eligibilityReasons && catalogDetail.eligibilityReasons.length > 0 && (
                    <ul className="list-disc pl-5 space-y-0.5 text-[11px]">
                      {catalogDetail.eligibilityReasons.map((reason, idx) => (
                        <li key={idx}>{reason}</li>
                      ))}
                    </ul>
                  )}
                  <p className="text-[11px] opacity-80">
                    Lưu ý: Việc lọc đối tượng dựa trên <strong>hồ sơ tự khai</strong> của sinh viên, không phải dữ liệu xác nhận chính thức từ HCMUE.
                  </p>
                </div>
              )}

              {/* Research metadata & targeting */}
              <div className="rounded-xl border border-slate-200 bg-slate-50 p-4 space-y-2 text-slate-700">
                <div className="font-semibold text-slate-900">Thông tin nghiên cứu &amp; đối tượng</div>
                {item.researchGroupName && (
                  <div>
                    <span className="font-medium text-slate-800">Nhóm NCKH:</span> {item.researchGroupName}
                    {item.researchGroupAdvisor ? ` (GVHD: ${item.researchGroupAdvisor})` : ''}
                  </div>
                )}
                {mode === 'catalog' && catalogDetail?.creatorDisplayName && (
                  <div>
                    <span className="font-medium text-slate-800">Người đăng:</span> {catalogDetail.creatorDisplayName}
                  </div>
                )}
                <div className="flex flex-wrap gap-x-4 gap-y-1">
                  <span>
                    <span className="font-medium text-slate-800">Khoa:</span> {item.targetFaculty || 'Mọi khoa'}
                  </span>
                  <span>
                    <span className="font-medium text-slate-800">Ngành:</span> {item.targetMajor || 'Mọi ngành'}
                  </span>
                  <span>
                    <span className="font-medium text-slate-800">Năm học:</span>{' '}
                    {item.targetAcademicYear ? `Năm ${item.targetAcademicYear}` : 'Tất cả'}
                  </span>
                  <span>
                    <span className="font-medium text-slate-800">Khóa:</span>{' '}
                    {item.targetBatch ? `Khóa ${item.targetBatch}` : 'Tất cả'}
                  </span>
                </div>
              </div>

              {item.description && (
                <div className="space-y-1">
                  <h3 className="font-semibold text-slate-900">Mô tả</h3>
                  <p className="text-slate-700 leading-relaxed whitespace-pre-wrap">{item.description}</p>
                </div>
              )}

              {item.researchPurpose && (
                <div className="space-y-1">
                  <h3 className="font-semibold text-slate-900">Mục đích nghiên cứu</h3>
                  <p className="text-slate-700 leading-relaxed whitespace-pre-wrap">{item.researchPurpose}</p>
                </div>
              )}

              {item.consentText && (
                <div className="rounded-xl border border-indigo-200 bg-indigo-50/70 p-4 space-y-1">
                  <h3 className="font-semibold text-indigo-950 flex items-center gap-1.5">
                    <ShieldCheck className="w-4 h-4 text-indigo-700" aria-hidden="true" />
                    <span>Thông tin đồng ý tham gia</span>
                  </h3>
                  <p className="text-indigo-950 leading-relaxed whitespace-pre-wrap">{item.consentText}</p>
                </div>
              )}

              {/* Owner-only operational & budget details */}
              {mode === 'creator' && creatorDetail && (
                <div className="rounded-xl border border-slate-300 bg-slate-50 p-4 space-y-3">
                  <div className="flex items-center gap-1.5 font-semibold text-slate-900">
                    <Lock className="w-4 h-4 text-indigo-800" aria-hidden="true" />
                    <span>Thông tin ngân sách &amp; kiểm duyệt (chỉ hiển thị cho chủ sở hữu)</span>
                  </div>
                  <div className="grid grid-cols-2 sm:grid-cols-4 gap-2 tabular-nums font-mono">
                    <div className="bg-white rounded-lg border border-slate-200 p-2.5">
                      <div className="text-[10px] font-sans text-slate-500">Đơn giá (P)</div>
                      <div className="font-bold text-slate-900">{formatVnd(creatorDetail.pricePerResponse)}</div>
                    </div>
                    <div className="bg-white rounded-lg border border-slate-200 p-2.5">
                      <div className="text-[10px] font-sans text-slate-500">Thưởng SV (R)</div>
                      <div className="font-bold text-emerald-800">{formatVnd(creatorDetail.rewardPerResponse)}</div>
                    </div>
                    <div className="bg-white rounded-lg border border-slate-200 p-2.5">
                      <div className="text-[10px] font-sans text-slate-500">Phí nền tảng (F)</div>
                      <div className="font-bold text-slate-900">{formatVnd(creatorDetail.platformFeePerResponse)}</div>
                    </div>
                    <div className="bg-white rounded-lg border border-slate-200 p-2.5">
                      <div className="text-[10px] font-sans text-slate-500">Tổng ngân sách</div>
                      <div className="font-bold text-indigo-950">{formatVnd(creatorDetail.totalBudget)}</div>
                    </div>
                  </div>

                  {creatorDetail.approvalHoldId != null && (
                    <div className="text-[11px] text-emerald-900 bg-emerald-50 border border-emerald-200 rounded-lg px-3 py-2 tabular-nums">
                      <strong>Hold #{creatorDetail.approvalHoldId}</strong> ({creatorDetail.holdStatus ?? '—'}):
                      tạm giữ <span className="font-mono font-semibold">{creatorDetail.holdAmountVnd != null ? formatVnd(creatorDetail.holdAmountVnd) : '—'}</span>,
                      còn lại <span className="font-mono font-semibold">{creatorDetail.holdRemainingVnd != null ? formatVnd(creatorDetail.holdRemainingVnd) : '—'}</span>.
                    </div>
                  )}

                  {(creatorDetail.pausedAt || creatorDetail.resumedAt || (creatorDetail.deadlineExtensionCount ?? 0) > 0) && (
                    <div className="text-[11px] text-slate-700 bg-white border border-slate-200 rounded-lg px-3 py-2 space-y-0.5 tabular-nums">
                      {creatorDetail.pausedAt && (
                        <div><strong>Tạm dừng gần nhất:</strong> {formatDateTime(creatorDetail.pausedAt)}</div>
                      )}
                      {creatorDetail.resumedAt && (
                        <div><strong>Mở lại gần nhất:</strong> {formatDateTime(creatorDetail.resumedAt)}</div>
                      )}
                      {(creatorDetail.deadlineExtensionCount ?? 0) > 0 && (
                        <div>
                          <strong>Đã gia hạn:</strong> {creatorDetail.deadlineExtensionCount} lần
                          {creatorDetail.deadlineExtendedAt ? ` (gần nhất: ${formatDateTime(creatorDetail.deadlineExtendedAt)})` : ''}
                        </div>
                      )}
                    </div>
                  )}

                  {creatorDetail.approvalNote && (
                    <div className="text-[11px] text-slate-700">
                      <strong>Ghi chú duyệt:</strong> {creatorDetail.approvalNote}
                    </div>
                  )}

                  {creatorDetail.rejectionReason && (
                    <div className="text-[11px] text-rose-900 bg-rose-50 border border-rose-200 rounded-lg px-3 py-2">
                      <strong>Lý do từ chối:</strong> {creatorDetail.rejectionReason}
                    </div>
                  )}

                  {creatorDetail.secretCompletionCode && (
                    <div className="flex flex-wrap items-center justify-between gap-2 bg-white border border-slate-200 rounded-lg px-3 py-2">
                      <div>
                        <span className="text-[11px] text-slate-600">Mã xác nhận hoàn thành: </span>
                        <span className="font-mono font-bold text-slate-900">
                          {showSecretCode ? creatorDetail.secretCompletionCode : '••••••••••••'}
                        </span>
                      </div>
                      <button
                        type="button"
                        aria-pressed={showSecretCode}
                        onClick={() => setShowSecretCode((prev) => !prev)}
                        className="inline-flex items-center gap-1 px-2.5 py-1 rounded border border-slate-300 text-[11px] font-medium text-slate-700 hover:bg-slate-50"
                      >
                        {showSecretCode ? (
                          <>
                            <EyeOff className="w-3.5 h-3.5" aria-hidden="true" />
                            <span>Ẩn mã</span>
                          </>
                        ) : (
                          <>
                            <Eye className="w-3.5 h-3.5" aria-hidden="true" />
                            <span>Hiện mã</span>
                          </>
                        )}
                      </button>
                    </div>
                  )}
                </div>
              )}

              <div className="pt-3 border-t border-slate-200 flex flex-wrap items-center justify-between gap-3">
                {isSafeHttpsUrl(item.externalFormUrl) ? (
                  <a
                    href={item.externalFormUrl}
                    target="_blank"
                    rel="noopener noreferrer"
                    className="inline-flex items-center gap-1.5 px-4 py-2 rounded-lg bg-indigo-950 hover:bg-indigo-900 text-white font-semibold"
                  >
                    <ExternalLink className="w-4 h-4" aria-hidden="true" />
                    <span>Mở biểu mẫu khảo sát ngoài</span>
                  </a>
                ) : (
                  <span className="text-[11px] text-rose-700">
                    Đường dẫn biểu mẫu không hợp lệ (chỉ hỗ trợ HTTPS).
                  </span>
                )}
                <button
                  type="button"
                  onClick={onClose}
                  className="px-4 py-2 rounded-lg border border-slate-300 text-slate-700 hover:bg-slate-50 font-medium"
                >
                  Đóng
                </button>
              </div>
            </>
          )}
        </div>
      </div>
    </dialog>
  );
};
