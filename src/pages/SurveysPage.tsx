import React, { useState } from 'react';
import { 
  ClipboardCheck, 
  PlusCircle, 
  Users, 
  Clock, 
  CheckCircle2, 
  BarChart3, 
  X, 
  Send,
  UserCheck,
  Tag
} from 'lucide-react';
import { ResearchSurvey, SurveyQuestion } from '../types';

interface SurveysPageProps {
  surveys: ResearchSurvey[];
  onAddSurvey: (survey: ResearchSurvey) => void;
  onAnswerSurvey: (surveyId: string) => void;
  isCreateModalOpen?: boolean;
  setIsCreateModalOpen?: (open: boolean) => void;
}

export const SurveysPage: React.FC<SurveysPageProps> = ({
  surveys,
  onAddSurvey,
  onAnswerSurvey,
  isCreateModalOpen = false,
  setIsCreateModalOpen,
}) => {
  const [selectedCategory, setSelectedCategory] = useState<string>('all');
  const [activeSurveyToFill, setActiveSurveyToFill] = useState<ResearchSurvey | null>(null);
  const [answers, setAnswers] = useState<Record<string, any>>({});
  const [submissionSuccess, setSubmissionSuccess] = useState(false);
  const [certificateCode, setCertificateCode] = useState('');

  // Local state for internal create modal if not managed from parent
  const [internalCreateModal, setInternalCreateModal] = useState(false);
  const showCreateModal = isCreateModalOpen || internalCreateModal;
  const setShowCreateModal = (open: boolean) => {
    if (setIsCreateModalOpen) {
      setIsCreateModalOpen(open);
    } else {
      setInternalCreateModal(open);
    }
  };

  // Form state for creating a new survey
  const [newTitle, setNewTitle] = useState('');
  const [newTeamName, setNewTeamName] = useState('');
  const [newAdvisor, setNewAdvisor] = useState('');
  const [newStudentLeader, setNewStudentLeader] = useState('');
  const [newEmail, setNewEmail] = useState('');
  const [newTargetAudience, setNewTargetAudience] = useState('');
  const [newDescription, setNewDescription] = useState('');
  const [newTargetResponses, setNewTargetResponses] = useState(200);
  const [newDeadline, setNewDeadline] = useState('30/06/2026');
  const [newCategory, setNewCategory] = useState('Phương pháp dạy học');
  const [createSuccess, setCreateSuccess] = useState(false);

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

  const handleStartSurvey = (survey: ResearchSurvey) => {
    setActiveSurveyToFill(survey);
    setAnswers({});
    setSubmissionSuccess(false);
  };

  const handleOptionChange = (questionId: string, value: string) => {
    setAnswers((prev) => ({ ...prev, [questionId]: value }));
  };

  const handleMultipleOptionToggle = (questionId: string, option: string) => {
    const currentList: string[] = answers[questionId] || [];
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
    if (!activeSurveyToFill) return;

    onAnswerSurvey(activeSurveyToFill.id);
    const code = `KHGD-SRV-${Math.floor(100000 + Math.random() * 900000)}`;
    setCertificateCode(code);
    setSubmissionSuccess(true);
  };

  const handleCreateSurveySubmit = (e: React.FormEvent) => {
    e.preventDefault();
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
      title: newTitle,
      teamName: newTeamName,
      facultyAdvisor: newAdvisor || 'Ban Cố vấn Khoa KHGD',
      studentLeader: newStudentLeader || 'Đại diện nhóm',
      email: newEmail || 'nckh.khgd@edu-univ.vn',
      targetAudience: newTargetAudience || 'Toàn thể sinh viên và giảng viên',
      description: newDescription,
      currentResponses: 1,
      targetResponses: Number(newTargetResponses) || 200,
      deadline: newDeadline,
      category: newCategory,
      questions: defaultQuestions,
    };

    onAddSurvey(survey);
    setCreateSuccess(true);
    setTimeout(() => {
      setCreateSuccess(false);
      setShowCreateModal(false);
      setNewTitle('');
      setNewTeamName('');
      setNewDescription('');
    }, 1200);
  };

  return (
    <div className="max-w-7xl mx-auto px-4 sm:px-6 lg:px-8 py-10 space-y-10">
      {/* Header Banner */}
      <div className="bg-white rounded-2xl border border-slate-200 p-8 shadow-xs flex flex-col md:flex-row items-start md:items-center justify-between gap-6">
        <div className="space-y-2">
          <div className="inline-flex items-center gap-2 text-xs font-semibold text-amber-800 uppercase tracking-wide">
            <ClipboardCheck className="w-4 h-4" />
            <span>KHÔNG GIAN THU THẬP DỮ LIỆU ĐỀ TÀI</span>
          </div>
          <h1 className="text-2xl sm:text-3xl font-bold text-slate-900 font-academic">
            Trang 3: Khảo Sát Nghiên Cứu Khoa Học
          </h1>
          <p className="text-sm text-slate-600 max-w-2xl leading-relaxed">
            Hỗ trợ các nhóm nghiên cứu sinh viên Khoa KHGD đăng tải bảng hỏi thu thập số liệu mẫu thực nghiệm. Sinh viên toàn trường tham gia trả lời giúp đỡ đồng nghiệp và tích lũy điểm rèn luyện học thuật.
          </p>
        </div>

        <button
          onClick={() => setShowCreateModal(true)}
          className="px-4 py-2.5 bg-indigo-950 hover:bg-indigo-900 text-white text-xs font-semibold rounded-lg shadow-xs transition-all flex items-center gap-2 shrink-0"
        >
          <PlusCircle className="w-4 h-4" />
          <span>Đăng Bài Khảo Sát Cho Nhóm NCKH</span>
        </button>
      </div>

      {/* Filter Tabs */}
      <div className="flex items-center gap-1.5 p-1 bg-slate-100/90 rounded-xl max-w-full overflow-x-auto">
        {categories.map((cat) => {
          const isActive = selectedCategory === cat.id;
          return (
            <button
              key={cat.id}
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
                {/* Meta header */}
                <div className="flex items-center justify-between text-xs text-slate-500">
                  <span className="font-semibold text-indigo-900 bg-indigo-50 px-2.5 py-1 rounded">
                    {survey.category}
                  </span>
                  <div className="flex items-center gap-1 text-slate-500">
                    <Clock className="w-3.5 h-3.5" />
                    <span>Hạn chót: {survey.deadline}</span>
                  </div>
                </div>

                <h3 className="text-base font-bold text-slate-900 leading-snug">
                  {survey.title}
                </h3>

                <p className="text-xs text-slate-600 leading-relaxed line-clamp-3">
                  {survey.description}
                </p>

                {/* Team Info */}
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

                {/* Response Progress Bar */}
                <div className="space-y-1.5 pt-1">
                  <div className="flex items-center justify-between text-xs">
                    <span className="text-slate-600 font-medium">Tiến độ thu thập mẫu:</span>
                    <span className="font-mono font-semibold text-slate-900 tabular-nums">
                      {survey.currentResponses} / {survey.targetResponses} ({progressPercent}%)
                    </span>
                  </div>
                  <div className="w-full h-2.5 bg-slate-100 rounded-full overflow-hidden">
                    <div
                      className={`h-full transition-all duration-500 rounded-full ${
                        progressPercent >= 100 ? 'bg-emerald-600' : 'bg-indigo-600'
                      }`}
                      style={{ width: `${progressPercent}%` }}
                    />
                  </div>
                </div>
              </div>

              {/* Action */}
              <div className="pt-6 mt-6 border-t border-slate-100 flex items-center justify-between">
                <span className="text-xs text-slate-500">
                  {survey.questions?.length || 3} câu hỏi học thuật
                </span>
                <button
                  onClick={() => handleStartSurvey(survey)}
                  className="px-4 py-2 bg-indigo-950 hover:bg-indigo-900 text-white text-xs font-semibold rounded-lg shadow-xs transition-colors flex items-center gap-1.5"
                >
                  <ClipboardCheck className="w-4 h-4" />
                  <span>Làm Khảo Sát Trực Tiếp</span>
                </button>
              </div>
            </div>
          );
        })}
      </div>

      {/* Direct Interactive Survey Filling Modal */}
      {activeSurveyToFill && (
        <div className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-slate-900/60 backdrop-blur-xs animate-in fade-in">
          <div className="bg-white rounded-2xl max-w-2xl w-full max-h-[90vh] overflow-hidden shadow-2xl border border-slate-200 flex flex-col">
            {/* Modal Header */}
            <div className="px-6 py-4 border-b border-slate-200 flex items-center justify-between bg-indigo-950 text-white shrink-0">
              <div>
                <span className="text-xs text-amber-300 font-semibold uppercase tracking-wider">
                  PHIẾU KHẢO SÁT HỌC THUẬT
                </span>
                <h3 className="text-sm sm:text-base font-bold text-white line-clamp-1">
                  {activeSurveyToFill.title}
                </h3>
              </div>
              <button
                onClick={() => setActiveSurveyToFill(null)}
                className="p-1 rounded-md text-white/70 hover:text-white hover:bg-white/10"
              >
                <X className="w-5 h-5" />
              </button>
            </div>

            {/* Modal Body */}
            <div className="p-6 overflow-y-auto space-y-6">
              {submissionSuccess ? (
                <div className="py-8 text-center space-y-4">
                  <CheckCircle2 className="w-16 h-16 text-emerald-600 mx-auto animate-bounce" />
                  <h4 className="text-xl font-bold text-slate-900 font-academic">
                    Cảm ơn bạn đã hoàn thành khảo sát!
                  </h4>
                  <p className="text-xs text-slate-600 max-w-md mx-auto leading-relaxed">
                    Phản hồi của bạn đã được ghi nhận vào cơ sở dữ liệu nghiên cứu của nhóm{' '}
                    <span className="font-semibold text-slate-900">{activeSurveyToFill.teamName}</span>.
                  </p>

                  <div className="p-4 bg-emerald-50 border border-emerald-200 rounded-xl max-w-md mx-auto text-xs text-emerald-950 space-y-1">
                    <div className="font-semibold flex items-center justify-center gap-1.5">
                      <UserCheck className="w-4 h-4 text-emerald-700" />
                      <span>Mã xác nhận tham gia NCKH:</span>
                    </div>
                    <div className="text-base font-mono font-bold text-emerald-800 tracking-wider">
                      {certificateCode}
                    </div>
                    <p className="text-[11px] text-emerald-700">
                      Sinh viên có thể lưu mã này để làm minh chứng điểm rèn luyện nghiên cứu khoa học.
                    </p>
                  </div>

                  <div className="pt-4">
                    <button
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
                      Đề tài: {activeSurveyToFill.title}
                    </p>
                    <p>Nhóm nghiên cứu: {activeSurveyToFill.teamName} (GVHD: {activeSurveyToFill.facultyAdvisor})</p>
                    <p className="italic text-slate-500">
                      Mọi thông tin phản hồi đều được ẩn danh và chỉ sử dụng cho mục đích học thuật thuần túy.
                    </p>
                  </div>

                  {/* Survey Questions */}
                  <div className="space-y-6">
                    {activeSurveyToFill.questions.map((q, idx) => (
                      <div key={q.id} className="space-y-3 pb-4 border-b border-slate-100 last:border-0">
                        <label className="block text-xs font-semibold text-slate-900 leading-snug">
                          {idx + 1}. {q.title} {q.required && <span className="text-rose-500">*</span>}
                        </label>

                        {/* Single choice */}
                        {q.type === 'single' && q.options && (
                          <div className="space-y-2">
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

                        {/* Multiple choice */}
                        {q.type === 'multiple' && q.options && (
                          <div className="space-y-2">
                            {q.options.map((opt, oIdx) => {
                              const isChecked = (answers[q.id] || []).includes(opt);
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

                        {/* Likert Scale */}
                        {q.type === 'scale' && q.options && (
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

                        {/* Open Text */}
                        {q.type === 'text' && (
                          <textarea
                            rows={3}
                            value={answers[q.id] || ''}
                            onChange={(e) => handleOptionChange(q.id, e.target.value)}
                            placeholder="Nhập câu trả lời hoặc suy nghĩ của bạn..."
                            className="w-full text-xs p-3 border border-slate-300 rounded-lg text-slate-900 focus:outline-none focus:ring-1 focus:ring-indigo-900"
                          />
                        )}
                      </div>
                    ))}
                  </div>

                  {/* Submit Button */}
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
                      <Send className="w-3.5 h-3.5" />
                      <span>Nộp Phiếu Khảo Sát</span>
                    </button>
                  </div>
                </form>
              )}
            </div>
          </div>
        </div>
      )}

      {/* Create New Survey Modal */}
      {showCreateModal && (
        <div className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-slate-900/60 backdrop-blur-xs animate-in fade-in">
          <div className="bg-white rounded-2xl max-w-lg w-full max-h-[90vh] overflow-hidden shadow-2xl border border-slate-200 flex flex-col">
            <div className="px-6 py-4 border-b border-slate-200 flex items-center justify-between shrink-0">
              <div className="flex items-center gap-2 text-slate-900 font-bold text-base">
                <PlusCircle className="w-5 h-5 text-indigo-900" />
                <span>Đăng Bài Khảo Sát Cho Nhóm NCKH</span>
              </div>
              <button
                onClick={() => setShowCreateModal(false)}
                className="p-1 rounded-md text-slate-400 hover:text-slate-700 hover:bg-slate-100"
              >
                <X className="w-5 h-5" />
              </button>
            </div>

            <div className="p-6 overflow-y-auto">
              {createSuccess ? (
                <div className="py-8 text-center space-y-3">
                  <CheckCircle2 className="w-12 h-12 text-emerald-600 mx-auto animate-bounce" />
                  <h4 className="text-base font-bold text-slate-900">Đăng bài khảo sát thành công!</h4>
                  <p className="text-xs text-slate-600">
                    Bảng hỏi của nhóm bạn đã hiển thị công khai trên cổng NCKH để sinh viên toàn trường vào làm.
                  </p>
                </div>
              ) : (
                <form onSubmit={handleCreateSurveySubmit} className="space-y-4 text-xs">
                  <div>
                    <label className="block font-medium text-slate-700 mb-1">
                      Tên đề tài / Tiêu đề khảo sát *
                    </label>
                    <input
                      type="text"
                      required
                      value={newTitle}
                      onChange={(e) => setNewTitle(e.target.value)}
                      placeholder="VD: Khảo sát thói quen tự học và kỹ năng công nghệ của sinh viên"
                      className="w-full px-3 py-2 border border-slate-300 rounded-lg text-slate-900 focus:outline-none focus:ring-1 focus:ring-indigo-900"
                    />
                  </div>

                  <div className="grid grid-cols-2 gap-3">
                    <div>
                      <label className="block font-medium text-slate-700 mb-1">
                        Tên nhóm NCKH *
                      </label>
                      <input
                        type="text"
                        required
                        value={newTeamName}
                        onChange={(e) => setNewTeamName(e.target.value)}
                        placeholder="Nhóm NCKH Sư phạm 1"
                        className="w-full px-3 py-2 border border-slate-300 rounded-lg text-slate-900 focus:outline-none"
                      />
                    </div>
                    <div>
                      <label className="block font-medium text-slate-700 mb-1">
                        Chủ nhiệm đề tài
                      </label>
                      <input
                        type="text"
                        value={newStudentLeader}
                        onChange={(e) => setNewStudentLeader(e.target.value)}
                        placeholder="Nguyễn Văn A (K72)"
                        className="w-full px-3 py-2 border border-slate-300 rounded-lg text-slate-900 focus:outline-none"
                      />
                    </div>
                  </div>

                  <div className="grid grid-cols-2 gap-3">
                    <div>
                      <label className="block font-medium text-slate-700 mb-1">
                        Giảng viên hướng dẫn
                      </label>
                      <input
                        type="text"
                        value={newAdvisor}
                        onChange={(e) => setNewAdvisor(e.target.value)}
                        placeholder="TS. Phan Thị Hoài An"
                        className="w-full px-3 py-2 border border-slate-300 rounded-lg text-slate-900 focus:outline-none"
                      />
                    </div>
                    <div>
                      <label className="block font-medium text-slate-700 mb-1">
                        Lĩnh vực nghiên cứu
                      </label>
                      <select
                        value={newCategory}
                        onChange={(e) => setNewCategory(e.target.value)}
                        className="w-full px-3 py-2 border border-slate-300 rounded-lg text-slate-900 focus:outline-none"
                      >
                        <option value="Phương pháp dạy học">Phương pháp dạy học</option>
                        <option value="Công nghệ giáo dục">Công nghệ giáo dục & AI</option>
                        <option value="Tâm lý học đường">Tâm lý học đường</option>
                        <option value="Quản lý giáo dục">Quản lý & Đo lường</option>
                      </select>
                    </div>
                  </div>

                  <div className="grid grid-cols-2 gap-3">
                    <div>
                      <label className="block font-medium text-slate-700 mb-1">
                        Số lượng mẫu mong muốn
                      </label>
                      <input
                        type="number"
                        min="50"
                        max="1000"
                        value={newTargetResponses}
                        onChange={(e) => setNewTargetResponses(Number(e.target.value))}
                        className="w-full px-3 py-2 border border-slate-300 rounded-lg text-slate-900 focus:outline-none"
                      />
                    </div>
                    <div>
                      <label className="block font-medium text-slate-700 mb-1">
                        Hạn chót thu thập
                      </label>
                      <input
                        type="text"
                        value={newDeadline}
                        onChange={(e) => setNewDeadline(e.target.value)}
                        className="w-full px-3 py-2 border border-slate-300 rounded-lg text-slate-900 focus:outline-none"
                      />
                    </div>
                  </div>

                  <div>
                    <label className="block font-medium text-slate-700 mb-1">
                      Đối tượng khảo sát
                    </label>
                    <input
                      type="text"
                      value={newTargetAudience}
                      onChange={(e) => setNewTargetAudience(e.target.value)}
                      placeholder="Sinh viên năm 1 - 4 khoa Sư phạm, giáo viên thực tập..."
                      className="w-full px-3 py-2 border border-slate-300 rounded-lg text-slate-900 focus:outline-none"
                    />
                  </div>

                  <div>
                    <label className="block font-medium text-slate-700 mb-1">
                      Mục đích & Tóm tắt khảo sát *
                    </label>
                    <textarea
                      required
                      rows={3}
                      value={newDescription}
                      onChange={(e) => setNewDescription(e.target.value)}
                      placeholder="Mô tả mục tiêu nghiên cứu và ý nghĩa của việc thu thập dữ liệu..."
                      className="w-full px-3 py-2 border border-slate-300 rounded-lg text-slate-900 focus:outline-none"
                    />
                  </div>

                  <div className="pt-2 flex items-center justify-end gap-3 border-t border-slate-100">
                    <button
                      type="button"
                      onClick={() => setShowCreateModal(false)}
                      className="px-4 py-2 text-slate-600 hover:bg-slate-100 rounded-lg"
                    >
                      Hủy bỏ
                    </button>
                    <button
                      type="submit"
                      className="px-4 py-2 bg-indigo-950 hover:bg-indigo-900 text-white font-medium rounded-lg shadow-xs"
                    >
                      Đăng Khảo Sát Lên Hệ Thống
                    </button>
                  </div>
                </form>
              )}
            </div>
          </div>
        </div>
      )}
    </div>
  );
};
