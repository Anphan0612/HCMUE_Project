import React, { useState } from 'react';
import { 
  Newspaper, 
  Calendar, 
  Clock, 
  Pin, 
  Eye, 
  X, 
  ChevronRight, 
  AlertCircle,
  Bell,
  CheckCircle2
} from 'lucide-react';
import { NewsItem } from '../types';

interface NewsPageProps {
  news: NewsItem[];
}

export const NewsPage: React.FC<NewsPageProps> = ({ news }) => {
  const [selectedCategory, setSelectedCategory] = useState<string>('all');
  const [activeNewsModal, setActiveNewsModal] = useState<NewsItem | null>(null);

  const categories = [
    { id: 'all', label: 'Tất cả tin tức' },
    { id: 'Lịch thi & Cuộc thi', label: 'Lịch thi & Cuộc thi NCKH' },
    { id: 'Thông báo kết quả', label: 'Thông báo kết quả thi' },
    { id: 'Tập huấn NCKH', label: 'Tập huấn & Workshop' },
  ];

  const filteredNews = news.filter((item) => {
    if (selectedCategory === 'all') return true;
    return item.category === selectedCategory;
  });

  return (
    <div className="max-w-7xl mx-auto px-4 sm:px-6 lg:px-8 py-10 space-y-10">
      {/* Header Banner */}
      <div className="bg-white rounded-2xl border border-slate-200 p-8 shadow-xs flex flex-col md:flex-row items-start md:items-center justify-between gap-6">
        <div className="space-y-2">
          <div className="inline-flex items-center gap-2 text-xs font-semibold text-rose-800 uppercase tracking-wide">
            <Newspaper className="w-4 h-4" />
            <span>DÒNG SỰ KIỆN VÀ LỊCH TRÌNH HỌC THUẬT</span>
          </div>
          <h1 className="text-2xl sm:text-3xl font-bold text-slate-900 font-academic">
            Trang 7: Tin Tức & Thời Gian Tổ Chức Các Cuộc Thi
          </h1>
          <p className="text-sm text-slate-600 max-w-2xl leading-relaxed">
            Theo dõi liên tục các mốc thời gian nộp thuyết minh đề tài, hạn nộp báo cáo toàn văn, lịch phản biện hội đồng các bộ môn và thông báo kết quả xét chọn giải thưởng NCKH các cấp.
          </p>
        </div>

        {/* Milestone Tracker Pill */}
        <div className="p-4 bg-rose-50 border border-rose-200 rounded-xl text-xs text-rose-950 space-y-1 max-w-xs shrink-0">
          <div className="flex items-center gap-1.5 font-bold text-rose-900">
            <AlertCircle className="w-4 h-4 text-rose-600 shrink-0" />
            <span>Mốc Thời Gian Quan Trọng Sắp Tới:</span>
          </div>
          <p className="text-rose-800 font-medium">
            Hạn chót nộp toàn văn NCKH cấp Trường: <strong>20/05/2026</strong>
          </p>
          <p className="text-[11px] text-rose-600">
            (Mốc thời gian và địa điểm mẫu minh họa — không phải thông báo chính thức)
          </p>
        </div>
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

      {/* Important Competitions Roadmap / Schedule Card */}
      <div className="bg-slate-900 text-white rounded-2xl p-6 sm:p-8 space-y-6">
        <div className="flex items-center justify-between">
          <div className="space-y-1">
            <span className="text-xs text-amber-400 font-semibold uppercase tracking-wider">
              LỊCH TRÌNH TỔng THỂ CUỘC THI NCKH SINH VIÊN 2025 - 2026
            </span>
            <h2 className="text-lg sm:text-xl font-bold font-academic">
              Lộ Trình Các Vòng Thi Nghiên Cứu Khoa Học
            </h2>
          </div>
        </div>

        <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-4">
          <div className="p-4 bg-white/5 rounded-xl border border-white/10 space-y-2">
            <div className="text-amber-400 text-xs font-mono font-bold">GIAI ĐOẠN 1</div>
            <h4 className="text-sm font-semibold text-white">Đăng ký & Thuyết minh</h4>
            <p className="text-xs text-slate-300">
              Tháng 09 - Tháng 10/2025: Nộp Mẫu 01 thuyết minh đề cương đề tài nghiên cứu.
            </p>
            <div className="pt-2 text-emerald-400 text-[11px] flex items-center gap-1">
              <CheckCircle2 className="w-3.5 h-3.5" />
              <span>Đã hoàn thành</span>
            </div>
          </div>

          <div className="p-4 bg-white/5 rounded-xl border border-white/10 space-y-2">
            <div className="text-amber-400 text-xs font-mono font-bold">GIAI ĐOẠN 2</div>
            <h4 className="text-sm font-semibold text-white">Thu thập mẫu & Báo cáo</h4>
            <p className="text-xs text-slate-300">
              Tháng 01 - Tháng 03/2026: Triển khai khảo sát, nộp báo cáo tiến độ Mẫu 02.
            </p>
            <div className="pt-2 text-emerald-400 text-[11px] flex items-center gap-1">
              <CheckCircle2 className="w-3.5 h-3.5" />
              <span>Đã hoàn thành</span>
            </div>
          </div>

          <div className="p-4 bg-indigo-900/60 rounded-xl border border-amber-400/50 space-y-2 ring-1 ring-amber-400/30">
            <div className="text-amber-300 text-xs font-mono font-bold">GIAI ĐOẠN 3 (HIỆN TẠI)</div>
            <h4 className="text-sm font-semibold text-white">Bảo vệ & Nộp toàn văn</h4>
            <p className="text-xs text-slate-200">
              Tháng 04 - 20/05/2026: Hội đồng bảo vệ cấp Khoa và hoàn thiện báo cáo cấp Trường.
            </p>
            <div className="pt-2 text-amber-300 text-[11px] font-semibold flex items-center gap-1">
              <Clock className="w-3.5 h-3.5" />
              <span>Đang diễn ra</span>
            </div>
          </div>

          <div className="p-4 bg-white/5 rounded-xl border border-white/10 space-y-2">
            <div className="text-amber-400 text-xs font-mono font-bold">GIAI ĐOẠN 4</div>
            <h4 className="text-sm font-semibold text-white">Chung kết & Trao giải</h4>
            <p className="text-xs text-slate-300">
              Tháng 06/2026: Chung kết cấp Trường, chọn cử tham gia Giải Euréka & Giải Bộ GD&ĐT.
            </p>
            <div className="pt-2 text-slate-400 text-[11px] flex items-center gap-1">
              <Calendar className="w-3.5 h-3.5" />
              <span>Sắp diễn ra</span>
            </div>
          </div>
        </div>
      </div>

      {/* News Articles List */}
      <div className="grid grid-cols-1 md:grid-cols-2 gap-6">
        {filteredNews.map((item) => (
          <div
            key={item.id}
            className="bg-white rounded-2xl border border-slate-200 p-6 shadow-xs hover:shadow-md transition-all flex flex-col justify-between"
          >
            <div className="space-y-3">
              {/* Meta unboxed */}
              <div className="flex items-center justify-between text-xs text-slate-500">
                <div className="flex items-center gap-2">
                  {item.isPinned && (
                    <span className="flex items-center gap-1 text-amber-700 font-semibold">
                      <Pin className="w-3.5 h-3.5 text-amber-600 fill-amber-600" />
                      <span>Tin nổi bật</span>
                    </span>
                  )}
                  {item.isPinned && <span>·</span>}
                  <span className="font-semibold text-rose-800 bg-rose-50 px-2 py-0.5 rounded">
                    {item.category}
                  </span>
                </div>
                <span>{item.publishedDate}</span>
              </div>

              <h3 
                onClick={() => setActiveNewsModal(item)}
                className="text-base font-bold text-slate-900 hover:text-rose-900 transition-colors cursor-pointer leading-snug"
              >
                {item.title}
              </h3>

              <p className="text-xs text-slate-600 leading-relaxed line-clamp-3">
                {item.excerpt}
              </p>

              {item.deadline && (
                <div className="p-2.5 bg-amber-50 rounded-lg text-xs text-amber-900 flex items-center gap-2">
                  <Clock className="w-4 h-4 text-amber-600 shrink-0" />
                  <span>Hạn chót: <strong>{item.deadline}</strong></span>
                </div>
              )}
            </div>

            <div className="pt-5 mt-5 border-t border-slate-100 flex items-center justify-between">
              <span className="text-xs text-slate-400">Ban NCKH Khoa KHGD</span>
              <button
                onClick={() => setActiveNewsModal(item)}
                className="text-xs font-semibold text-rose-900 hover:text-rose-700 flex items-center gap-1"
              >
                <span>Xem chi tiết thông báo</span>
                <ChevronRight className="w-3.5 h-3.5" />
              </button>
            </div>
          </div>
        ))}
      </div>

      {/* News Article Modal */}
      {activeNewsModal && (
        <div className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-slate-900/60 backdrop-blur-xs animate-in fade-in">
          <div className="bg-white rounded-2xl max-w-2xl w-full max-h-[85vh] overflow-hidden shadow-2xl border border-slate-200 flex flex-col">
            <div className="px-6 py-4 border-b border-slate-200 flex items-center justify-between bg-slate-900 text-white shrink-0">
              <div className="truncate pr-4">
                <span className="text-xs text-rose-300 font-semibold">
                  {activeNewsModal.category} · Ngày đăng: {activeNewsModal.publishedDate}
                </span>
                <h3 className="text-sm font-semibold truncate text-white">
                  {activeNewsModal.title}
                </h3>
              </div>
              <button
                onClick={() => setActiveNewsModal(null)}
                className="p-1 rounded-md text-white/70 hover:text-white hover:bg-white/10"
              >
                <X className="w-5 h-5" />
              </button>
            </div>

            <div className="p-6 overflow-y-auto space-y-4 text-xs text-slate-700 leading-relaxed">
              <div className="font-semibold text-slate-900 text-sm leading-snug border-b border-slate-100 pb-3">
                {activeNewsModal.excerpt}
              </div>

              {activeNewsModal.deadline && (
                <div className="p-3 bg-amber-50 rounded-lg text-amber-900 border border-amber-200 font-medium">
                  Thời hạn tiếp nhận hồ sơ: {activeNewsModal.deadline}
                </div>
              )}

              <div className="whitespace-pre-line text-slate-700 text-xs sm:text-sm">
                {activeNewsModal.content}
              </div>

              <div className="pt-4 border-t border-slate-100 text-xs text-slate-500">
                Nội dung trên là dữ liệu mẫu minh họa thuộc dự án cá nhân thử nghiệm — không phải thông báo hoặc lịch thi chính thức của Trường/Khoa.
              </div>
            </div>

            <div className="px-6 py-3 border-t border-slate-200 bg-white flex justify-end shrink-0">
              <button
                onClick={() => setActiveNewsModal(null)}
                className="px-4 py-2 bg-slate-900 text-white rounded-lg text-xs font-semibold hover:bg-slate-800 transition-colors"
              >
                Đóng
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
};
