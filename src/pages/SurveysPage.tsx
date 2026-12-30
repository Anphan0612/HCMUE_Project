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
  LogIn
} from 'lucide-react';
import { ResearchSurvey, SurveyQuestion } from '../types';
import { AuthSessionUser } from '../services/auth/authApi';

interface SurveysPageProps {
  surveys: ResearchSurvey[];
  onAddSurvey: (survey: ResearchSurvey) => void;
  onAnswerSurvey: (surveyId: string) => void;
  isCreateModalOpen?: boolean;
  setIsCreateModalOpen?: (open: boolean) => void;
  sessionUser: AuthSessionUser | null;
  onRequireLogin: () => void;
  onRequireAdminMfa?: () => void;
}

export const SurveysPage: React.FC<SurveysPageProps> = ({
  surveys,
  onAddSurvey,
  onAnswerSurvey,
  isCreateModalOpen = false,
  setIsCreateModalOpen,
  sessionUser,
  onRequireLogin,
  onRequireAdminMfa,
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
  const createDialogRef = useRef<HTMLDialogElement>(null);
  const createTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);
  const fillTitleId = useId();
  const createTitleId = useId();
  const newTitleId = useId();
  const newTeamId = useId();
  const newLeaderId = useId();
  const newAdvisorId = useId();
  const newCategoryId = useId();
  const newTargetResponsesId = useId();
  const newDeadlineId = useId();
  const newAudienceId = useId();
  const newDescriptionId = useId();

  // Form state for creating a new survey
  const [newTitle, setNewTitle] = useState('');
  const [newTeamName, setNewTeamName] = useState('');
  const [newAdvisor, setNewAdvisor] = useState('');
  const [newStudentLeader, setNewStudentLeader] = useState('');
  const [newTargetAudience, setNewTargetAudience] = useState('');
  const [newDescription, setNewDescription] = useState('');
  const [newTargetResponses, setNewTargetResponses] = useState(200);
  const [newDeadline, setNewDeadline] = useState('30/06/2026');
  const [newCategory, setNewCategory] = useState('Phương pháp dạy học');
  const [createSuccess, setCreateSuccess] = useState(false);

  const clearCreateTimer = useCallback(() => {
    if (createTimerRef.current !== null) {
      clearTimeout(createTimerRef.current);
      createTimerRef.current = null;
    }
  }, []);

  const resetCreateForm = useCallback(() => {
    setNewTitle('');
    setNewTeamName('');
    setNewAdvisor('');
    setNewStudentLeader('');
    setNewTargetAudience('');
    setNewDescription('');
    setNewTargetResponses(200);
    setNewDeadline('30/06/2026');
    setNewCategory('Phương pháp dạy học');
  }, []);

  useEffect(() => clearCreateTimer, [clearCreateTimer]);

  // Close survey modals immediately if user loses session / logs out
  useEffect(() => {
    if (!isAuthenticated) {
      clearCreateTimer();
      setActiveSurveyToFill(null);
      if (showCreateModal) {
        setShowCreateModal(false);
      }
    }
  }, [isAuthenticated, showCreateModal, clearCreateTimer, setShowCreateModal]);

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

  // Sync native <dialog> for creating surveys
  useEffect(() => {
    const dialog = createDialogRef.current;
    if (!dialog) return;
    if (showCreateModal && isAuthenticated) {
      if (!dialog.open) dialog.showModal();
    } else if (dialog.open) {
      dialog.close();
    }
  }, [showCreateModal, isAuthenticated]);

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
    clearCreateTimer();
    setCreateSuccess(false);
    setShowCreateModal(true);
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

  const handleCreateSurveySubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!isAuthenticated) {
      setShowCreateModal(false);
      requestSurveyAuth();
      return;
    }
    if (!newTitle.trim() || !newTeamName.trim()) return;

    const defaultQuestions: SurveyQuestion[] = [
      {
        id: 'q1',
        title: 'Bạn đang là sinh viên khóa nào thuộc trường?',
        type: 'single',
        options: ['K71', 'K72', 'K73', 'K74'],
        required: true,
      },
      {
        id: 'q2',
        title: 'Mức độ bạn quan tâm đến nội dung đề tài này?',
        type: 'scale',
        options: ['1 - Không quan tâm', '2 - Ít quan tâm', '3 - Bình thường', '4 - Quan tâm', '5 - Rất quan tâm'],
        required: true,
      },
      {
        id: 'q3',
        title: 'Ý kiến đóng góp hoặc đề xuất thực tiễn của bạn cho nhóm nghiên cứu:',
        type: 'text',
        required: false,
      },
    ];

    const survey: ResearchSurvey = {
      id: `sur-${Date.now()}`,
      title: newTitle.trim(),
      teamName: newTeamName.trim(),
      facultyAdvisor: newAdvisor.trim() || 'Cố vấn mẫu',
      studentLeader: newStudentLeader.trim() || 'Đại diện nhóm mẫu',
      email: sessionUser?.email || 'demo-survey@example.invalid',
      targetAudience: newTargetAudience.trim() || 'Toàn thể sinh viên và giảng viên',
      description: newDescription.trim(),
      currentResponses: 0,
      targetResponses: Number(newTargetResponses) || 200,
      deadline: newDeadline.trim(),
      category: newCategory,
      questions: defaultQuestions,
    };

    onAddSurvey(survey);
    setCreateSuccess(true);
    clearCreateTimer();
    createTimerRef.current = setTimeout(() => {
      createTimerRef.current = null;
      setCreateSuccess(false);
      setShowCreateModal(false);
      resetCreateForm();
    }, 1200);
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
              Đang đăng nhập bằng <strong>{sessionUser?.email}</strong>. Chế độ khảo sát hiện tại là giao diện mô phỏng dữ liệu mẫu (lưu trữ/escrow backend đầy đủ sẽ hoàn thiện ở Sprint 3–4).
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

      {/* Native <dialog>: Create New Survey Modal */}
      <dialog
        ref={createDialogRef}
        aria-labelledby={createTitleId}
        onCancel={(e) => {
          e.preventDefault();
          clearCreateTimer();
          setShowCreateModal(false);
        }}
        onClose={() => {
          clearCreateTimer();
          setShowCreateModal(false);
        }}
        className="app-dialog m-auto bg-white rounded-2xl max-w-lg w-[calc(100%-2rem)] max-h-[90vh] overflow-hidden shadow-2xl border border-slate-200 p-0"
      >
        <div className="flex flex-col max-h-[90vh]">
          <div className="px-6 py-4 border-b border-slate-200 flex items-center justify-between shrink-0 gap-3">
            <h2 id={createTitleId} className="flex items-center gap-2 text-slate-900 font-bold text-base">
              <PlusCircle className="w-5 h-5 text-indigo-900" aria-hidden="true" />
              <span>Đăng Bài Khảo Sát Cho Nhóm NCKH</span>
            </h2>
            <button
              type="button"
              aria-label="Đóng biểu mẫu đăng khảo sát"
              onClick={() => {
                clearCreateTimer();
                setShowCreateModal(false);
              }}
              className="p-1.5 rounded-md text-slate-500 hover:text-slate-800 hover:bg-slate-100"
            >
              <X className="w-5 h-5" aria-hidden="true" />
            </button>
          </div>

          <div className="p-6 overflow-y-auto">
            {createSuccess ? (
              <div role="status" className="py-8 text-center space-y-3">
                <CheckCircle2 className="w-12 h-12 text-emerald-600 mx-auto" aria-hidden="true" />
                <h3 className="text-base font-bold text-slate-900">Đã thêm khảo sát mẫu!</h3>
                <p className="text-xs text-slate-600">
                  Bảng hỏi đã được thêm tạm thời vào danh sách giao diện để kiểm thử.
                </p>
              </div>
            ) : (
              <form onSubmit={handleCreateSurveySubmit} className="space-y-4 text-xs">
                <div>
                  <label htmlFor={newTitleId} className="block font-medium text-slate-700 mb-1">
                    Tên đề tài / Tiêu đề khảo sát *
                  </label>
                  <input
                    id={newTitleId}
                    type="text"
                    required
                    value={newTitle}
                    onChange={(e) => setNewTitle(e.target.value)}
                    placeholder="VD: Khảo sát thói quen tự học và kỹ năng công nghệ của sinh viên"
                    className="w-full px-3 py-2 border border-slate-300 rounded-lg text-slate-900"
                  />
                </div>

                <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
                  <div>
                    <label htmlFor={newTeamId} className="block font-medium text-slate-700 mb-1">
                      Tên nhóm NCKH *
                    </label>
                    <input
                      id={newTeamId}
                      type="text"
                      required
                      value={newTeamName}
                      onChange={(e) => setNewTeamName(e.target.value)}
                      placeholder="Nhóm NCKH mẫu 1"
                      className="w-full px-3 py-2 border border-slate-300 rounded-lg text-slate-900"
                    />
                  </div>
                  <div>
                    <label htmlFor={newLeaderId} className="block font-medium text-slate-700 mb-1">
                      Chủ nhiệm đề tài
                    </label>
                    <input
                      id={newLeaderId}
                      type="text"
                      value={newStudentLeader}
                      onChange={(e) => setNewStudentLeader(e.target.value)}
                      placeholder="Nguyễn Văn A"
                      className="w-full px-3 py-2 border border-slate-300 rounded-lg text-slate-900"
                    />
                  </div>
                </div>

                <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
                  <div>
                    <label htmlFor={newAdvisorId} className="block font-medium text-slate-700 mb-1">
                      Giảng viên hướng dẫn
                    </label>
                    <input
                      id={newAdvisorId}
                      type="text"
                      value={newAdvisor}
                      onChange={(e) => setNewAdvisor(e.target.value)}
                      placeholder="Cố vấn hướng dẫn mẫu"
                      className="w-full px-3 py-2 border border-slate-300 rounded-lg text-slate-900"
                    />
                  </div>
                  <div>
                    <label htmlFor={newCategoryId} className="block font-medium text-slate-700 mb-1">
                      Lĩnh vực nghiên cứu
                    </label>
                    <select
                      id={newCategoryId}
                      value={newCategory}
                      onChange={(e) => setNewCategory(e.target.value)}
                      className="w-full px-3 py-2 border border-slate-300 rounded-lg text-slate-900"
                    >
                      <option value="Phương pháp dạy học">Phương pháp dạy học</option>
                      <option value="Công nghệ giáo dục">Công nghệ giáo dục &amp; AI</option>
                      <option value="Tâm lý học đường">Tâm lý học đường</option>
                      <option value="Quản lý giáo dục">Quản lý &amp; Đo lường</option>
                    </select>
                  </div>
                </div>

                <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
                  <div>
                    <label htmlFor={newTargetResponsesId} className="block font-medium text-slate-700 mb-1">
                      Số lượng mẫu mong muốn
                    </label>
                    <input
                      id={newTargetResponsesId}
                      type="number"
                      min="10"
                      max="1000"
                      value={newTargetResponses}
                      onChange={(e) => {
                        const raw = e.target.value;
                        setNewTargetResponses(raw === '' ? 10 : Number(raw));
                      }}
                      className="w-full px-3 py-2 border border-slate-300 rounded-lg text-slate-900"
                    />
                  </div>
                  <div>
                    <label htmlFor={newDeadlineId} className="block font-medium text-slate-700 mb-1">
                      Hạn chót thu thập
                    </label>
                    <input
                      id={newDeadlineId}
                      type="text"
                      value={newDeadline}
                      onChange={(e) => setNewDeadline(e.target.value)}
                      className="w-full px-3 py-2 border border-slate-300 rounded-lg text-slate-900"
                    />
                  </div>
                </div>

                <div>
                  <label htmlFor={newAudienceId} className="block font-medium text-slate-700 mb-1">
                    Đối tượng khảo sát
                  </label>
                  <input
                    id={newAudienceId}
                    type="text"
                    value={newTargetAudience}
                    onChange={(e) => setNewTargetAudience(e.target.value)}
                    placeholder="Sinh viên năm 1 - 4..."
                    className="w-full px-3 py-2 border border-slate-300 rounded-lg text-slate-900"
                  />
                </div>

                <div>
                  <label htmlFor={newDescriptionId} className="block font-medium text-slate-700 mb-1">
                    Mục đích &amp; Tóm tắt khảo sát *
                  </label>
                  <textarea
                    id={newDescriptionId}
                    required
                    rows={3}
                    value={newDescription}
                    onChange={(e) => setNewDescription(e.target.value)}
                    placeholder="Mô tả mục tiêu nghiên cứu và ý nghĩa của việc thu thập dữ liệu..."
                    className="w-full px-3 py-2 border border-slate-300 rounded-lg text-slate-900"
                  />
                </div>

                <div className="pt-2 flex items-center justify-end gap-3 border-t border-slate-100">
                  <button
                    type="button"
                    onClick={() => {
                      clearCreateTimer();
                      setShowCreateModal(false);
                    }}
                    className="px-4 py-2 text-slate-600 hover:bg-slate-100 rounded-lg"
                  >
                    Hủy bỏ
                  </button>
                  <button
                    type="submit"
                    className="px-4 py-2 bg-indigo-950 hover:bg-indigo-900 text-white font-medium rounded-lg shadow-xs"
                  >
                    Đăng Khảo Sát (Mô phỏng)
                  </button>
                </div>
              </form>
            )}
          </div>
        </div>
      </dialog>
    </div>
  );
};
