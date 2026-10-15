import React, { useState, useMemo } from 'react';
import { Search, X, FileText, BookOpen, ClipboardCheck, Newspaper, ArrowRight, Camera } from 'lucide-react';
import { PageType, ResearchThesis, AcademicDocument, ResearchSurvey, NewsItem, ResearchActivity } from '../types';

interface QuickSearchModalProps {
  isOpen: boolean;
  onClose: () => void;
  onNavigate: (page: PageType) => void;
  theses: ResearchThesis[];
  documents: AcademicDocument[];
  surveys: ResearchSurvey[];
  news: NewsItem[];
  activities: ResearchActivity[];
}

export const QuickSearchModal: React.FC<QuickSearchModalProps> = ({
  isOpen,
  onClose,
  onNavigate,
  theses,
  documents,
  surveys,
  news,
  activities,
}) => {
  const [query, setQuery] = useState('');

  const searchResults = useMemo(() => {
    if (!query.trim()) return [];

    const q = query.toLowerCase();
    const results: Array<{
      id: string;
      title: string;
      category: string;
      page: PageType;
      typeLabel: string;
      icon: React.ReactNode;
      meta: string;
    }> = [];

    // Theses
    theses.forEach((t) => {
      if (
        t.title.toLowerCase().includes(q) ||
        t.abstract.toLowerCase().includes(q) ||
        t.keywords.some((k) => k.toLowerCase().includes(q)) ||
        t.authors.some((a) => a.toLowerCase().includes(q))
      ) {
        results.push({
          id: t.id,
          title: t.title,
          category: t.category,
          page: 'library',
          typeLabel: 'Đề tài NCKH',
          icon: <BookOpen className="w-4 h-4 text-indigo-600" />,
          meta: `Năm ${t.year} · Tác giả: ${t.authors.join(', ')}`,
        });
      }
    });

    // Documents
    documents.forEach((d) => {
      if (
        d.title.toLowerCase().includes(q) ||
        d.code.toLowerCase().includes(q) ||
        d.excerpt.toLowerCase().includes(q)
      ) {
        results.push({
          id: d.id,
          title: d.title,
          category: d.category,
          page: 'documents',
          typeLabel: 'Văn bản / Mẫu',
          icon: <FileText className="w-4 h-4 text-emerald-600" />,
          meta: `${d.code} · ${d.issuer} · Ban hành ${d.issuedDate}`,
        });
      }
    });

    // Surveys
    surveys.forEach((s) => {
      if (
        s.title.toLowerCase().includes(q) ||
        s.teamName.toLowerCase().includes(q) ||
        s.description.toLowerCase().includes(q)
      ) {
        results.push({
          id: s.id,
          title: s.title,
          category: s.category,
          page: 'surveys',
          typeLabel: 'Khảo sát',
          icon: <ClipboardCheck className="w-4 h-4 text-amber-600" />,
          meta: `Nhóm: ${s.teamName} · Đã thu thập ${s.currentResponses}/${s.targetResponses} mẫu`,
        });
      }
    });

    // News
    news.forEach((n) => {
      if (
        n.title.toLowerCase().includes(q) ||
        n.excerpt.toLowerCase().includes(q) ||
        n.content.toLowerCase().includes(q)
      ) {
        results.push({
          id: n.id,
          title: n.title,
          category: n.category,
          page: 'news',
          typeLabel: 'Tin tức',
          icon: <Newspaper className="w-4 h-4 text-rose-600" />,
          meta: `Ngày đăng: ${n.publishedDate}`,
        });
      }
    });

    // Activities
    activities.forEach((a) => {
      if (
        a.title.toLowerCase().includes(q) ||
        a.summary.toLowerCase().includes(q)
      ) {
        results.push({
          id: a.id,
          title: a.title,
          category: a.category,
          page: 'activities',
          typeLabel: 'Hoạt động',
          icon: <Camera className="w-4 h-4 text-cyan-600" />,
          meta: `${a.date} · ${a.location}`,
        });
      }
    });

    return results.slice(0, 8);
  }, [query, theses, documents, surveys, news, activities]);

  if (!isOpen) return null;

  return (
    <div className="fixed inset-0 z-50 flex items-start justify-center pt-20 px-4 bg-slate-900/60 backdrop-blur-xs animate-in fade-in">
      <div className="bg-white w-full max-w-2xl rounded-xl shadow-2xl border border-slate-200 overflow-hidden">
        {/* Search Input Bar */}
        <div className="relative flex items-center px-4 py-3.5 border-b border-slate-200">
          <Search className="w-5 h-5 text-slate-400 shrink-0 mr-3" />
          <input
            type="text"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            placeholder="Tìm kiếm đề tài NCKH, biểu mẫu, khảo sát, tin tức khoa học..."
            className="w-full text-sm text-slate-900 placeholder-slate-400 focus:outline-none"
            autoFocus
          />
          {query && (
            <button
              onClick={() => setQuery('')}
              className="text-xs text-slate-400 hover:text-slate-600 px-2 py-1 mr-2"
            >
              Xóa
            </button>
          )}
          <button
            onClick={onClose}
            className="p-1 rounded-md text-slate-400 hover:text-slate-700 hover:bg-slate-100 transition-colors"
          >
            <X className="w-5 h-5" />
          </button>
        </div>

        {/* Search Results Area */}
        <div className="max-h-96 overflow-y-auto p-3">
          {!query.trim() ? (
            <div className="py-8 text-center text-xs text-slate-400 space-y-2">
              <p>Nhập từ khóa như: "Lớp học đảo ngược", "Thuyết minh Mẫu 01", "AI", "Euréka", "Tâm lý"...</p>
              <div className="flex flex-wrap justify-center gap-1.5 pt-2">
                {['Mẫu 01', 'Flipped Classroom', 'APA 7th', 'Bảo vệ đề tài', 'Euréka', 'Quy chế NCKH'].map((tag) => (
                  <button
                    key={tag}
                    onClick={() => setQuery(tag)}
                    className="px-2 py-1 bg-slate-100 hover:bg-slate-200 text-slate-600 text-xs rounded transition-colors"
                  >
                    {tag}
                  </button>
                ))}
              </div>
            </div>
          ) : searchResults.length === 0 ? (
            <div className="py-10 text-center text-slate-500 text-sm">
              Không tìm thấy kết quả phù hợp với từ khóa "{query}". Vui lòng thử từ khóa khác.
            </div>
          ) : (
            <div className="space-y-1">
              {searchResults.map((res) => (
                <button
                  key={`${res.page}-${res.id}`}
                  onClick={() => {
                    onNavigate(res.page);
                    onClose();
                  }}
                  className="w-full text-left p-2.5 rounded-lg hover:bg-indigo-50/70 border border-transparent hover:border-indigo-100 transition-all flex items-start justify-between gap-3 group"
                >
                  <div className="flex items-start gap-3">
                    <div className="p-2 bg-slate-100 group-hover:bg-white rounded-md shrink-0 mt-0.5">
                      {res.icon}
                    </div>
                    <div>
                      <div className="text-xs font-semibold text-indigo-900/80 mb-0.5">
                        {res.typeLabel} · {res.category}
                      </div>
                      <h4 className="text-sm font-medium text-slate-900 group-hover:text-indigo-950 line-clamp-1">
                        {res.title}
                      </h4>
                      <p className="text-xs text-slate-500 mt-0.5">{res.meta}</p>
                    </div>
                  </div>
                  <ArrowRight className="w-4 h-4 text-slate-300 group-hover:text-indigo-700 shrink-0 mt-2 transition-transform group-hover:translate-x-0.5" />
                </button>
              ))}
            </div>
          )}
        </div>

        {/* Modal Footer Note */}
        <div className="bg-slate-50 px-4 py-2 text-xs text-slate-500 border-t border-slate-200 flex justify-between items-center">
          <span>Tìm kiếm dữ liệu toàn bộ Cổng NCKH Khoa KHGD</span>
          <span>Nhấn ESC để đóng</span>
        </div>
      </div>
    </div>
  );
};
