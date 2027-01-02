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
  Eye,
  Search,
  ChevronLeft,
  ChevronRight,
  RefreshCw,
} from 'lucide-react';
import { ResearchSurvey } from '../types';
import { AuthApiError, AuthSessionUser } from '../services/auth/authApi';
import {
  SurveyDraftModal,
  type SurveyDraftModalMode,
} from '../components/SurveyDraftModal';
import {
  SurveyDetailModal,
  type SurveyDetailModalMode,
} from '../components/SurveyDetailModal';
import { CreatorDashboardSection } from '../components/CreatorDashboardSection';
import { StudentSubmissionHistorySection } from '../components/StudentSubmissionHistorySection';
import {
  fetchSurveyCatalog,
  type BackendSurvey,
  type PagedResult,
  type SurveyCatalogItem,
  type SurveyCatalogSort,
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

const CATALOG_PAGE_SIZE = 12;

function formatCatalogDate(iso: string | null | undefined): string {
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

  // Authenticated workspace tabs (S3-05, S4-03)
  const [workspaceTab, setWorkspaceTab] = useState<'catalog' | 'creator' | 'history'>('catalog');
  const [dashboardRefreshKey, setDashboardRefreshKey] = useState(0);
  const [historyRefreshKey, setHistoryRefreshKey] = useState(0);
  const [dashboardNotice, setDashboardNotice] = useState<string | null>(null);
  const [draftModalMode, setDraftModalMode] = useState<SurveyDraftModalMode>('create');
  const [draftModalSurvey, setDraftModalSurvey] = useState<BackendSurvey | null>(null);

  // Survey Detail Modal (catalog or creator mode)
  const [detailModalSurveyId, setDetailModalSurveyId] = useState<number | null>(null);
  const [detailModalMode, setDetailModalMode] = useState<SurveyDetailModalMode>('catalog');

  // Active catalog filter & pagination state
  const [catalogSearchInput, setCatalogSearchInput] = useState('');
  const [catalogFacultyInput, setCatalogFacultyInput] = useState('');
  const [catalogMajorInput, setCatalogMajorInput] = useState('');
  const [catalogAcademicYear, setCatalogAcademicYear] = useState<string>('');
  const [catalogPricingTier, setCatalogPricingTier] = useState<'' | 'S' | 'M' | 'L'>('');
  const [catalogSort, setCatalogSort] = useState<SurveyCatalogSort>('newest');
  const [catalogEligibleOnly, setCatalogEligibleOnly] = useState(false);
  const [catalogPage, setCatalogPage] = useState(0);
  const [appliedCatalogFilters, setAppliedCatalogFilters] = useState({
    search: '',
    faculty: '',
    major: '',
  });
  const [catalogData, setCatalogData] = useState<PagedResult<SurveyCatalogItem> | null>(null);
  const [catalogLoading, setCatalogLoading] = useState(false);
  const [catalogError, setCatalogError] = useState<string | null>(null);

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
  const catalogReqSeqRef = useRef(0);
  const onSessionExpiredRef = useRef(onSessionExpired);
  onSessionExpiredRef.current = onSessionExpired;
  const onRequireLoginRef = useRef(onRequireLogin);
  onRequireLoginRef.current = onRequireLogin;
  const onRequireAdminMfaRef = useRef(onRequireAdminMfa);
  onRequireAdminMfaRef.current = onRequireAdminMfa;
  const sessionUserRoleRef = useRef(sessionUser?.role);
  sessionUserRoleRef.current = sessionUser?.role;
  const sessionUserId = sessionUser?.userId ?? null;
  const prevAuthUserIdRef = useRef<number | null>(isAuthenticated ? sessionUserId : null);
  const fillTitleId = useId();
  const catalogSearchId = useId();
  const catalogFacultyId = useId();
  const catalogMajorId = useId();
  const catalogYearId = useId();
  const catalogTierId = useId();
  const catalogSortId = useId();

  const handleSessionExpired = useCallback(() => {
    const wasAdmin = sessionUserRoleRef.current === 'ADMIN';
    catalogReqSeqRef.current += 1;
    setActiveSurveyToFill(null);
    setCatalogData(null);
    setCatalogLoading(false);
    setCatalogError(null);
    setDashboardNotice(null);
    setDetailModalSurveyId(null);
    setDraftModalSurvey(null);
    setShowCreateModal(false);
    if (onSessionExpiredRef.current) {
      onSessionExpiredRef.current(wasAdmin);
      return;
    }
    if (wasAdmin && onRequireAdminMfaRef.current) {
      onRequireAdminMfaRef.current();
      return;
    }
    onRequireLoginRef.current();
  }, [setShowCreateModal]);

  const loadCatalog = useCallback(async () => {
    const seq = ++catalogReqSeqRef.current;
    if (!isAuthenticated || sessionUserId === null) {
      setCatalogData(null);
      setCatalogLoading(false);
      setCatalogError(null);
      return;
    }
    setCatalogLoading(true);
    setCatalogError(null);
    try {
      const result = await fetchSurveyCatalog({
        page: catalogPage,
        size: CATALOG_PAGE_SIZE,
        search: appliedCatalogFilters.search,
        faculty: appliedCatalogFilters.faculty,
        major: appliedCatalogFilters.major,
        academicYear: catalogAcademicYear ? Number(catalogAcademicYear) : null,
        pricingTier: catalogPricingTier,
        eligibleOnly: catalogEligibleOnly,
        sort: catalogSort,
      });
      if (seq !== catalogReqSeqRef.current) return;
      if (result.totalPages > 0 && catalogPage >= result.totalPages) {
        setCatalogPage(result.totalPages - 1);
        return;
      }
      if (result.totalPages === 0 && catalogPage > 0) {
        setCatalogPage(0);
        return;
      }
      setCatalogData(result);
    } catch (err) {
      if (seq !== catalogReqSeqRef.current) return;
      if (err instanceof AuthApiError && (err.status === 401 || err.errorCode === 'MFA_REQUIRED')) {
        handleSessionExpired();
        return;
      }
      setCatalogData(null);
      setCatalogError(err instanceof Error ? err.message : 'Không thể tải danh sách khảo sát đang mở.');
    } finally {
      if (seq === catalogReqSeqRef.current) {
        setCatalogLoading(false);
      }
    }
  }, [
    isAuthenticated,
    sessionUserId,
    catalogPage,
    appliedCatalogFilters,
    catalogAcademicYear,
    catalogPricingTier,
    catalogEligibleOnly,
    catalogSort,
    handleSessionExpired,
  ]);

  useEffect(() => {
    if (isAuthenticated && workspaceTab === 'catalog') {
      void loadCatalog();
    }
    return () => {
      catalogReqSeqRef.current += 1;
    };
  }, [isAuthenticated, workspaceTab, loadCatalog]);

  // Reset session-scoped view, filters, and modals only on logout or switching to a different account
  useEffect(() => {
    const currentAuthUserId = isAuthenticated ? sessionUserId : null;
    const prevAuthUserId = prevAuthUserIdRef.current;
    prevAuthUserIdRef.current = currentAuthUserId;

    if (prevAuthUserId !== null && prevAuthUserId !== currentAuthUserId) {
      catalogReqSeqRef.current += 1;
      setWorkspaceTab('catalog');
      setCatalogSearchInput('');
      setCatalogFacultyInput('');
      setCatalogMajorInput('');
      setCatalogAcademicYear('');
      setCatalogPricingTier('');
      setCatalogSort('newest');
      setCatalogEligibleOnly(false);
      setCatalogPage(0);
      setAppliedCatalogFilters({ search: '', faculty: '', major: '' });
      setCatalogData(null);
      setCatalogLoading(false);
      setCatalogError(null);
      setDashboardNotice(null);
      setDetailModalSurveyId(null);
      setDraftModalSurvey(null);
    }

    if (!isAuthenticated) {
      setActiveSurveyToFill(null);
      if (showCreateModal) {
        setShowCreateModal(false);
      }
    }
  }, [isAuthenticated, sessionUserId]); // eslint-disable-line react-hooks/exhaustive-deps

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
    setDashboardNotice(null);
    setDraftModalMode('create');
    setDraftModalSurvey(null);
    setShowCreateModal(true);
  };

  const handleEditDraft = (survey: BackendSurvey) => {
    setDashboardNotice(null);
    setDraftModalMode('edit');
    setDraftModalSurvey(survey);
    setShowCreateModal(true);
  };

  const handleSubmitDraft = (survey: BackendSurvey) => {
    setDashboardNotice(null);
    setDraftModalMode('submit');
    setDraftModalSurvey(survey);
    setShowCreateModal(true);
  };

  const handleDraftSaved = (_survey: BackendSurvey, message: string) => {
    setDashboardNotice(message);
    setWorkspaceTab('creator');
    setDashboardRefreshKey((k) => k + 1);
  };

  const handleCatalogFilterSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    setCatalogPage(0);
    setAppliedCatalogFilters({
      search: catalogSearchInput.trim(),
      faculty: catalogFacultyInput.trim(),
      major: catalogMajorInput.trim(),
    });
  };

  const handleResetCatalogFilters = () => {
    setCatalogSearchInput('');
    setCatalogFacultyInput('');
    setCatalogMajorInput('');
    setCatalogAcademicYear('');
    setCatalogPricingTier('');
    setCatalogSort('newest');
    setCatalogEligibleOnly(false);
    setCatalogPage(0);
    setAppliedCatalogFilters({ search: '', faculty: '', major: '' });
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

      {/* Authenticated Status Banner */}
      {isAuthenticated ? (
        <div role="status" className="rounded-xl border border-emerald-200 bg-emerald-50 px-5 py-3.5 text-xs text-emerald-950 flex flex-col sm:flex-row sm:items-center justify-between gap-2">
          <div className="flex items-start gap-2">
            <UserCheck className="w-4 h-4 text-emerald-700 shrink-0 mt-0.5" aria-hidden="true" />
            <span>
              Đang đăng nhập bằng <strong>{sessionUser?.email}</strong>. Dữ liệu danh mục khảo sát đang mở và Dashboard người đăng đều lấy trực tiếp từ backend (chế độ <code>SIMULATED</code>; điều kiện đối tượng đối chiếu theo hồ sơ tự khai).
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

      {/* Authenticated Real Backend Workspace (S3-05) */}
      {isAuthenticated ? (
        <div className="space-y-6">
          <div role="group" aria-label="Chế độ xem khảo sát" className="flex items-center gap-1.5 p-1 bg-slate-100 rounded-xl w-fit">
            <button
              type="button"
              aria-pressed={workspaceTab === 'catalog'}
              onClick={() => setWorkspaceTab('catalog')}
              className={`px-4 py-2 text-xs font-semibold rounded-lg transition-all ${
                workspaceTab === 'catalog'
                  ? 'bg-white text-slate-900 shadow-xs'
                  : 'text-slate-600 hover:text-slate-900'
              }`}
            >
              Khảo sát đang mở
            </button>
            <button
              type="button"
              aria-pressed={workspaceTab === 'creator'}
              onClick={() => setWorkspaceTab('creator')}
              className={`px-4 py-2 text-xs font-semibold rounded-lg transition-all ${
                workspaceTab === 'creator'
                  ? 'bg-white text-slate-900 shadow-xs'
                  : 'text-slate-600 hover:text-slate-900'
              }`}
            >
              Dashboard người đăng
            </button>
            <button
              type="button"
              aria-pressed={workspaceTab === 'history'}
              onClick={() => {
                setWorkspaceTab('history');
                setHistoryRefreshKey((k) => k + 1);
              }}
              className={`px-4 py-2 text-xs font-semibold rounded-lg transition-all ${
                workspaceTab === 'history'
                  ? 'bg-white text-slate-900 shadow-xs'
                  : 'text-slate-600 hover:text-slate-900'
              }`}
            >
              Lịch sử của tôi
            </button>
          </div>

          {workspaceTab === 'catalog' ? (
            <section aria-label="Danh mục khảo sát đang mở" className="space-y-6">
              <form
                onSubmit={handleCatalogFilterSubmit}
                className="bg-white rounded-2xl border border-slate-200 p-5 shadow-xs space-y-4 text-xs"
              >
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <h2 className="text-sm font-bold text-slate-900">
                    Lọc khảo sát đang mở (ACTIVE)
                  </h2>
                  <button
                    type="button"
                    onClick={() => void loadCatalog()}
                    disabled={catalogLoading}
                    className="px-3 py-1.5 rounded-lg border border-slate-300 text-slate-700 hover:bg-slate-50 font-medium inline-flex items-center gap-1.5 disabled:opacity-50"
                  >
                    <RefreshCw className={`w-3.5 h-3.5 ${catalogLoading ? 'animate-spin' : ''}`} aria-hidden="true" />
                    <span>Làm mới</span>
                  </button>
                </div>

                <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-6 gap-3">
                  <div className="lg:col-span-2 space-y-1">
                    <label htmlFor={catalogSearchId} className="block font-medium text-slate-700">
                      Từ khóa
                    </label>
                    <input
                      id={catalogSearchId}
                      type="search"
                      maxLength={200}
                      value={catalogSearchInput}
                      onChange={(e) => setCatalogSearchInput(e.target.value)}
                      placeholder="Tiêu đề, mô tả, nhóm NCKH..."
                      className="w-full px-3 py-2 border border-slate-300 rounded-lg text-slate-900 focus:ring-1 focus:ring-indigo-900"
                    />
                  </div>
                  <div className="space-y-1">
                    <label htmlFor={catalogFacultyId} className="block font-medium text-slate-700">
                      Khoa
                    </label>
                    <input
                      id={catalogFacultyId}
                      type="text"
                      maxLength={120}
                      value={catalogFacultyInput}
                      onChange={(e) => setCatalogFacultyInput(e.target.value)}
                      placeholder="Ví dụ: CNTT"
                      className="w-full px-3 py-2 border border-slate-300 rounded-lg text-slate-900 focus:ring-1 focus:ring-indigo-900"
                    />
                  </div>
                  <div className="space-y-1">
                    <label htmlFor={catalogMajorId} className="block font-medium text-slate-700">
                      Ngành
                    </label>
                    <input
                      id={catalogMajorId}
                      type="text"
                      maxLength={120}
                      value={catalogMajorInput}
                      onChange={(e) => setCatalogMajorInput(e.target.value)}
                      placeholder="Ví dụ: Sư phạm Tin"
                      className="w-full px-3 py-2 border border-slate-300 rounded-lg text-slate-900 focus:ring-1 focus:ring-indigo-900"
                    />
                  </div>
                  <div className="space-y-1">
                    <label htmlFor={catalogYearId} className="block font-medium text-slate-700">
                      Năm học
                    </label>
                    <select
                      id={catalogYearId}
                      value={catalogAcademicYear}
                      onChange={(e) => {
                        setCatalogAcademicYear(e.target.value);
                        setCatalogPage(0);
                      }}
                      className="w-full px-3 py-2 border border-slate-300 rounded-lg bg-white text-slate-900 focus:ring-1 focus:ring-indigo-900"
                    >
                      <option value="">Tất cả năm</option>
                      {[1, 2, 3, 4, 5, 6].map((year) => (
                        <option key={year} value={year}>
                          Năm {year}
                        </option>
                      ))}
                    </select>
                  </div>
                  <div className="space-y-1">
                    <label htmlFor={catalogTierId} className="block font-medium text-slate-700">
                      Bậc thời lượng
                    </label>
                    <select
                      id={catalogTierId}
                      value={catalogPricingTier}
                      onChange={(e) => {
                        setCatalogPricingTier(e.target.value as '' | 'S' | 'M' | 'L');
                        setCatalogPage(0);
                      }}
                      className="w-full px-3 py-2 border border-slate-300 rounded-lg bg-white text-slate-900 focus:ring-1 focus:ring-indigo-900"
                    >
                      <option value="">Mọi bậc</option>
                      <option value="S">Bậc S (ngắn)</option>
                      <option value="M">Bậc M (vừa)</option>
                      <option value="L">Bậc L (dài)</option>
                    </select>
                  </div>
                </div>

                <div className="flex flex-wrap items-center justify-between gap-3 pt-1">
                  <div className="flex flex-wrap items-center gap-4">
                    <label className="inline-flex items-center gap-2 text-slate-800 cursor-pointer">
                      <input
                        type="checkbox"
                        checked={catalogEligibleOnly}
                        onChange={(e) => {
                          setCatalogEligibleOnly(e.target.checked);
                          setCatalogPage(0);
                        }}
                        className="rounded text-indigo-900 focus:ring-indigo-900"
                      />
                      <span>Chỉ hiện khảo sát phù hợp hồ sơ tự khai của tôi</span>
                    </label>

                    <div className="inline-flex items-center gap-2">
                      <label htmlFor={catalogSortId} className="text-slate-600 font-medium">
                        Sắp xếp:
                      </label>
                      <select
                        id={catalogSortId}
                        value={catalogSort}
                        onChange={(e) => {
                          setCatalogSort(e.target.value as SurveyCatalogSort);
                          setCatalogPage(0);
                        }}
                        className="px-2.5 py-1.5 border border-slate-300 rounded-lg bg-white text-slate-900"
                      >
                        <option value="newest">Mới duyệt nhất</option>
                        <option value="reward_desc">Thưởng cao nhất</option>
                        <option value="duration_asc">Thời lượng ngắn nhất</option>
                        <option value="deadline_asc">Sắp hết hạn</option>
                      </select>
                    </div>
                  </div>

                  <div className="flex items-center gap-2">
                    <button
                      type="button"
                      onClick={handleResetCatalogFilters}
                      className="px-3 py-1.5 rounded-lg border border-slate-300 text-slate-700 hover:bg-slate-50 font-medium"
                    >
                      Đặt lại
                    </button>
                    <button
                      type="submit"
                      className="px-4 py-1.5 rounded-lg bg-indigo-950 hover:bg-indigo-900 text-white font-semibold inline-flex items-center gap-1.5"
                    >
                      <Search className="w-3.5 h-3.5" aria-hidden="true" />
                      <span>Áp dụng lọc</span>
                    </button>
                  </div>
                </div>
              </form>

              {catalogError ? (
                <div role="alert" className="rounded-xl border border-rose-200 bg-rose-50 px-4 py-3 text-xs text-rose-900">
                  {catalogError}
                </div>
              ) : !catalogData || catalogData.items.length === 0 ? (
                <div className="space-y-3">
                  <div className="bg-white rounded-2xl border border-dashed border-slate-300 p-10 text-center text-xs text-slate-600">
                    {catalogLoading
                      ? 'Đang tải danh sách khảo sát đang mở...'
                      : 'Hiện chưa có khảo sát ACTIVE nào phù hợp với bộ lọc của bạn.'}
                  </div>
                  {catalogPage > 0 && (
                    <div className="flex justify-center">
                      <button
                        type="button"
                        disabled={catalogLoading}
                        onClick={() => setCatalogPage((p) => Math.max(0, p - 1))}
                        className="px-3 py-1.5 rounded-lg border border-slate-300 bg-white hover:bg-slate-50 text-xs inline-flex items-center gap-1 disabled:opacity-40"
                      >
                        <ChevronLeft className="w-3.5 h-3.5" aria-hidden="true" />
                        <span>Quay về trang trước</span>
                      </button>
                    </div>
                  )}
                </div>
              ) : (
                <>
                  <div className="grid grid-cols-1 lg:grid-cols-2 gap-6">
                    {catalogData.items.map((item) => {
                      const progressPercent = item.targetResponses > 0
                        ? Math.max(0, Math.min(100, Math.round((item.currentResponses / item.targetResponses) * 100)))
                        : 0;
                      return (
                        <article
                          key={item.id}
                          className="bg-white rounded-2xl border border-slate-200 p-6 shadow-xs hover:shadow-md transition-all flex flex-col justify-between gap-5"
                        >
                          <div className="space-y-3">
                            <div className="flex flex-wrap items-center justify-between gap-2 text-xs">
                              <div className="flex items-center gap-1.5">
                                {item.pricingTier && (
                                  <span className="font-mono font-semibold text-indigo-900 bg-indigo-50 border border-indigo-200 px-2 py-0.5 rounded">
                                    Bậc {item.pricingTier}
                                  </span>
                                )}
                                <span
                                  className={`px-2 py-0.5 rounded-full border text-[11px] font-semibold ${
                                    item.acceptingParticipation
                                      ? 'bg-emerald-50 text-emerald-900 border-emerald-200'
                                      : 'bg-amber-50 text-amber-900 border-amber-200'
                                  }`}
                                >
                                  {item.acceptingParticipation
                                    ? 'Phù hợp · Đang nhận mẫu'
                                    : item.ownSurvey
                                      ? 'Khảo sát của bạn'
                                      : 'Cần kiểm tra điều kiện'}
                                </span>
                              </div>
                              <div className="flex items-center gap-1 text-slate-500">
                                <Clock className="w-3.5 h-3.5" aria-hidden="true" />
                                <span>{formatCatalogDate(item.deadlineAt)}</span>
                              </div>
                            </div>

                            <h3 className="text-base font-bold text-slate-900 leading-snug break-words">
                              {item.title}
                            </h3>

                            {item.description && (
                              <p className="text-xs text-slate-600 leading-relaxed line-clamp-3">
                                {item.description}
                              </p>
                            )}

                            <div className="grid grid-cols-3 gap-2 text-xs tabular-nums">
                              <div className="bg-emerald-50 border border-emerald-200 rounded-lg p-2.5">
                                <div className="text-[10px] text-emerald-800">Thưởng (SIM)</div>
                                <div className="font-mono font-bold text-emerald-950">
                                  {formatVnd(item.rewardPerResponse)}
                                </div>
                              </div>
                              <div className="bg-slate-50 border border-slate-200 rounded-lg p-2.5">
                                <div className="text-[10px] text-slate-600">Thời lượng</div>
                                <div className="font-bold text-slate-900">{item.durationMinutes} phút</div>
                              </div>
                              <div className="bg-slate-50 border border-slate-200 rounded-lg p-2.5">
                                <div className="text-[10px] text-slate-600">Suất còn lại</div>
                                <div className="font-mono font-bold text-slate-900">
                                  {item.remainingSlots} / {item.targetResponses}
                                </div>
                              </div>
                            </div>

                            <div className="bg-slate-50 rounded-xl p-3 text-xs text-slate-600 space-y-1">
                              {item.researchGroupName && (
                                <div>
                                  <span className="font-semibold text-slate-800">Nhóm NCKH:</span>{' '}
                                  {item.researchGroupName}
                                </div>
                              )}
                              <div>
                                <span className="font-semibold text-slate-800">Điều kiện:</span>{' '}
                                {item.targetFaculty || 'Mọi khoa'} · {item.targetMajor || 'Mọi ngành'} ·{' '}
                                {item.targetAcademicYear ? `Năm ${item.targetAcademicYear}` : 'Mọi năm'}
                              </div>
                            </div>

                            <div className="space-y-1">
                              <div className="flex items-center justify-between text-xs text-slate-600 tabular-nums">
                                <span>Tiến độ thu thập mẫu</span>
                                <span className="font-mono font-semibold text-slate-900">
                                  {item.currentResponses} / {item.targetResponses} ({progressPercent}%)
                                </span>
                              </div>
                              <div
                                role="progressbar"
                                aria-label={`Tiến độ khảo sát ${item.title}`}
                                aria-valuenow={progressPercent}
                                aria-valuemin={0}
                                aria-valuemax={100}
                                className="w-full h-2 bg-slate-100 rounded-full overflow-hidden"
                              >
                                <div
                                  className={`h-full rounded-full ${progressPercent >= 100 ? 'bg-emerald-600' : 'bg-indigo-600'}`}
                                  style={{ width: `${progressPercent}%` }}
                                />
                              </div>
                            </div>
                          </div>

                          <div className="pt-4 border-t border-slate-100 flex items-center justify-between gap-3">
                            <span className="text-[11px] text-slate-500">
                              Chế độ {item.releaseMode}
                            </span>
                            <button
                              type="button"
                              onClick={() => {
                                setDetailModalMode('catalog');
                                setDetailModalSurveyId(item.id);
                              }}
                              className="px-4 py-2 bg-indigo-950 hover:bg-indigo-900 text-white text-xs font-semibold rounded-lg shadow-xs inline-flex items-center gap-1.5"
                            >
                              <Eye className="w-4 h-4" aria-hidden="true" />
                              <span>Xem chi tiết</span>
                            </button>
                          </div>
                        </article>
                      );
                    })}
                  </div>

                  {catalogData.totalPages > 0 && (
                    <div className="bg-white rounded-xl border border-slate-200 px-4 py-3 flex flex-wrap items-center justify-between gap-3 text-xs text-slate-600">
                      <span className="tabular-nums">
                        Trang <strong>{catalogData.page + 1}</strong> / {catalogData.totalPages} ({catalogData.totalElements} khảo sát ACTIVE)
                      </span>
                      <div className="flex items-center gap-2">
                        <button
                          type="button"
                          disabled={catalogData.page <= 0 || catalogLoading}
                          onClick={() => setCatalogPage((p) => Math.max(0, p - 1))}
                          className="px-3 py-1.5 rounded-lg border border-slate-300 hover:bg-slate-50 inline-flex items-center gap-1 disabled:opacity-40"
                        >
                          <ChevronLeft className="w-3.5 h-3.5" aria-hidden="true" />
                          <span>Trước</span>
                        </button>
                        <button
                          type="button"
                          disabled={catalogData.page + 1 >= catalogData.totalPages || catalogLoading}
                          onClick={() => setCatalogPage((p) => p + 1)}
                          className="px-3 py-1.5 rounded-lg border border-slate-300 hover:bg-slate-50 inline-flex items-center gap-1 disabled:opacity-40"
                        >
                          <span>Sau</span>
                          <ChevronRight className="w-3.5 h-3.5" aria-hidden="true" />
                        </button>
                      </div>
                    </div>
                  )}
                </>
              )}
            </section>
          ) : workspaceTab === 'creator' ? (
            <CreatorDashboardSection
              refreshKey={dashboardRefreshKey}
              notice={dashboardNotice}
              onNotice={setDashboardNotice}
              onCreateNew={handleOpenCreateModal}
              onEditDraft={handleEditDraft}
              onSubmitDraft={handleSubmitDraft}
              onViewDetail={(id) => {
                setDetailModalMode('creator');
                setDetailModalSurveyId(id);
              }}
              onSessionExpired={handleSessionExpired}
            />
          ) : (
            <StudentSubmissionHistorySection
              refreshKey={historyRefreshKey}
              onSessionExpired={handleSessionExpired}
            />
          )}
        </div>
      ) : (
        <>
          {/* Guest Filter Tabs (Demo Preview preserved for S2-05) */}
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

          {/* Guest Demo Survey Cards Grid */}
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
        </>
      )}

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

      {/* Survey Detail Modal (catalog & creator modes, S3-05) */}
      <SurveyDetailModal
        surveyId={isAuthenticated ? detailModalSurveyId : null}
        mode={detailModalMode}
        onClose={() => setDetailModalSurveyId(null)}
        onSessionExpired={handleSessionExpired}
      />
    </div>
  );
};
