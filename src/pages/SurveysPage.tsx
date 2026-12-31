import React, { useCallback, useEffect, useId, useRef, useState } from 'react';
import {
  ClipboardCheck,
  PlusCircle,
  Clock,
  CheckCircle2,
  X,
  Send,
  UserCheck,
  Lock,
  LogIn,
  ExternalLink,
  Pencil,
  Ban,
  RefreshCw,
} from 'lucide-react';
import { ResearchSurvey } from '../types';
import { AuthApiError, AuthSessionUser } from '../services/auth/authApi';
import {
  SurveyDraftModal,
  type SurveyDraftModalMode,
} from '../components/SurveyDraftModal';
import {
  cancelSurvey,
  fetchMySurveys,
  type BackendSurvey,
  type SurveyStatus,
} from '../services/survey/surveyApi';
import { formatVnd } from '../services/survey/surveyValidation';

interface SurveysPageProps {
  surveys: ResearchSurvey[];
  onAddSurvey: (survey: ResearchSurvey) => void;
  onAnswerSurvey: (surveyId: string) => void;
  isCreateModalOpen?: boolean;
  setIsCreateModalOpen?: (open: boolean) => void;
  sessionUser: AuthSessionUser | null;
  onRequireLogin: () => void;
  onRequireAdminMfa?: () => void;
  onSessionExpired?: (wasAdmin: boolean) => void;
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

export const SurveysPage: React.FC<SurveysPageProps> = ({
  surveys,
  onAnswerSurvey,
  isCreateModalOpen = false,
  setIsCreateModalOpen,
  sessionUser,
  onRequireLogin,
  onRequireAdminMfa,
  onSessionExpired,
}) => {
  const [selectedCategory, setSelectedCategory] = useState<string>('all');
  const [activeSurveyToFill, setActiveSurveyToFill] = useState<ResearchSurvey | null>(null);
  const [displayedSurvey, setDisplayedSurvey] = useState<ResearchSurvey | null>(null);
  const [answers, setAnswers] = useState<Record<string, string | string[]>>({});
  const [submissionSuccess, setSubmissionSuccess] = useState(false);
  const [certificateCode, setCertificateCode] = useState('');

  const [internalCreateModal, setInternalCreateModal] = useState(false);
  const showCreateModal = isCreateModalOpen || internalCreateModal;
  const setShowCreateModal = useCallback(
    (open: boolean) => {
      if (setIsCreateModalOpen) {
        setIsCreateModalOpen(open);
      } else {
        setInternalCreateModal(open);
      }
    },
    [setIsCreateModalOpen]
  );

  // Backend-backed creator drafts & pending-approval surveys (S3-03)
  const [mySurveys, setMySurveys] = useState<BackendSurvey[]>([]);
  const [mySurveysLoading, setMySurveysLoading] = useState(false);
  const [mySurveysError, setMySurveysError] = useState<string | null>(null);
  const [mySurveysNotice, setMySurveysNotice] = useState<string | null>(null);
  const [draftModalMode, setDraftModalMode] = useState<SurveyDraftModalMode>('create');
  const [draftModalSurvey, setDraftModalSurvey] = useState<BackendSurvey | null>(null);
  const [cancellingSurveyId, setCancellingSurveyId] = useState<number | null>(null);

  const isPendingAdminMfa = Boolean(sessionUser?.role === 'ADMIN' && !sessionUser.mfaVerified);
  const isAuthenticated = Boolean(sessionUser && !isPendingAdminMfa);

  const requestSurveyAuth = () => {
    if (isPendingAdminMfa && onRequireAdminMfa) {
      onRequireAdminMfa();
      return;
    }
    onRequireLogin();
  };

  const fillDialogRef = useRef<HTMLDialogElement>(null);
  const mySurveysReqSeqRef = useRef(0);
  const fillTitleId = useId();

  const handleSessionExpired = useCallback(() => {
    const wasAdmin = sessionUser?.role === 'ADMIN';
    setActiveSurveyToFill(null);
    setMySurveys([]);
    setMySurveysNotice(null);
    setMySurveysError(null);
    setDraftModalSurvey(null);
    setShowCreateModal(false);
    if (onSessionExpired) {
      onSessionExpired(wasAdmin);
      return;
    }
    if (wasAdmin && onRequireAdminMfa) {
      onRequireAdminMfa();
      return;
    }
    onRequireLogin();
  }, [sessionUser, onSessionExpired, onRequireAdminMfa, onRequireLogin, setShowCreateModal]);

  const loadMySurveys = useCallback(async () => {
    const seq = ++mySurveysReqSeqRef.current;
    if (!isAuthenticated) {
      setMySurveys([]);
      setMySurveysError(null);
      return;
    }
    setMySurveysLoading(true);
    setMySurveysError(null);
    try {
      const list = await fetchMySurveys();
      if (seq !== mySurveysReqSeqRef.current) return;
      setMySurveys(list);
    } catch (err) {
      if (seq !== mySurveysReqSeqRef.current) return;
      if (err instanceof AuthApiError && (err.status === 401 || err.errorCode === 'MFA_REQUIRED')) {
        handleSessionExpired();
        return;
      }
      setMySurveysError(err instanceof Error ? err.message : 'Không thể tải danh sách khảo sát của bạn.');
    } finally {
      if (seq === mySurveysReqSeqRef.current) {
        setMySurveysLoading(false);
      }
    }
  }, [isAuthenticated, handleSessionExpired]);

  useEffect(() => {
    void loadMySurveys();
  }, [loadMySurveys]);

  // Close survey modals immediately if user loses session / logs out
  useEffect(() => {
    if (!isAuthenticated) {
      setActiveSurveyToFill(null);
      setMySurveys([]);
      setMySurveysNotice(null);
      setMySurveysError(null);
      setDraftModalSurvey(null);
      if (showCreateModal) {
        setShowCreateModal(false);
      }
    }
  }, [isAuthenticated, showCreateModal, setShowCreateModal]);

  // Sync native <dialog> for filling surveys
  useEffect(() => {
    const dialog = fillDialogRef.current;
    if (!dialog) return;
    if (activeSurveyToFill && isAuthenticated) {
      setDisplayedSurvey(activeSurveyToFill);
      if (!dialog.open) dialog.showModal();
    } else if (dialog.open) {
      dialog.close();
    }
  }, [activeSurveyToFill, isAuthenticated]);

  const categories = [
    { id: 'all', label: 'Tất cả lĩnh vực' },
    { id: 'Phương pháp dạy học', label: 'Phương pháp dạy học' },
    { id: 'Công nghệ giáo dục', label: 'Công nghệ giáo dục & AI' },
    { id: 'Tâm lý học đường', label: 'Tâm lý học đường' },
    { id: 'Quản lý giáo dục', label: 'Quản lý & Đo lường' },
  ];

  const filteredSurveys = surveys.filter((s) => {
    if (selectedCategory === 'all') return true;
    return s.category === selectedCategory;
  });

  const handleOpenCreateModal = () => {
    if (!isAuthenticated) {
      requestSurveyAuth();
      return;
    }
    setMySurveysNotice(null);
    setDraftModalMode('create');
    setDraftModalSurvey(null);
    setShowCreateModal(true);
  };

  const handleEditDraft = (survey: BackendSurvey) => {
    setMySurveysNotice(null);
    setDraftModalMode('edit');
    setDraftModalSurvey(survey);
    setShowCreateModal(true);
  };

  const handleSubmitDraft = (survey: BackendSurvey) => {
    setMySurveysNotice(null);
    setDraftModalMode('submit');
    setDraftModalSurvey(survey);
    setShowCreateModal(true);
  };

  const handleCancelSurvey = async (survey: BackendSurvey) => {
    setMySurveysError(null);
    setMySurveysNotice(null);
    setCancellingSurveyId(survey.id);
    try {
      const result = await cancelSurvey(survey.id);
      setMySurveysNotice(result.message);
      await loadMySurveys();
    } catch (err) {
      if (err instanceof AuthApiError && err.status === 401) {
        handleSessionExpired();
        return;
      }
      setMySurveysError(err instanceof Error ? err.message : 'Không thể hủy khảo sát.');
    } finally {
      setCancellingSurveyId(null);
    }
  };

  const handleDraftSaved = (_survey: BackendSurvey, message: string) => {
    setMySurveysNotice(message);
    void loadMySurveys();
  };

  const handleStartSurvey = (survey: ResearchSurvey) => {
    if (!isAuthenticated) {
      requestSurveyAuth();
      return;
    }
    setActiveSurveyToFill(survey);
    setAnswers({});
    setSubmissionSuccess(false);
  };

  const handleOptionChange = (questionId: string, value: string) => {
    setAnswers((prev) => ({ ...prev, [questionId]: value }));
  };

  const handleMultipleOptionToggle = (questionId: string, option: string) => {
    const existing = answers[questionId];
    const currentList: string[] = Array.isArray(existing) ? existing : [];
    if (currentList.includes(option)) {
      setAnswers((prev) => ({
        ...prev,
        [questionId]: currentList.filter((item) => item !== option),
      }));
    } else {
      setAnswers((prev) => ({
        ...prev,
        [questionId]: [...currentList, option],
      }));
    }
  };

  const handleSubmitSurveyResponse = (e: React.FormEvent) => {
    e.preventDefault();
    if (!isAuthenticated) {
      setActiveSurveyToFill(null);
      requestSurveyAuth();
      return;
    }
    if (!activeSurveyToFill) return;

    onAnswerSurvey(activeSurveyToFill.id);
    const code = `DEMO-SRV-${Math.floor(100000 + Math.random() * 900000)}`;
    setCertificateCode(code);
    setSubmissionSuccess(true);
  };

  return (
    <div className="max-w-7xl mx-auto px-4 sm:px-6 lg:px-8 py-10 space-y-8">
      {/* Header Banner */}
      <div className="bg-white rounded-2xl border border-slate-200 p-8 shadow-xs flex flex-col md:flex-row items-start md:items-center justify-between gap-6">
        <div className="space-y-2">
          <div className="inline-flex items-center gap-2 text-xs font-semibold text-amber-800 uppercase tracking-wide">
            <ClipboardCheck className="w-4 h-4" aria-hidden="true" />
            <span>KHÔNG GIAN THU THẬP DỮ LIỆU MẪU</span>
          </div>
          <h1 className="text-2xl sm:text-3xl font-bold text-slate-900 font-academic">
            Trang 3: Khảo Sát Nghiên Cứu Khoa Học
          </h1>
          <p className="text-sm text-slate-600 max-w-2xl leading-relaxed">
            Khách chưa đăng nhập có thể xem danh sách tổng quan các khảo sát mẫu. Để <strong>tham gia trả lời</strong> hoặc <strong>đăng bài khảo sát</strong>, vui lòng đăng nhập bằng mã OTP hộp thư sinh viên.
          </p>
        </div>

        <button
          type="button"
          onClick={handleOpenCreateModal}
          className="px-4 py-2.5 bg-indigo-950 hover:bg-indigo-900 text-white text-xs font-semibold rounded-lg shadow-xs transition-all flex items-center gap-2 shrink-0"
        >
          {isAuthenticated ? (
            <PlusCircle className="w-4 h-4" aria-hidden="true" />
          ) : (
            <Lock className="w-4 h-4" aria-hidden="true" />
          )}
          <span>Đăng Bài Khảo Sát Cho Nhóm NCKH</span>
        </button>
      </div>

      {/* Authentication Status Banner */}
      {isAuthenticated ? (
        <div role="status" className="rounded-xl border border-emerald-200 bg-emerald-50 px-5 py-3.5 text-xs text-emerald-950 flex flex-col sm:flex-row sm:items-center justify-between gap-2">
          <div className="flex items-start gap-2">
            <UserCheck className="w-4 h-4 text-emerald-700 shrink-0 mt-0.5" aria-hidden="true" />
            <span>
              Đang đăng nhập bằng <strong>{sessionUser?.email}</strong>. Bạn có thể tạo/sửa bản nháp, xem báo giá và gửi duyệt thật ở mục <strong>Khảo sát của tôi</strong> bên dưới (chế độ <code>SIMULATED</code>; danh sách khảo sát công khai mẫu vẫn dùng dữ liệu demo cho tới Sprint 3–4).
            </span>
          </div>
        </div>
      ) : isPendingAdminMfa ? (
        <div role="status" className="rounded-xl border border-amber-300 bg-amber-50 px-5 py-4 text-xs text-amber-950 flex flex-col sm:flex-row sm:items-center justify-between gap-3">
          <div className="flex items-start gap-2.5">
            <Lock className="w-4 h-4 text-amber-700 shrink-0 mt-0.5" aria-hidden="true" />
            <span>
              <strong>Cần hoàn tất MFA quản trị:</strong> Tài khoản admin của bạn chưa xác thực bước 2 (TOTP/mã khôi phục). Vui lòng hoàn tất MFA để thao tác khảo sát.
            </span>
          </div>
          <button
            type="button"
            onClick={requestSurveyAuth}
            className="inline-flex items-center justify-center gap-1.5 px-4 py-2 bg-slate-900 hover:bg-slate-800 text-white font-semibold rounded-lg shrink-0 transition-colors"
          >
            <LogIn className="w-3.5 h-3.5" aria-hidden="true" />
            <span>Xác thực MFA Admin</span>
          </button>
        </div>
      ) : (
        <div role="status" className="rounded-xl border border-amber-300 bg-amber-50 px-5 py-4 text-xs text-amber-950 flex flex-col sm:flex-row sm:items-center justify-between gap-3">
          <div className="flex items-start gap-2.5">
            <Lock className="w-4 h-4 text-amber-700 shrink-0 mt-0.5" aria-hidden="true" />
            <span>
              <strong>Yêu cầu đăng nhập:</strong> Bạn đang xem ở chế độ khách. Hãy đăng nhập OTP <code className="bg-white/80 px-1 py-0.5 rounded font-mono">@student.hcmue.edu.vn</code> để làm khảo sát hoặc đăng bảng hỏi mới.
            </span>
          </div>
          <button
            type="button"
            onClick={requestSurveyAuth}
            className="inline-flex items-center justify-center gap-1.5 px-4 py-2 bg-indigo-950 hover:bg-indigo-900 text-white font-semibold rounded-lg shrink-0 transition-colors"
          >
            <LogIn className="w-3.5 h-3.5" aria-hidden="true" />
            <span>Đăng nhập OTP Sinh viên</span>
          </button>
        </div>
      )}

      {/* Authenticated Creator Surveys Section (S3-03 Backend Draft/Quote/Submit) */}
      {isAuthenticated && (
        <section
          aria-label="Khảo sát của tôi"
          className="bg-white rounded-2xl border border-slate-200 p-6 shadow-xs space-y-4"
        >
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div>
              <h2 className="text-base font-bold text-slate-900">
                Khảo sát của tôi
              </h2>
              <p className="text-xs text-slate-600 mt-0.5">
                Chỉ chủ sở hữu được chỉnh sửa bản nháp. Khảo sát mới không tự công khai và chưa tạm giữ tiền cho tới khi quản trị viên duyệt (S3-04).
              </p>
            </div>
            <div className="flex items-center gap-2">
              <button
                type="button"
                onClick={() => void loadMySurveys()}
                disabled={mySurveysLoading}
                className="px-3 py-1.5 rounded-lg border border-slate-300 text-xs font-medium text-slate-700 hover:bg-slate-50 inline-flex items-center gap-1.5 disabled:opacity-50"
              >
                <RefreshCw className={`w-3.5 h-3.5 ${mySurveysLoading ? 'animate-spin' : ''}`} aria-hidden="true" />
                <span>Làm mới</span>
              </button>
              <button
                type="button"
                onClick={handleOpenCreateModal}
                className="px-3 py-1.5 rounded-lg bg-indigo-950 hover:bg-indigo-900 text-white text-xs font-semibold inline-flex items-center gap-1.5"
              >
                <PlusCircle className="w-3.5 h-3.5" aria-hidden="true" />
                <span>Tạo bản nháp</span>
              </button>
            </div>
          </div>

          {mySurveysNotice && (
            <div role="status" className="rounded-xl border border-emerald-200 bg-emerald-50 px-4 py-2.5 text-xs text-emerald-950">
              {mySurveysNotice}
            </div>
          )}

          {mySurveysError && (
            <div role="alert" className="rounded-xl border border-rose-200 bg-rose-50 px-4 py-2.5 text-xs text-rose-900">
              {mySurveysError}
            </div>
          )}

          {mySurveys.length === 0 ? (
            <div className="rounded-xl border border-dashed border-slate-300 bg-slate-50 px-4 py-6 text-center text-xs text-slate-600">
              {mySurveysLoading
                ? 'Đang tải danh sách khảo sát của bạn...'
                : 'Bạn chưa có bản nháp hoặc khảo sát nào trên hệ thống. Nhấn "Tạo bản nháp" để bắt đầu và xem báo giá.'}
            </div>
          ) : (
            <div className="divide-y divide-slate-200 border border-slate-200 rounded-xl overflow-hidden">
              {mySurveys.map((item) => {
                const badge = STATUS_BADGES[item.status] ?? {
                  label: item.status,
                  className: 'bg-slate-100 text-slate-800 border-slate-300',
                };
                return (
                  <div
                    key={item.id}
                    className="p-4 bg-white flex flex-col lg:flex-row lg:items-center justify-between gap-4 text-xs"
                  >
                    <div className="space-y-1.5 min-w-0">
                      <div className="flex flex-wrap items-center gap-2">
                        <span className={`inline-flex items-center px-2 py-0.5 rounded-full border font-semibold text-[11px] ${badge.className}`}>
                          {badge.label}
                        </span>
                        {item.pricingTier && (
                          <span className="font-mono text-[11px] bg-indigo-50 text-indigo-900 border border-indigo-200 px-2 py-0.5 rounded">
                            Bậc {item.pricingTier} • v{item.pricingConfigVersion ?? '?'}
                          </span>
                        )}
                        <span className="font-mono text-[11px] text-slate-500">#{item.id}</span>
                      </div>
                      <h3 className="text-sm font-bold text-slate-900 break-words">
                        {item.title}
                      </h3>
                      <div className="flex flex-wrap items-center gap-x-4 gap-y-1 text-slate-600 tabular-nums">
                        <span>{item.durationMinutes} phút × {item.targetResponses} mẫu</span>
                        <span>
                          Số tiền cần giữ:{' '}
                          <strong className="font-mono text-slate-900">{formatVnd(item.totalBudget)}</strong>
                        </span>
                        <a
                          href={item.externalFormUrl}
                          target="_blank"
                          rel="noopener noreferrer"
                          className="inline-flex items-center gap-1 text-indigo-700 hover:underline"
                        >
                          <span>Mở form ngoài</span>
                          <ExternalLink className="w-3 h-3" aria-hidden="true" />
                        </a>
                      </div>
                      {item.status === 'ACTIVE' && item.approvalHoldId != null && (
                        <p className="text-[11px] font-medium text-emerald-800">
                          Đã được duyệt và tạm giữ ngân sách (Hold #{item.approvalHoldId}).
                        </p>
                      )}
                      {item.status === 'REJECTED' && item.rejectionReason && (
                        <div className="rounded-lg border border-rose-200 bg-rose-50 px-3 py-1.5 text-[11px] text-rose-900">
                          <strong>Lý do từ chối:</strong> {item.rejectionReason}
                        </div>
                      )}
                    </div>

                    <div className="flex flex-wrap items-center gap-2 shrink-0">
                      {item.status === 'DRAFT' && (
                        <>
                          <button
                            type="button"
                            onClick={() => handleEditDraft(item)}
                            className="px-3 py-1.5 rounded-lg border border-slate-300 text-slate-800 hover:bg-slate-50 font-medium inline-flex items-center gap-1.5"
                          >
                            <Pencil className="w-3.5 h-3.5" aria-hidden="true" />
                            <span>Sửa nháp</span>
                          </button>
                          <button
                            type="button"
                            onClick={() => handleSubmitDraft(item)}
                            className="px-3 py-1.5 rounded-lg bg-indigo-950 hover:bg-indigo-900 text-white font-semibold inline-flex items-center gap-1.5"
                          >
                            <Send className="w-3.5 h-3.5" aria-hidden="true" />
                            <span>Báo giá &amp; Gửi duyệt</span>
                          </button>
                        </>
                      )}
                      {(item.status === 'DRAFT' || item.status === 'PENDING_APPROVAL') && (
                        <button
                          type="button"
                          disabled={cancellingSurveyId === item.id}
                          onClick={() => void handleCancelSurvey(item)}
                          className="px-3 py-1.5 rounded-lg border border-rose-300 text-rose-800 hover:bg-rose-50 font-medium inline-flex items-center gap-1.5 disabled:opacity-50"
                        >
                          <Ban className="w-3.5 h-3.5" aria-hidden="true" />
                          <span>{cancellingSurveyId === item.id ? 'Đang hủy...' : 'Hủy'}</span>
                        </button>
                      )}
                    </div>
                  </div>
                );
              })}
            </div>
          )}
        </section>
      )}

      {/* Filter Tabs */}
      <div className="flex items-center gap-1.5 p-1 bg-slate-100/90 rounded-xl max-w-full overflow-x-auto">
        {categories.map((cat) => {
          const isActive = selectedCategory === cat.id;
          return (
            <button
              type="button"
              key={cat.id}
              aria-pressed={isActive}
              onClick={() => setSelectedCategory(cat.id)}
              className={`px-4 py-2 text-xs font-medium rounded-lg transition-all whitespace-nowrap shrink-0 ${
                isActive
                  ? 'bg-white text-slate-900 shadow-xs font-semibold'
                  : 'text-slate-600 hover:text-slate-900 hover:bg-white/50'
              }`}
            >
              {cat.label}
            </button>
          );
        })}
      </div>

      {/* Survey Cards Grid */}
      <div className="grid grid-cols-1 lg:grid-cols-2 gap-6">
        {filteredSurveys.map((survey) => {
          const progressPercent = Math.min(
            100,
            Math.round((survey.currentResponses / survey.targetResponses) * 100)
          );

          return (
            <div
              key={survey.id}
              className="bg-white rounded-2xl border border-slate-200 p-6 shadow-xs hover:shadow-md transition-all flex flex-col justify-between"
            >
              <div className="space-y-4">
                <div className="flex items-center justify-between text-xs text-slate-500">
                  <span className="font-semibold text-indigo-900 bg-indigo-50 px-2.5 py-1 rounded">
                    {survey.category}
                  </span>
                  <div className="flex items-center gap-1 text-slate-500">
                    <Clock className="w-3.5 h-3.5" aria-hidden="true" />
                    <span>Hạn chót: {survey.deadline}</span>
                  </div>
                </div>

                <h2 className="text-base font-bold text-slate-900 leading-snug">
                  {survey.title}
                </h2>

                <p className="text-xs text-slate-600 leading-relaxed line-clamp-3">
                  {survey.description}
                </p>

                <div className="bg-slate-50 rounded-xl p-3 text-xs text-slate-600 space-y-1">
                  <div>
                    <span className="font-semibold text-slate-800">Nhóm thực hiện:</span>{' '}
                    {survey.teamName}
                  </div>
                  <div>
                    <span className="font-semibold text-slate-800">Chủ nhiệm đề tài:</span>{' '}
                    {survey.studentLeader}
                  </div>
                  <div>
                    <span className="font-semibold text-slate-800">Giảng viên hướng dẫn:</span>{' '}
                    {survey.facultyAdvisor}
                  </div>
                  <div>
                    <span className="font-semibold text-slate-800">Đối tượng khảo sát:</span>{' '}
                    {survey.targetAudience}
                  </div>
                </div>

                <div className="space-y-1.5 pt-1">
                  <div className="flex items-center justify-between text-xs">
                    <span className="text-slate-600 font-medium">Tiến độ thu thập mẫu (demo):</span>
                    <span className="font-mono font-semibold text-slate-900 tabular-nums">
                      {survey.currentResponses} / {survey.targetResponses} ({progressPercent}%)
                    </span>
                  </div>
                  <div
                    role="progressbar"
                    aria-label={`Tiến độ khảo sát ${survey.title}`}
                    aria-valuenow={progressPercent}
                    aria-valuemin={0}
                    aria-valuemax={100}
                    className="w-full h-2.5 bg-slate-100 rounded-full overflow-hidden"
                  >
                    <div
                      className={`h-full transition-all duration-500 rounded-full ${
                        progressPercent >= 100 ? 'bg-emerald-600' : 'bg-indigo-600'
                      }`}
                      style={{ width: `${progressPercent}%` }}
                    />
                  </div>
                </div>
              </div>

              <div className="pt-6 mt-6 border-t border-slate-100 flex items-center justify-between gap-3">
                <span className="text-xs text-slate-500">
                  {survey.questions?.length || 3} câu hỏi mẫu
                </span>
                <button
                  type="button"
                  onClick={() => handleStartSurvey(survey)}
                  className="px-4 py-2 bg-indigo-950 hover:bg-indigo-900 text-white text-xs font-semibold rounded-lg shadow-xs transition-colors flex items-center gap-1.5"
                >
                  {isAuthenticated ? (
                    <>
                      <ClipboardCheck className="w-4 h-4" aria-hidden="true" />
                      <span>Làm Khảo Sát Trực Tiếp</span>
                    </>
                  ) : isPendingAdminMfa ? (
                    <>
                      <Lock className="w-3.5 h-3.5" aria-hidden="true" />
                      <span>Xác thực MFA để tiếp tục</span>
                    </>
                  ) : (
                    <>
                      <Lock className="w-3.5 h-3.5" aria-hidden="true" />
                      <span>Đăng nhập để làm khảo sát</span>
                    </>
                  )}
                </button>
              </div>
            </div>
          );
        })}
      </div>

      {/* Native <dialog>: Direct Interactive Survey Filling Modal */}
      <dialog
        ref={fillDialogRef}
        aria-labelledby={fillTitleId}
        onCancel={(e) => {
          e.preventDefault();
          setActiveSurveyToFill(null);
        }}
        onClose={() => {
          setActiveSurveyToFill(null);
        }}
        className="app-dialog m-auto bg-white rounded-2xl max-w-2xl w-[calc(100%-2rem)] max-h-[90vh] overflow-hidden shadow-2xl border border-slate-200 p-0"
      >
        {displayedSurvey && (
          <div className="flex flex-col max-h-[90vh]">
            <div className="px-6 py-4 border-b border-slate-200 flex items-center justify-between bg-indigo-950 text-white shrink-0 gap-3">
              <div className="min-w-0">
                <span className="text-xs text-amber-300 font-semibold uppercase tracking-wider">
                  PHIẾU KHẢO SÁT MẪU
                </span>
                <h2 id={fillTitleId} className="text-sm sm:text-base font-bold text-white line-clamp-1">
                  {displayedSurvey.title}
                </h2>
              </div>
              <button
                type="button"
                aria-label="Đóng phiếu khảo sát"
                onClick={() => setActiveSurveyToFill(null)}
                className="p-1.5 rounded-md text-white/80 hover:text-white hover:bg-white/10 shrink-0"
              >
                <X className="w-5 h-5" aria-hidden="true" />
              </button>
            </div>

            <div className="p-6 overflow-y-auto space-y-6">
              {submissionSuccess ? (
                <div role="status" className="py-8 text-center space-y-4">
                  <CheckCircle2 className="w-16 h-16 text-emerald-600 mx-auto" aria-hidden="true" />
                  <h3 className="text-xl font-bold text-slate-900 font-academic">
                    Cảm ơn bạn đã hoàn thành khảo sát mẫu!
                  </h3>
                  <p className="text-xs text-slate-600 max-w-md mx-auto leading-relaxed">
                    Phản hồi mô phỏng của bạn đã được cập nhật cục bộ cho nhóm{' '}
                    <span className="font-semibold text-slate-900">{displayedSurvey.teamName}</span>.
                  </p>

                  <div className="p-4 bg-emerald-50 border border-emerald-200 rounded-xl max-w-md mx-auto text-xs text-emerald-950 space-y-1">
                    <div className="font-semibold flex items-center justify-center gap-1.5">
                      <UserCheck className="w-4 h-4 text-emerald-700" aria-hidden="true" />
                      <span>Mã xác nhận mô phỏng:</span>
                    </div>
                    <div className="text-base font-mono font-bold text-emerald-800 tracking-wider">
                      {certificateCode}
                    </div>
                    <p className="text-[11px] text-emerald-700">
                      Đây là mã demo phục vụ kiểm thử giao diện, không có giá trị quy đổi điểm rèn luyện thực tế.
                    </p>
                  </div>

                  <div className="pt-4">
                    <button
                      type="button"
                      onClick={() => setActiveSurveyToFill(null)}
                      className="px-5 py-2 bg-indigo-950 text-white rounded-lg text-xs font-semibold hover:bg-indigo-900 transition-colors"
                    >
                      Đóng cửa sổ
                    </button>
                  </div>
                </div>
              ) : (
                <form onSubmit={handleSubmitSurveyResponse} className="space-y-6">
                  <div className="p-4 bg-slate-50 rounded-xl border border-slate-200 text-xs text-slate-600 space-y-1.5">
                    <p className="font-medium text-slate-800">
                      Đề tài: {displayedSurvey.title}
                    </p>
                    <p>Nhóm nghiên cứu: {displayedSurvey.teamName} (GVHD: {displayedSurvey.facultyAdvisor})</p>
                    <p className="italic text-slate-500">
                      Chế độ mô phỏng: phản hồi không được gửi ra ngoài hệ thống.
                    </p>
                  </div>

                  <div className="space-y-6">
                    {displayedSurvey.questions.map((q, idx) => (
                      <fieldset key={q.id} className="space-y-3 pb-4 border-b border-slate-100 last:border-0">
                        <legend className="block text-xs font-semibold text-slate-900 leading-snug mb-2">
                          {idx + 1}. {q.title} {q.required && <span className="text-rose-500">*</span>}
                        </legend>

                        {(q.type === 'single' || q.type === 'scale') && q.options && (
                          <div className="space-y-1.5">
                            {q.options.map((opt, oIdx) => (
                              <label
                                key={oIdx}
                                className="flex items-center gap-2.5 p-2 rounded-lg hover:bg-slate-50 cursor-pointer border border-transparent hover:border-slate-200 text-xs text-slate-700"
                              >
                                <input
                                  type="radio"
                                  name={q.id}
                                  value={opt}
                                  checked={answers[q.id] === opt}
                                  onChange={() => handleOptionChange(q.id, opt)}
                                  required={q.required}
                                  className="text-indigo-900 focus:ring-indigo-900"
                                />
                                <span>{opt}</span>
                              </label>
                            ))}
                          </div>
                        )}

                        {q.type === 'multiple' && q.options && (
                          <div className="space-y-1.5">
                            {q.options.map((opt, oIdx) => {
                              const currentVal = answers[q.id];
                              const isChecked = Array.isArray(currentVal) && currentVal.includes(opt);
                              return (
                                <label
                                  key={oIdx}
                                  className="flex items-center gap-2.5 p-2 rounded-lg hover:bg-slate-50 cursor-pointer border border-transparent hover:border-slate-200 text-xs text-slate-700"
                                >
                                  <input
                                    type="checkbox"
                                    checked={isChecked}
                                    onChange={() => handleMultipleOptionToggle(q.id, opt)}
                                    className="rounded text-indigo-900 focus:ring-indigo-900"
                                  />
                                  <span>{opt}</span>
                                </label>
                              );
                            })}
                          </div>
                        )}

                        {q.type === 'text' && (
                          <textarea
                            rows={3}
                            aria-label={q.title}
                            required={q.required}
                            value={typeof answers[q.id] === 'string' ? (answers[q.id] as string) : ''}
                            onChange={(e) => handleOptionChange(q.id, e.target.value)}
                            placeholder="Nhập câu trả lời hoặc suy nghĩ của bạn..."
                            className="w-full text-xs p-3 border border-slate-300 rounded-lg text-slate-900 focus:ring-1 focus:ring-indigo-900"
                          />
                        )}
                      </fieldset>
                    ))}
                  </div>

                  <div className="pt-4 flex items-center justify-end gap-3 border-t border-slate-200">
                    <button
                      type="button"
                      onClick={() => setActiveSurveyToFill(null)}
                      className="px-4 py-2 text-xs text-slate-600 hover:bg-slate-100 rounded-lg"
                    >
                      Hủy bỏ
                    </button>
                    <button
                      type="submit"
                      className="px-5 py-2.5 bg-indigo-950 hover:bg-indigo-900 text-white rounded-lg text-xs font-semibold flex items-center gap-2 shadow-xs"
                    >
                      <Send className="w-3.5 h-3.5" aria-hidden="true" />
                      <span>Nộp Phiếu Khảo Sát (Mô phỏng)</span>
                    </button>
                  </div>
                </form>
              )}
            </div>
          </div>
        )}
      </dialog>

      {/* Backend-backed Survey Draft, Quote Confirmation & Submit-for-Approval Modal (S3-03) */}
      <SurveyDraftModal
        isOpen={showCreateModal && isAuthenticated}
        mode={draftModalMode}
        initialSurvey={draftModalSurvey}
        onClose={() => {
          setShowCreateModal(false);
          setDraftModalSurvey(null);
        }}
        onSaved={handleDraftSaved}
        onSessionExpired={handleSessionExpired}
      />
    </div>
  );
};
