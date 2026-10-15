import React, { useState } from 'react';
import { 
  BookOpen, 
  Search, 
  Download, 
  ExternalLink, 
  Eye, 
  FileText, 
  Sparkles, 
  Globe, 
  CheckCircle2, 
  X, 
  Bookmark, 
  Share2,
  Copy,
  Check
} from 'lucide-react';
import { ResearchThesis } from '../types';
import { DIGITAL_LIBRARY_RESOURCES, ASSET_IMAGES } from '../data/initialData';

interface LibraryPageProps {
  theses: ResearchThesis[];
  onDownloadThesis: (thesisId: string) => void;
}

export const LibraryPage: React.FC<LibraryPageProps> = ({
  theses,
  onDownloadThesis,
}) => {
  const [activeTab, setActiveTab] = useState<'theses' | 'digital-resources'>('theses');
  const [searchQuery, setSearchQuery] = useState('');
  const [selectedCategory, setSelectedCategory] = useState<string>('all');
  const [activeThesisModal, setActiveThesisModal] = useState<ResearchThesis | null>(null);
  const [copiedCitation, setCopiedCitation] = useState(false);
  const [downloadNotice, setDownloadNotice] = useState<string | null>(null);

  const categories = [
    { id: 'all', label: 'Tất cả chuyên ngành' },
    { id: 'Công nghệ giáo dục', label: 'Công nghệ giáo dục & AI' },
    { id: 'Tâm lý học đường', label: 'Tâm lý học đường' },
    { id: 'Phương pháp dạy học', label: 'Phương pháp dạy học' },
    { id: 'Quản lý giáo dục', label: 'Quản lý giáo dục' },
    { id: 'Đo lường & Đánh giá', label: 'Đo lường & Đánh giá' },
  ];

  const filteredTheses = theses.filter((t) => {
    const matchesSearch =
      t.title.toLowerCase().includes(searchQuery.toLowerCase()) ||
      t.abstract.toLowerCase().includes(searchQuery.toLowerCase()) ||
      t.authors.some((a) => a.toLowerCase().includes(searchQuery.toLowerCase())) ||
      t.advisor.toLowerCase().includes(searchQuery.toLowerCase()) ||
      t.keywords.some((k) => k.toLowerCase().includes(searchQuery.toLowerCase()));

    const matchesCategory =
      selectedCategory === 'all' || t.category === selectedCategory;

    return matchesSearch && matchesCategory;
  });

  const handleDownload = (thesis: ResearchThesis) => {
    onDownloadThesis(thesis.id);
    setDownloadNotice(`Đang tải toàn văn: ${thesis.title} (PDF)`);

    // Create virtual file download
    const content = `CÔNG TRÌNH NGHIÊN CỨU KHOA HỌC SINH VIÊN - KHOA KHOA HỌC GIÁO DỤC\n\nMã số: ${thesis.code}\nNăm: ${thesis.year}\n\nTÊN ĐỀ TÀI: ${thesis.title.toUpperCase()}\n\nTác giả: ${thesis.authors.join(', ')}\nGiảng viên hướng dẫn: ${thesis.advisor}\nĐiểm nghiệm thu: ${thesis.score}/10\nGiải thưởng: ${thesis.award || 'Xuất sắc'}\n\nTÓM TẮT (ABSTRACT):\n${thesis.abstract}\n\nTừ khóa: ${thesis.keywords.join(', ')}\n\n(Tài liệu lưu trữ tại Thư viện số Khoa KHGD)`;
    const blob = new Blob([content], { type: 'application/pdf;charset=utf-8' });
    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url;
    link.download = `${thesis.code}_NCKH.pdf`;
    document.body.appendChild(link);
    link.click();
    document.body.removeChild(link);
    URL.revokeObjectURL(url);

    setTimeout(() => {
      setDownloadNotice(null);
    }, 2500);
  };

  const handleCopyCitation = (thesis: ResearchThesis) => {
    const citation = `${thesis.authors.join(', ')} (${thesis.year}). ${thesis.title}. Báo cáo nghiên cứu khoa học sinh viên, Khoa Khoa học Giáo dục.`;
    navigator.clipboard.writeText(citation);
    setCopiedCitation(true);
    setTimeout(() => setCopiedCitation(false), 2000);
  };

  return (
    <div className="max-w-7xl mx-auto px-4 sm:px-6 lg:px-8 py-10 space-y-10">
      {/* Header Banner */}
      <div className="bg-white rounded-2xl border border-slate-200 p-8 shadow-xs flex flex-col md:flex-row items-start md:items-center justify-between gap-6">
        <div className="space-y-2">
          <div className="inline-flex items-center gap-2 text-xs font-semibold text-purple-900 uppercase tracking-wide">
            <BookOpen className="w-4 h-4" />
            <span>KHO TRI THỨC VÀ TÀI NGUYÊN SỐ</span>
          </div>
          <h1 className="text-2xl sm:text-3xl font-bold text-slate-900 font-academic">
            Trang 6: Thư Viện NCKH & Thư Viện Số Nhà Trường
          </h1>
          <p className="text-sm text-slate-600 max-w-2xl leading-relaxed">
            Tra cứu toàn văn các đề tài nghiên cứu khoa học sinh viên đã bảo vệ thành công, đọc tóm tắt (Abstract) và kết nối trực tiếp hệ thống Thư viện số DSpace và cơ sở dữ liệu quốc tế ERIC.
          </p>
        </div>

        {/* Tab switch between Theses and Digital Library links */}
        <div className="flex items-center gap-1 p-1 bg-slate-100 rounded-xl shrink-0">
          <button
            onClick={() => setActiveTab('theses')}
            className={`px-4 py-2 text-xs font-medium rounded-lg transition-all ${
              activeTab === 'theses'
                ? 'bg-white text-slate-900 shadow-xs font-semibold'
                : 'text-slate-600 hover:text-slate-900'
            }`}
          >
            Đề Tài NCKH Sinh Viên ({theses.length})
          </button>
          <button
            onClick={() => setActiveTab('digital-resources')}
            className={`px-4 py-2 text-xs font-medium rounded-lg transition-all ${
              activeTab === 'digital-resources'
                ? 'bg-white text-slate-900 shadow-xs font-semibold'
                : 'text-slate-600 hover:text-slate-900'
            }`}
          >
            Cổng Thư Viện Số Trường & Quốc Tế
          </button>
        </div>
      </div>

      {downloadNotice && (
        <div className="p-3 bg-purple-50 border border-purple-200 text-purple-900 text-xs rounded-xl flex items-center gap-2 animate-in fade-in">
          <CheckCircle2 className="w-4 h-4 text-purple-600 shrink-0" />
          <span>{downloadNotice}</span>
        </div>
      )}

      {/* Tab 1: Theses Archive */}
      {activeTab === 'theses' && (
        <div className="space-y-6">
          {/* Search & Category Filter */}
          <div className="bg-white rounded-xl border border-slate-200 p-4 space-y-4">
            <div className="relative">
              <Search className="w-4 h-4 text-slate-400 absolute left-3.5 top-3" />
              <input
                type="text"
                value={searchQuery}
                onChange={(e) => setSearchQuery(e.target.value)}
                placeholder="Tìm theo tên đề tài, tác giả, GVHD, từ khóa (AI, Flipped Classroom, Burnout...)"
                className="w-full pl-10 pr-4 py-2 text-xs border border-slate-300 rounded-lg text-slate-900 focus:outline-none focus:ring-1 focus:ring-purple-900"
              />
            </div>

            <div className="flex items-center gap-1 p-1 bg-slate-100 rounded-lg overflow-x-auto">
              {categories.map((c) => (
                <button
                  key={c.id}
                  onClick={() => setSelectedCategory(c.id)}
                  className={`px-3 py-1.5 text-xs font-medium rounded-md whitespace-nowrap transition-colors ${
                    selectedCategory === c.id
                      ? 'bg-white text-slate-900 shadow-xs font-semibold'
                      : 'text-slate-600 hover:text-slate-900'
                  }`}
                >
                  {c.label}
                </button>
              ))}
            </div>
          </div>

          {/* List of Theses */}
          <div className="space-y-4">
            {filteredTheses.map((thesis) => (
              <div
                key={thesis.id}
                className="bg-white rounded-2xl border border-slate-200 p-6 hover:shadow-md transition-all flex flex-col justify-between gap-4 group"
              >
                <div className="space-y-3">
                  {/* Clean unboxed metadata with typographic separators */}
                  <div className="flex flex-wrap items-center gap-2 text-xs text-slate-500 font-mono">
                    <span className="font-semibold text-purple-900 font-sans">
                      {thesis.code}
                    </span>
                    <span aria-hidden="true">·</span>
                    <span className="text-slate-700">{thesis.category}</span>
                    <span aria-hidden="true">·</span>
                    <span>Năm {thesis.year}</span>
                    {thesis.award && (
                      <>
                        <span aria-hidden="true">·</span>
                        <span className="text-amber-700 font-semibold font-sans">
                          {thesis.award}
                        </span>
                      </>
                    )}
                  </div>

                  <h3 
                    onClick={() => setActiveThesisModal(thesis)}
                    className="text-base sm:text-lg font-bold text-slate-900 group-hover:text-purple-950 transition-colors leading-snug cursor-pointer"
                  >
                    {thesis.title}
                  </h3>

                  <p className="text-xs text-slate-600 leading-relaxed line-clamp-3">
                    {thesis.abstract}
                  </p>

                  {/* Keywords */}
                  <div className="flex flex-wrap items-center gap-2 pt-1 text-xs text-slate-500">
                    <span className="font-medium text-slate-700">Từ khóa:</span>
                    {thesis.keywords.map((kw, idx) => (
                      <span key={idx} className="bg-slate-100 text-slate-700 px-2 py-0.5 rounded text-[11px]">
                        {kw}
                      </span>
                    ))}
                  </div>

                  {/* Authors & Advisor */}
                  <div className="flex flex-wrap items-center gap-4 text-xs text-slate-500 pt-2 border-t border-slate-100">
                    <div>
                      <span className="font-semibold text-slate-800">Tác giả:</span>{' '}
                      {thesis.authors.join(', ')}
                    </div>
                    <div>
                      <span className="font-semibold text-slate-800">GVHD:</span>{' '}
                      {thesis.advisor}
                    </div>
                    <div>
                      <span className="font-semibold text-slate-800">Điểm:</span>{' '}
                      <span className="font-mono text-indigo-900 font-bold">{thesis.score}/10</span>
                    </div>
                  </div>
                </div>

                {/* Actions */}
                <div className="pt-3 border-t border-slate-100 flex items-center justify-between text-xs text-slate-400">
                  <div className="flex items-center gap-3">
                    <span>{thesis.pages} trang</span>
                    <span>·</span>
                    <span>{thesis.downloads} lượt tải</span>
                    <span>·</span>
                    <span>{thesis.views} lượt xem</span>
                  </div>

                  <div className="flex items-center gap-2">
                    <button
                      onClick={() => setActiveThesisModal(thesis)}
                      className="px-3 py-1.5 bg-slate-100 hover:bg-slate-200 text-slate-700 rounded-md font-medium flex items-center gap-1.5 transition-colors"
                    >
                      <Eye className="w-3.5 h-3.5" />
                      <span>Xem tóm tắt & trích dẫn</span>
                    </button>
                    <button
                      onClick={() => handleDownload(thesis)}
                      className="px-3.5 py-1.5 bg-purple-900 hover:bg-purple-800 text-white rounded-md font-medium flex items-center gap-1.5 transition-colors shadow-xs"
                    >
                      <Download className="w-3.5 h-3.5" />
                      <span>Tải Toàn Văn (PDF)</span>
                    </button>
                  </div>
                </div>
              </div>
            ))}
          </div>
        </div>
      )}

      {/* Tab 2: Digital Library Resources */}
      {activeTab === 'digital-resources' && (
        <div className="space-y-8">
          {/* Digital Library Atmosphere Card */}
          <div className="relative rounded-2xl overflow-hidden border border-slate-200 shadow-md">
            <img
              src={ASSET_IMAGES.library}
              alt="Thư viện số nhà trường"
              className="w-full h-64 object-cover"
              referrerPolicy="no-referrer"
            />
            <div className="absolute inset-0 bg-gradient-to-t from-slate-950 via-slate-900/60 to-transparent flex flex-col justify-end p-8 text-white">
              <span className="text-xs text-amber-300 font-semibold tracking-wider uppercase">
                HỆ THỐNG THƯ VIỆN SỐ TRƯỜNG ĐẠI HỌC
              </span>
              <h2 className="text-2xl font-bold font-academic mt-1">
                Không Gian Nghiên Cứu Và Kết Nối Dữ Liệu Học Thuật Mở
              </h2>
              <p className="text-xs sm:text-sm text-slate-300 max-w-2xl mt-1 leading-relaxed">
                Sinh viên Khoa KHGD được cấp quyền truy cập tài nguyên nghiên cứu toàn văn, kho luận án tiến sĩ và hệ thống máy chủ thư viện số 24/7 bằng tài khoản email trường.
              </p>
            </div>
          </div>

          {/* External Digital Library Cards */}
          <div className="grid grid-cols-1 md:grid-cols-2 gap-6">
            {DIGITAL_LIBRARY_RESOURCES.map((res) => (
              <div
                key={res.id}
                className="bg-white rounded-2xl border border-slate-200 p-6 shadow-xs hover:shadow-md transition-all flex flex-col justify-between"
              >
                <div className="space-y-3">
                  <div className="flex items-center justify-between">
                    <span className="text-xs font-semibold text-purple-900 bg-purple-50 px-2.5 py-1 rounded">
                      {res.badge}
                    </span>
                    <Globe className="w-4 h-4 text-slate-400" />
                  </div>

                  <h3 className="text-base font-bold text-slate-900 leading-snug">
                    {res.name}
                  </h3>

                  <p className="text-xs text-slate-600 leading-relaxed">
                    {res.desc}
                  </p>

                  <div className="p-3 bg-stone-50 rounded-xl text-xs text-slate-700 space-y-1">
                    <span className="font-semibold text-slate-900">Điểm nổi bật:</span>
                    <p className="text-slate-600">{res.highlights}</p>
                  </div>
                </div>

                <div className="pt-6 mt-6 border-t border-slate-100 flex items-center justify-between">
                  <span className="text-xs text-slate-400 font-mono">
                    {res.iconText}
                  </span>
                  <a
                    href={res.accessUrl}
                    target="_blank"
                    rel="noreferrer"
                    className="px-4 py-2 bg-indigo-950 hover:bg-indigo-900 text-white rounded-lg text-xs font-semibold flex items-center gap-1.5 transition-colors"
                  >
                    <span>Truy cập Cổng Thư viện</span>
                    <ExternalLink className="w-3.5 h-3.5" />
                  </a>
                </div>
              </div>
            ))}
          </div>

          {/* Guide for Student Library Account */}
          <div className="bg-slate-50 border border-slate-200 rounded-xl p-6 text-xs text-slate-600 space-y-2">
            <h4 className="font-bold text-slate-900 text-sm flex items-center gap-2">
              <Sparkles className="w-4 h-4 text-amber-600" />
              <span>Hướng Dẫn Sinh Viên Truy Cập Tài Liệu Nghiên Cứu Quốc Tế Tại Thư Viện</span>
            </h4>
            <p>
              1. Sử dụng tài khoản email sinh viên đuôi <code className="bg-white px-1.5 py-0.5 rounded border border-slate-200 font-mono">@edu-univ.vn</code> để đăng nhập vào cổng DSpace của trường.
            </p>
            <p>
              2. Để tra cứu các bài báo Scopus, Web of Science hoặc SpringerLink ngoài khuôn viên trường, sinh viên sử dụng mạng ảo VPN trường hoặc liên hệ cán bộ thư viện tại Tầng 2 Trung tâm Học liệu.
            </p>
          </div>
        </div>
      )}

      {/* Thesis Detail / Abstract & Citation Modal */}
      {activeThesisModal && (
        <div className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-slate-900/60 backdrop-blur-xs animate-in fade-in">
          <div className="bg-white rounded-2xl max-w-2xl w-full max-h-[85vh] overflow-hidden shadow-2xl border border-slate-200 flex flex-col">
            <div className="px-6 py-4 border-b border-slate-200 flex items-center justify-between bg-indigo-950 text-white shrink-0">
              <div className="truncate pr-4">
                <span className="text-xs text-amber-300 font-mono">
                  {activeThesisModal.code} · Năm {activeThesisModal.year}
                </span>
                <h3 className="text-sm font-semibold truncate text-white">
                  {activeThesisModal.title}
                </h3>
              </div>
              <button
                onClick={() => setActiveThesisModal(null)}
                className="p-1 rounded-md text-white/70 hover:text-white hover:bg-white/10"
              >
                <X className="w-5 h-5" />
              </button>
            </div>

            <div className="p-6 overflow-y-auto space-y-5 text-xs text-slate-700">
              {/* Thesis Info strip */}
              <div className="p-4 bg-slate-50 rounded-xl space-y-2">
                <div>
                  <span className="font-semibold text-slate-900">Tác giả:</span>{' '}
                  {activeThesisModal.authors.join(', ')}
                </div>
                <div>
                  <span className="font-semibold text-slate-900">Giảng viên hướng dẫn:</span>{' '}
                  {activeThesisModal.advisor}
                </div>
                <div>
                  <span className="font-semibold text-slate-900">Chuyên ngành:</span>{' '}
                  {activeThesisModal.category}
                </div>
                <div className="flex items-center gap-4 pt-1">
                  <span>Điểm: <strong className="text-indigo-950">{activeThesisModal.score}/10</strong></span>
                  <span>Giải thưởng: <strong className="text-amber-700">{activeThesisModal.award || 'Xuất sắc'}</strong></span>
                  <span>Độ dài: {activeThesisModal.pages} trang</span>
                </div>
              </div>

              {/* Abstract */}
              <div className="space-y-2">
                <h4 className="font-bold text-slate-900 text-sm">
                  Tóm Tắt Đề Tài (Abstract)
                </h4>
                <p className="text-slate-600 leading-relaxed text-justify">
                  {activeThesisModal.abstract}
                </p>
              </div>

              {/* APA Citation Generator */}
              <div className="space-y-2 pt-2 border-t border-slate-100">
                <div className="flex items-center justify-between">
                  <h4 className="font-bold text-slate-900 text-sm">
                    Trích Dẫn Học Thuật Chuẩn APA 7th
                  </h4>
                  <button
                    onClick={() => handleCopyCitation(activeThesisModal)}
                    className="px-2.5 py-1 text-slate-700 hover:bg-slate-100 rounded text-xs flex items-center gap-1 transition-colors"
                  >
                    {copiedCitation ? (
                      <>
                        <Check className="w-3.5 h-3.5 text-emerald-600" />
                        <span className="text-emerald-700">Đã sao chép</span>
                      </>
                    ) : (
                      <>
                        <Copy className="w-3.5 h-3.5 text-slate-500" />
                        <span>Sao chép trích dẫn</span>
                      </>
                    )}
                  </button>
                </div>
                <div className="p-3 bg-stone-50 rounded-lg font-serif italic text-slate-800 border border-slate-200">
                  {activeThesisModal.authors.join(', ')} ({activeThesisModal.year}). {activeThesisModal.title}. Báo cáo nghiên cứu khoa học sinh viên, Khoa Khoa học Giáo dục.
                </div>
              </div>
            </div>

            <div className="px-6 py-3 border-t border-slate-200 bg-white flex items-center justify-between text-xs text-slate-500 shrink-0">
              <span>Định dạng PDF toàn văn ({activeThesisModal.fileSize})</span>
              <div className="flex items-center gap-2">
                <button
                  onClick={() => setActiveThesisModal(null)}
                  className="px-3 py-1.5 text-slate-600 hover:bg-slate-100 rounded-md"
                >
                  Đóng
                </button>
                <button
                  onClick={() => handleDownload(activeThesisModal)}
                  className="px-4 py-1.5 bg-purple-900 hover:bg-purple-800 text-white rounded-md font-medium flex items-center gap-1.5"
                >
                  <Download className="w-3.5 h-3.5" />
                  <span>Tải Đề Tài (PDF)</span>
                </button>
              </div>
            </div>
          </div>
        </div>
      )}
    </div>
  );
};
