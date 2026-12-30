import React from 'react';
import { 
  Award, 
  BookOpen, 
  FileText, 
  ClipboardCheck, 
  Camera, 
  Newspaper, 
  PhoneCall, 
  ArrowRight, 
  Users, 
  Sparkles, 
  Building2, 
  ExternalLink,
  Target,
  GraduationCap
} from 'lucide-react';
import { PageType, ResearchActivity, AcademicDocument, CommendationAward, NewsItem } from '../types';
import { FACULTY_INFO, ASSET_IMAGES } from '../data/initialData';

interface HomePageProps {
  onNavigate: (page: PageType) => void;
  activities: ResearchActivity[];
  documents: AcademicDocument[];
  awards: CommendationAward[];
  news: NewsItem[];
}

export const HomePage: React.FC<HomePageProps> = ({
  onNavigate,
  activities,
  documents,
  awards,
  news,
}) => {
  return (
    <div className="space-y-16 pb-16">
      {/* Hero Section */}
      <section className="relative bg-gradient-to-br from-indigo-950 via-slate-900 to-indigo-900 text-white overflow-hidden">
        {/* Subtle background overlay */}
        <div className="absolute inset-0 opacity-20 mix-blend-overlay" aria-hidden="true">
          <img
            src={ASSET_IMAGES.hero}
            alt=""
            decoding="async"
            className="w-full h-full object-cover"
            referrerPolicy="no-referrer"
          />
        </div>
        
        <div className="relative max-w-7xl mx-auto px-4 sm:px-6 lg:px-8 py-16 lg:py-24">
          <div className="grid grid-cols-1 lg:grid-cols-12 gap-12 items-center">
            {/* Left Column: Hero Text */}
            <div className="lg:col-span-7 space-y-6">
              <div className="inline-flex items-center gap-2 px-3 py-1 bg-white/10 backdrop-blur-xs rounded-md text-amber-300 text-xs font-medium tracking-wide">
                <Sparkles className="w-3.5 h-3.5" aria-hidden="true" />
                <span>Dự Án Cá Nhân Thử Nghiệm · Không Phải Website Chính Thức</span>
              </div>

              <h1 className="text-3xl sm:text-4xl lg:text-5xl font-bold tracking-tight text-white leading-tight font-academic text-balance">
                Khoa Khoa Học Giáo Dục
              </h1>

              <p className="text-lg text-slate-300 font-light leading-relaxed max-w-2xl">
                Cái nôi nghiên cứu khoa học sư phạm, đào tạo chuyên gia giáo dục học, tâm lý học đường, công nghệ giáo dục và quản lý giáo dục hàng đầu.
              </p>

              {/* Action buttons */}
              <div className="pt-2 flex flex-wrap items-center gap-3">
                <button
                  type="button"
                  onClick={() => onNavigate('surveys')}
                  className="px-5 py-2.5 bg-amber-500 hover:bg-amber-400 text-slate-950 font-semibold text-sm rounded-lg transition-all shadow-md flex items-center gap-2"
                >
                  <ClipboardCheck className="w-4 h-4" aria-hidden="true" />
                  <span>Tham Gia Làm Khảo Sát</span>
                </button>
                <button
                  type="button"
                  onClick={() => onNavigate('library')}
                  className="px-5 py-2.5 bg-white/15 hover:bg-white/20 text-white font-medium text-sm rounded-lg backdrop-blur-xs transition-all flex items-center gap-2 border border-white/20"
                >
                  <BookOpen className="w-4 h-4" aria-hidden="true" />
                  <span>Tra Cứu Đề Tài Nghiệm Thu</span>
                </button>
                <button
                  type="button"
                  onClick={() => onNavigate('documents')}
                  className="px-4 py-2.5 text-slate-300 hover:text-white text-sm font-medium transition-colors flex items-center gap-1.5"
                >
                  <FileText className="w-4 h-4" aria-hidden="true" />
                  <span>Tải Biểu Mẫu NCKH</span>
                </button>
              </div>

              {/* Quantitative Institutional Proof */}
              <div className="pt-8 border-t border-white/15 grid grid-cols-2 sm:grid-cols-4 gap-6">
                <div>
                  <div className="text-2xl sm:text-3xl font-bold text-white font-mono tabular-nums">
                    {FACULTY_INFO.stats.publishedTheses}+
                  </div>
                  <div className="text-xs text-slate-400 mt-0.5">Đề tài đã nghiệm thu</div>
                </div>
                <div>
                  <div className="text-2xl sm:text-3xl font-bold text-amber-400 font-mono tabular-nums">
                    {FACULTY_INFO.stats.awardsThisYear}
                  </div>
                  <div className="text-xs text-slate-400 mt-0.5">Giải thưởng NCKH năm nay</div>
                </div>
                <div>
                  <div className="text-2xl sm:text-3xl font-bold text-white font-mono tabular-nums">
                    {FACULTY_INFO.stats.activeSurveys}
                  </div>
                  <div className="text-xs text-slate-400 mt-0.5">Khảo sát đang thu thập</div>
                </div>
                <div>
                  <div className="text-2xl sm:text-3xl font-bold text-white font-mono tabular-nums">
                    {FACULTY_INFO.stats.facultyStudents}+
                  </div>
                  <div className="text-xs text-slate-400 mt-0.5">Sinh viên (mẫu)</div>
                </div>
              </div>
              <p className="text-xs text-slate-400">
                * Số liệu và danh mục hiển thị trên trang công khai là dữ liệu mẫu minh họa.
              </p>
            </div>

            {/* Right Column: Hero Visual Showcase */}
            <div className="lg:col-span-5">
              <div className="relative rounded-2xl overflow-hidden border border-white/20 shadow-2xl bg-slate-800">
                <img
                  src={ASSET_IMAGES.hero}
                  alt="Không gian học thuật minh họa"
                  fetchPriority="high"
                  decoding="async"
                  className="w-full h-80 object-cover"
                  referrerPolicy="no-referrer"
                />
                <div className="p-5 bg-slate-900/90 backdrop-blur-sm border-t border-white/10 space-y-2">
                  <div className="flex items-center justify-between text-xs text-amber-400 font-semibold">
                    <span>SỰ KIỆN MẪU MINH HỌA</span>
                    <span>DỮ LIỆU DEMO</span>
                  </div>
                  <p className="text-sm text-slate-200 font-medium">
                    "Đổi mới sáng tạo trong phương pháp dạy học và ứng dụng AI sư phạm"
                  </p>
                  <p className="text-xs text-slate-400">
                    Ví dụ hiển thị giao diện trang chủ cổng thông tin NCKH thử nghiệm
                  </p>
                </div>
              </div>
            </div>
          </div>
        </div>
      </section>

      {/* 8 Functional Gateways Grid */}
      <section className="max-w-7xl mx-auto px-4 sm:px-6 lg:px-8">
        <div className="text-center max-w-3xl mx-auto space-y-3 mb-10">
          <h2 className="text-2xl sm:text-3xl font-bold text-slate-900 font-academic">
            Các Chức Năng Cốt Lõi Cổng NCKH
          </h2>
          <p className="text-sm text-slate-600">
            Hệ sinh thái học thuật trực tuyến phục vụ giảng viên, cố vấn nghiên cứu và toàn thể sinh viên Khoa Khoa học Giáo dục.
          </p>
        </div>

        <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-5">
          {/* Card 1: Giới thiệu Khoa */}
          <button
            type="button"
            onClick={() => onNavigate('home')}
            className="group w-full text-left p-5 bg-white rounded-xl border border-slate-200 hover:border-indigo-300 hover:shadow-md transition-all cursor-pointer flex flex-col justify-between"
          >
            <div className="space-y-3">
              <div className="w-10 h-10 rounded-lg bg-indigo-50 text-indigo-900 flex items-center justify-center group-hover:bg-indigo-900 group-hover:text-white transition-colors">
                <Building2 className="w-5 h-5" aria-hidden="true" />
              </div>
              <h3 className="font-semibold text-slate-900 text-base group-hover:text-indigo-900 transition-colors">
                Trang 1: Giới thiệu Khoa KHGD
              </h3>
              <p className="text-xs text-slate-600 leading-relaxed">
                Tầm nhìn, sứ mệnh, cơ cấu tổ chức mẫu và 4 bộ môn chuyên ngành minh họa.
              </p>
            </div>
            <div className="mt-4 pt-3 border-t border-slate-100 w-full flex items-center justify-between text-xs text-indigo-900 font-medium">
              <span>Xem thông tin mẫu</span>
              <ArrowRight className="w-3.5 h-3.5 transition-transform group-hover:translate-x-1" aria-hidden="true" />
            </div>
          </button>

          {/* Card 2: Hoạt động NCKH */}
          <button
            type="button"
            onClick={() => onNavigate('activities')}
            className="group w-full text-left p-5 bg-white rounded-xl border border-slate-200 hover:border-indigo-300 hover:shadow-md transition-all cursor-pointer flex flex-col justify-between"
          >
            <div className="space-y-3">
              <div className="w-10 h-10 rounded-lg bg-emerald-50 text-emerald-800 flex items-center justify-center group-hover:bg-emerald-800 group-hover:text-white transition-colors">
                <Camera className="w-5 h-5" aria-hidden="true" />
              </div>
              <h3 className="font-semibold text-slate-900 text-base group-hover:text-emerald-800 transition-colors">
                Trang 2: Hoạt động NCKH
              </h3>
              <p className="text-xs text-slate-600 leading-relaxed">
                Hình ảnh lễ bảo vệ đề tài, workshop nghiên cứu định lượng, tải ảnh giải thưởng và khoảnh khắc SV.
              </p>
            </div>
            <div className="mt-4 pt-3 border-t border-slate-100 w-full flex items-center justify-between text-xs text-emerald-800 font-medium">
              <span>Xem hoạt động &amp; tải ảnh</span>
              <ArrowRight className="w-3.5 h-3.5 transition-transform group-hover:translate-x-1" aria-hidden="true" />
            </div>
          </button>

          {/* Card 3: Khảo sát NCKH */}
          <button
            type="button"
            onClick={() => onNavigate('surveys')}
            className="group w-full text-left p-5 bg-white rounded-xl border border-slate-200 hover:border-indigo-300 hover:shadow-md transition-all cursor-pointer flex flex-col justify-between"
          >
            <div className="space-y-3">
              <div className="w-10 h-10 rounded-lg bg-amber-50 text-amber-800 flex items-center justify-center group-hover:bg-amber-800 group-hover:text-white transition-colors">
                <ClipboardCheck className="w-5 h-5" aria-hidden="true" />
              </div>
              <h3 className="font-semibold text-slate-900 text-base group-hover:text-amber-800 transition-colors">
                Trang 3: Khảo sát NCKH
              </h3>
              <p className="text-xs text-slate-600 leading-relaxed">
                Danh sách khảo sát công khai; tham gia hoặc đăng khảo sát yêu cầu đăng nhập OTP.
              </p>
            </div>
            <div className="mt-4 pt-3 border-t border-slate-100 w-full flex items-center justify-between text-xs text-amber-800 font-medium">
              <span>Xem &amp; đăng khảo sát</span>
              <ArrowRight className="w-3.5 h-3.5 transition-transform group-hover:translate-x-1" aria-hidden="true" />
            </div>
          </button>

          {/* Card 4: Văn bản & Biểu mẫu */}
          <button
            type="button"
            onClick={() => onNavigate('documents')}
            className="group w-full text-left p-5 bg-white rounded-xl border border-slate-200 hover:border-indigo-300 hover:shadow-md transition-all cursor-pointer flex flex-col justify-between"
          >
            <div className="space-y-3">
              <div className="w-10 h-10 rounded-lg bg-blue-50 text-blue-900 flex items-center justify-center group-hover:bg-blue-900 group-hover:text-white transition-colors">
                <FileText className="w-5 h-5" aria-hidden="true" />
              </div>
              <h3 className="font-semibold text-slate-900 text-base group-hover:text-blue-900 transition-colors">
                Trang 4: Văn bản &amp; Biểu mẫu
              </h3>
              <p className="text-xs text-slate-600 leading-relaxed">
                Thông báo mẫu, quy chế minh họa, Mẫu 01 thuyết minh, Mẫu 02 báo cáo tiến độ, chuẩn APA.
              </p>
            </div>
            <div className="mt-4 pt-3 border-t border-slate-100 w-full flex items-center justify-between text-xs text-blue-900 font-medium">
              <span>Tra cứu &amp; Tải mẫu</span>
              <ArrowRight className="w-3.5 h-3.5 transition-transform group-hover:translate-x-1" aria-hidden="true" />
            </div>
          </button>

          {/* Card 5: Tuyên dương */}
          <button
            type="button"
            onClick={() => onNavigate('commendations')}
            className="group w-full text-left p-5 bg-white rounded-xl border border-slate-200 hover:border-indigo-300 hover:shadow-md transition-all cursor-pointer flex flex-col justify-between"
          >
            <div className="space-y-3">
              <div className="w-10 h-10 rounded-lg bg-yellow-50 text-yellow-800 flex items-center justify-center group-hover:bg-yellow-800 group-hover:text-white transition-colors">
                <Award className="w-5 h-5" aria-hidden="true" />
              </div>
              <h3 className="font-semibold text-slate-900 text-base group-hover:text-yellow-800 transition-colors">
                Trang 5: Tuyên dương Thành tích
              </h3>
              <p className="text-xs text-slate-600 leading-relaxed">
                Bảng vàng mẫu minh họa các giải thưởng NCKH sinh viên theo từng năm học.
              </p>
            </div>
            <div className="mt-4 pt-3 border-t border-slate-100 w-full flex items-center justify-between text-xs text-yellow-800 font-medium">
              <span>Xem bảng vàng mẫu</span>
              <ArrowRight className="w-3.5 h-3.5 transition-transform group-hover:translate-x-1" aria-hidden="true" />
            </div>
          </button>

          {/* Card 6: Thư viện NCKH & Số */}
          <button
            type="button"
            onClick={() => onNavigate('library')}
            className="group w-full text-left p-5 bg-white rounded-xl border border-slate-200 hover:border-indigo-300 hover:shadow-md transition-all cursor-pointer flex flex-col justify-between"
          >
            <div className="space-y-3">
              <div className="w-10 h-10 rounded-lg bg-purple-50 text-purple-900 flex items-center justify-center group-hover:bg-purple-900 group-hover:text-white transition-colors">
                <BookOpen className="w-5 h-5" aria-hidden="true" />
              </div>
              <h3 className="font-semibold text-slate-900 text-base group-hover:text-purple-900 transition-colors">
                Trang 6: Thư viện NCKH &amp; Tài nguyên mở
              </h3>
              <p className="text-xs text-slate-600 leading-relaxed">
                Kho đề tài mẫu xem abstract và liên kết tới các kho học thuật mở (ERIC, DOAJ, NASATI).
              </p>
            </div>
            <div className="mt-4 pt-3 border-t border-slate-100 w-full flex items-center justify-between text-xs text-purple-900 font-medium">
              <span>Đọc đề tài mẫu</span>
              <ArrowRight className="w-3.5 h-3.5 transition-transform group-hover:translate-x-1" aria-hidden="true" />
            </div>
          </button>

          {/* Card 7: Tin tức & Cuộc thi */}
          <button
            type="button"
            onClick={() => onNavigate('news')}
            className="group w-full text-left p-5 bg-white rounded-xl border border-slate-200 hover:border-indigo-300 hover:shadow-md transition-all cursor-pointer flex flex-col justify-between"
          >
            <div className="space-y-3">
              <div className="w-10 h-10 rounded-lg bg-rose-50 text-rose-900 flex items-center justify-center group-hover:bg-rose-900 group-hover:text-white transition-colors">
                <Newspaper className="w-5 h-5" aria-hidden="true" />
              </div>
              <h3 className="font-semibold text-slate-900 text-base group-hover:text-rose-900 transition-colors">
                Trang 7: Tin tức &amp; Lịch mẫu
              </h3>
              <p className="text-xs text-slate-600 leading-relaxed">
                Ví dụ hiển thị tin tức, thông báo lịch trình và kết quả sơ loại NCKH.
              </p>
            </div>
            <div className="mt-4 pt-3 border-t border-slate-100 w-full flex items-center justify-between text-xs text-rose-900 font-medium">
              <span>Xem tin tức mẫu</span>
              <ArrowRight className="w-3.5 h-3.5 transition-transform group-hover:translate-x-1" aria-hidden="true" />
            </div>
          </button>

          {/* Card 8: Liên hệ */}
          <button
            type="button"
            onClick={() => onNavigate('contact')}
            className="group w-full text-left p-5 bg-white rounded-xl border border-slate-200 hover:border-indigo-300 hover:shadow-md transition-all cursor-pointer flex flex-col justify-between"
          >
            <div className="space-y-3">
              <div className="w-10 h-10 rounded-lg bg-teal-50 text-teal-900 flex items-center justify-center group-hover:bg-teal-900 group-hover:text-white transition-colors">
                <PhoneCall className="w-5 h-5" aria-hidden="true" />
              </div>
              <h3 className="font-semibold text-slate-900 text-base group-hover:text-teal-900 transition-colors">
                Trang 8: Liên hệ &amp; Hỏi đáp mẫu
              </h3>
              <p className="text-xs text-slate-600 leading-relaxed">
                Trang liên hệ thử nghiệm, form gửi thắc mắc mô phỏng và câu hỏi thường gặp.
              </p>
            </div>
            <div className="mt-4 pt-3 border-t border-slate-100 w-full flex items-center justify-between text-xs text-teal-900 font-medium">
              <span>Xem trang liên hệ mẫu</span>
              <ArrowRight className="w-3.5 h-3.5 transition-transform group-hover:translate-x-1" aria-hidden="true" />
            </div>
          </button>
        </div>
      </section>

      {/* About Faculty of Educational Sciences (Giới thiệu về Khoa KHGD) */}
      <section className="max-w-7xl mx-auto px-4 sm:px-6 lg:px-8">
        <div className="bg-white rounded-2xl border border-slate-200 p-8 lg:p-12 shadow-xs">
          <div className="grid grid-cols-1 lg:grid-cols-12 gap-10 items-center">
            <div className="lg:col-span-6 space-y-5">
              <div className="text-xs font-semibold text-indigo-900 tracking-wider uppercase">
                GIỚI THIỆU TỔNG QUAN (DỮ LIỆU MẪU MINH HỌA)
              </div>
              <h2 className="text-2xl sm:text-3xl font-bold text-slate-900 font-academic leading-snug">
                Khoa Khoa Học Giáo Dục - Tiên Phong Sáng Tạo & Đổi Mới Sư Phạm
              </h2>
              <p className="text-sm text-slate-600 leading-relaxed">
                Thành lập từ năm {FACULTY_INFO.established}, Khoa Khoa học Giáo dục là một trong những đơn vị đào tạo và nghiên cứu nòng cốt của Trường. Khoa đảm nhiệm trọng trách nghiên cứu các vấn đề lý luận và thực tiễn của nền giáo dục hiện đại, phát triển chương trình và sách giáo khoa, ứng dụng công nghệ giáo dục số và chăm sóc sức khỏe tâm thần học đường.
              </p>
              
              <div className="grid grid-cols-1 sm:grid-cols-2 gap-4 pt-2">
                <div className="p-4 bg-stone-50 rounded-lg border border-slate-100">
                  <div className="flex items-center gap-2 text-indigo-950 font-semibold text-sm mb-1">
                    <Target className="w-4 h-4 text-amber-600" />
                    <span>Sứ Mệnh</span>
                  </div>
                  <p className="text-xs text-slate-600 leading-relaxed">
                    Đào tạo cử nhân, thạc sĩ, tiến sĩ có tư duy khoa học độc lập, đạo đức nghề nghiệp và năng lực đổi mới sáng tạo trong bối cảnh toàn cầu hóa.
                  </p>
                </div>

                <div className="p-4 bg-stone-50 rounded-lg border border-slate-100">
                  <div className="flex items-center gap-2 text-indigo-950 font-semibold text-sm mb-1">
                    <GraduationCap className="w-4 h-4 text-amber-600" />
                    <span>Tầm Nhìn 2030</span>
                  </div>
                  <p className="text-xs text-slate-600 leading-relaxed">
                    Minh họa tầm nhìn trung tâm nghiên cứu khoa học giáo dục và sư phạm ứng dụng theo định hướng chất lượng khu vực.
                  </p>
                </div>
              </div>

              {/* Leadership */}
              <div className="pt-2 text-xs text-slate-700 space-y-1">
                <div><span className="font-semibold text-slate-900">Trưởng khoa:</span> {FACULTY_INFO.dean}</div>
                <div><span className="font-semibold text-slate-900">Phó Trưởng khoa phụ trách NCKH:</span> {FACULTY_INFO.viceDeanResearch}</div>
              </div>
            </div>

            {/* Right: 4 Academic Departments */}
            <div className="lg:col-span-6 space-y-4">
              <h3 className="text-base font-bold text-slate-900">
                Các Bộ Môn Chuyên Môn Trực Thuộc
              </h3>
              <div className="space-y-3">
                {FACULTY_INFO.departments.map((dept, idx) => (
                  <div 
                    key={idx}
                    className="p-4 bg-slate-50 hover:bg-indigo-50/50 rounded-xl border border-slate-200/80 transition-colors"
                  >
                    <div className="flex items-start justify-between gap-2">
                      <h4 className="text-sm font-semibold text-indigo-950">
                        {dept.name}
                      </h4>
                      <span className="text-xs text-slate-500 whitespace-nowrap">
                        Trưởng BM: {dept.head}
                      </span>
                    </div>
                    <p className="text-xs text-slate-600 mt-1 leading-relaxed">
                      {dept.desc}
                    </p>
                  </div>
                ))}
              </div>
            </div>
          </div>
        </div>
      </section>

      {/* Featured Research Highlights (Tiêu điểm hoạt động & Giải thưởng) */}
      <section className="max-w-7xl mx-auto px-4 sm:px-6 lg:px-8">
        <div className="flex flex-col sm:flex-row sm:items-end justify-between gap-4 mb-8">
          <div>
            <div className="text-xs font-semibold text-indigo-900 uppercase tracking-wide">
              HỌC THUẬT TIÊU ĐIỂM
            </div>
            <h2 className="text-2xl font-bold text-slate-900 font-academic mt-1">
              Hoạt Động NCKH Sinh Viên Mới Nhất
            </h2>
          </div>
          <button
            onClick={() => onNavigate('activities')}
            className="text-xs font-semibold text-indigo-900 hover:text-indigo-700 flex items-center gap-1 group self-start sm:self-auto"
          >
            <span>Xem tất cả hoạt động</span>
            <ArrowRight className="w-4 h-4 transition-transform group-hover:translate-x-1" />
          </button>
        </div>

        <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-3 gap-6">
          {activities.slice(0, 3).map((act) => (
            <div 
              key={act.id}
              className="bg-white rounded-xl border border-slate-200 overflow-hidden hover:shadow-md transition-all flex flex-col justify-between"
            >
              <div>
                <div className="relative h-48 bg-slate-100 overflow-hidden">
                  <img
                    src={act.image}
                    alt={act.title}
                    loading="lazy"
                    decoding="async"
                    className="w-full h-full object-cover transition-transform duration-300 hover:scale-105"
                    referrerPolicy="no-referrer"
                  />
                  <div className="absolute top-3 left-3 bg-slate-900/80 text-white text-xs px-2.5 py-1 rounded backdrop-blur-xs font-medium">
                    {act.category}
                  </div>
                </div>
                <div className="p-5 space-y-2">
                  <div className="text-xs text-slate-500 flex items-center gap-2">
                    <span>{act.date}</span>
                    <span>·</span>
                    <span>{act.location}</span>
                  </div>
                  <h3 className="font-semibold text-slate-900 text-sm line-clamp-2 leading-snug">
                    {act.title}
                  </h3>
                  <p className="text-xs text-slate-600 line-clamp-3 leading-relaxed">
                    {act.summary}
                  </p>
                </div>
              </div>
              <div className="p-5 pt-0">
                <button
                  onClick={() => onNavigate('activities')}
                  className="w-full py-2 bg-slate-50 hover:bg-indigo-50 text-indigo-950 font-medium text-xs rounded-lg transition-colors border border-slate-200 text-center"
                >
                  Xem chi tiết & Album ảnh
                </button>
              </div>
            </div>
          ))}
        </div>
      </section>

      {/* Quick Survey Callout (Kêu gọi làm khảo sát) */}
      <section className="max-w-7xl mx-auto px-4 sm:px-6 lg:px-8">
        <div className="bg-gradient-to-r from-amber-500/15 via-orange-500/10 to-amber-500/5 rounded-2xl border border-amber-200 p-8 lg:p-10 flex flex-col md:flex-row items-center justify-between gap-6">
          <div className="space-y-2 max-w-2xl">
            <div className="flex items-center gap-2 text-amber-800 font-semibold text-xs tracking-wide uppercase">
              <ClipboardCheck className="w-4 h-4" />
              <span>Hỗ trợ các nhóm nghiên cứu sinh viên</span>
            </div>
            <h3 className="text-xl sm:text-2xl font-bold text-slate-900 font-academic">
              Đóng góp dữ liệu khảo sát cho các đề tài NCKH năm học 2025 - 2026
            </h3>
            <p className="text-sm text-slate-700 leading-relaxed">
              Mỗi câu trả lời của bạn là nguồn dữ liệu quý giá giúp các nhóm nghiên cứu hoàn thành mẫu khảo sát định lượng, nâng cao chất lượng công trình khoa học sư phạm.
            </p>
          </div>
          <button
            onClick={() => onNavigate('surveys')}
            className="px-6 py-3 bg-indigo-950 hover:bg-indigo-900 text-white font-medium text-sm rounded-xl shadow-md transition-colors whitespace-nowrap shrink-0 flex items-center gap-2"
          >
            <span>Vào Danh Sách Khảo Sát</span>
            <ArrowRight className="w-4 h-4" />
          </button>
        </div>
      </section>

      {/* Important Notices & Documents (Văn bản mới nhất) */}
      <section className="max-w-7xl mx-auto px-4 sm:px-6 lg:px-8">
        <div className="grid grid-cols-1 lg:grid-cols-2 gap-8">
          {/* Documents Box */}
          <div className="bg-white rounded-xl border border-slate-200 p-6 shadow-xs flex flex-col justify-between">
            <div className="space-y-4">
              <div className="flex items-center justify-between border-b border-slate-100 pb-3">
                <div className="flex items-center gap-2 font-bold text-slate-900 text-base">
                  <FileText className="w-5 h-5 text-indigo-900" />
                  <span>Văn Bản & Biểu Mẫu Mới Ban Hành</span>
                </div>
                <button
                  onClick={() => onNavigate('documents')}
                  className="text-xs text-indigo-900 font-semibold hover:underline"
                >
                  Xem tất cả
                </button>
              </div>

              <div className="space-y-3">
                {documents.slice(0, 3).map((doc) => (
                  <button
                    type="button"
                    key={doc.id}
                    onClick={() => onNavigate('documents')}
                    className="w-full text-left p-3 rounded-lg hover:bg-slate-50 transition-colors cursor-pointer border border-slate-100 flex items-start justify-between gap-3"
                  >
                    <div>
                      <div className="text-xs text-indigo-800 font-medium mb-0.5">
                        {doc.code} · {doc.issuer}
                      </div>
                      <h4 className="text-sm font-medium text-slate-900 line-clamp-1 hover:text-indigo-900">
                        {doc.title}
                      </h4>
                      <div className="text-xs text-slate-500 mt-1">
                        Ngày ban hành: {doc.issuedDate} · {doc.downloadCount} lượt tải
                      </div>
                    </div>
                    <span className="text-xs uppercase font-mono px-2 py-0.5 bg-slate-100 text-slate-700 rounded shrink-0">
                      {doc.fileType}
                    </span>
                  </button>
                ))}
              </div>
            </div>

            <div className="pt-4 border-t border-slate-100 text-center">
              <button
                onClick={() => onNavigate('documents')}
                className="text-xs font-medium text-indigo-950 hover:text-indigo-800 flex items-center justify-center gap-1 mx-auto"
              >
                <span>Tải Mẫu 01 thuyết minh & Mẫu 02 báo cáo tiến độ</span>
                <ArrowRight className="w-3.5 h-3.5" />
              </button>
            </div>
          </div>

          {/* News Box */}
          <div className="bg-white rounded-xl border border-slate-200 p-6 shadow-xs flex flex-col justify-between">
            <div className="space-y-4">
              <div className="flex items-center justify-between border-b border-slate-100 pb-3">
                <div className="flex items-center gap-2 font-bold text-slate-900 text-base">
                  <Newspaper className="w-5 h-5 text-amber-600" />
                  <span>Tin Tức & Lịch Thi Nghiên Cứu</span>
                </div>
                <button
                  onClick={() => onNavigate('news')}
                  className="text-xs text-indigo-900 font-semibold hover:underline"
                >
                  Xem tất cả
                </button>
              </div>

              <div className="space-y-3">
                {news.slice(0, 3).map((item) => (
                  <button
                    type="button"
                    key={item.id}
                    onClick={() => onNavigate('news')}
                    className="w-full text-left p-3 rounded-lg hover:bg-slate-50 transition-colors cursor-pointer border border-slate-100 flex items-start justify-between gap-3"
                  >
                    <div>
                      <div className="text-xs text-rose-700 font-medium mb-0.5">
                        {item.category} · {item.publishedDate}
                      </div>
                      <h4 className="text-sm font-medium text-slate-900 line-clamp-1 hover:text-indigo-900">
                        {item.title}
                      </h4>
                      <p className="text-xs text-slate-600 line-clamp-1 mt-1">
                        {item.excerpt}
                      </p>
                    </div>
                    {item.deadline && (
                      <span className="text-xs text-amber-700 bg-amber-50 px-2 py-0.5 rounded shrink-0 font-medium">
                        Hạn: {item.deadline}
                      </span>
                    )}
                  </button>
                ))}
              </div>
            </div>

            <div className="pt-4 border-t border-slate-100 text-center">
              <button
                onClick={() => onNavigate('news')}
                className="text-xs font-medium text-indigo-950 hover:text-indigo-800 flex items-center justify-center gap-1 mx-auto"
              >
                <span>Xem lịch các cuộc thi & Kết quả xét chọn</span>
                <ArrowRight className="w-3.5 h-3.5" />
              </button>
            </div>
          </div>
        </div>
      </section>
    </div>
  );
};
