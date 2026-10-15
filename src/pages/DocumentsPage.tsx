import React, { useState } from 'react';
import { 
  FileText, 
  Download, 
  Eye, 
  Search, 
  Filter, 
  Calendar, 
  CheckCircle2, 
  X, 
  FileCheck, 
  FolderDown,
  Building
} from 'lucide-react';
import { AcademicDocument } from '../types';

interface DocumentsPageProps {
  documents: AcademicDocument[];
  onDownloadDocument: (docId: string) => void;
}

export const DocumentsPage: React.FC<DocumentsPageProps> = ({
  documents,
  onDownloadDocument,
}) => {
  const [searchQuery, setSearchQuery] = useState('');
  const [selectedIssuer, setSelectedIssuer] = useState<string>('all');
  const [selectedCategory, setSelectedCategory] = useState<string>('all');
  const [activePreviewDoc, setActivePreviewDoc] = useState<AcademicDocument | null>(null);
  const [downloadAlert, setDownloadAlert] = useState<string | null>(null);

  const issuers = [
    { id: 'all', label: 'Tất cả cấp ban hành' },
    { id: 'Cấp Khoa', label: 'Cấp Khoa KHGD' },
    { id: 'Cấp Trường', label: 'Cấp Trường Đại học' },
    { id: 'Bộ GD&ĐT', label: 'Bộ Giáo dục & Đào tạo' },
  ];

  const categories = [
    { id: 'all', label: 'Tất cả loại văn bản' },
    { id: 'Thông báo', label: 'Thông báo NCKH' },
    { id: 'Biểu mẫu nộp', label: 'Biểu mẫu nộp đề tài' },
    { id: 'Quy chế & Thể lệ', label: 'Quy chế & Thể lệ' },
    { id: 'Hướng dẫn kỹ thuật', label: 'Hướng dẫn kỹ thuật (APA)' },
  ];

  const filteredDocs = documents.filter((doc) => {
    const matchesSearch =
      doc.title.toLowerCase().includes(searchQuery.toLowerCase()) ||
      doc.code.toLowerCase().includes(searchQuery.toLowerCase()) ||
      doc.excerpt.toLowerCase().includes(searchQuery.toLowerCase());

    const matchesIssuer =
      selectedIssuer === 'all' || doc.issuer === selectedIssuer;

    const matchesCategory =
      selectedCategory === 'all' || doc.category === selectedCategory;

    return matchesSearch && matchesIssuer && matchesCategory;
  });

  const handleDownload = (doc: AcademicDocument) => {
    onDownloadDocument(doc.id);
    setDownloadAlert(`Đang tải xuống: ${doc.title} (${doc.fileType.toUpperCase()})`);
    
    // Create actual simulated text/doc download
    const blob = new Blob([doc.fullContent || doc.excerpt], { type: 'text/plain;charset=utf-8' });
    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url;
    link.download = `${doc.code.replace(/[/\\?%*:|"<>]/g, '_')}.${doc.fileType}`;
    document.body.appendChild(link);
    link.click();
    document.body.removeChild(link);
    URL.revokeObjectURL(url);

    setTimeout(() => {
      setDownloadAlert(null);
    }, 2500);
  };

  const handleDownloadPackage = () => {
    setDownloadAlert('Đang chuẩn bị gói: Trọn bộ Biểu mẫu NCKH Sinh viên 2025-2026 (Mẫu 01, 02, APA 7th)...');
    setTimeout(() => {
      setDownloadAlert(null);
    }, 3000);
  };

  return (
    <div className="max-w-7xl mx-auto px-4 sm:px-6 lg:px-8 py-10 space-y-10">
      {/* Header Banner */}
      <div className="bg-white rounded-2xl border border-slate-200 p-8 shadow-xs flex flex-col md:flex-row items-start md:items-center justify-between gap-6">
        <div className="space-y-2">
          <div className="inline-flex items-center gap-2 text-xs font-semibold text-blue-900 uppercase tracking-wide">
            <FileText className="w-4 h-4" />
            <span>HỆ THỐNG VĂN BẢN VÀ BIỂU MẪU CHÍNH QUY</span>
          </div>
          <h1 className="text-2xl sm:text-3xl font-bold text-slate-900 font-academic">
            Trang 4: Văn Bản & Biểu Mẫu NCKH
          </h1>
          <p className="text-sm text-slate-600 max-w-2xl leading-relaxed">
            Tra cứu các thông báo NCKH cấp Khoa, cấp Trường và Bộ GD&ĐT; quy chế xét duyệt, định mức hỗ trợ và tải các biểu mẫu đăng ký thuyết minh, báo cáo tiến độ chuẩn quy cách.
          </p>
        </div>

        <button
          onClick={handleDownloadPackage}
          className="px-4 py-2.5 bg-blue-900 hover:bg-blue-800 text-white text-xs font-semibold rounded-lg shadow-xs transition-all flex items-center gap-2 shrink-0"
        >
          <FolderDown className="w-4 h-4" />
          <span>Tải Trọn Bộ Biểu Mẫu NCKH (ZIP)</span>
        </button>
      </div>

      {/* Download Alert Toast */}
      {downloadAlert && (
        <div className="p-3 bg-emerald-50 border border-emerald-200 text-emerald-900 text-xs rounded-xl flex items-center gap-2 animate-in fade-in">
          <CheckCircle2 className="w-4 h-4 text-emerald-600 shrink-0" />
          <span>{downloadAlert}</span>
        </div>
      )}

      {/* Search & Filter Toolbar */}
      <div className="bg-white rounded-xl border border-slate-200 p-4 space-y-4">
        {/* Search input */}
        <div className="relative">
          <Search className="w-4 h-4 text-slate-400 absolute left-3.5 top-3" />
          <input
            type="text"
            value={searchQuery}
            onChange={(e) => setSearchQuery(e.target.value)}
            placeholder="Tìm theo số hiệu văn bản (TB-68, Mẫu 01, QD-142...) hoặc tiêu đề..."
            className="w-full pl-10 pr-4 py-2 text-xs border border-slate-300 rounded-lg text-slate-900 focus:outline-none focus:ring-1 focus:ring-blue-900"
          />
        </div>

        {/* Filters */}
        <div className="grid grid-cols-1 md:grid-cols-2 gap-3 pt-1">
          {/* Issuer segmented control */}
          <div className="flex items-center gap-1 p-1 bg-slate-100 rounded-lg overflow-x-auto">
            {issuers.map((iss) => (
              <button
                key={iss.id}
                onClick={() => setSelectedIssuer(iss.id)}
                className={`px-3 py-1.5 text-xs font-medium rounded-md whitespace-nowrap transition-colors ${
                  selectedIssuer === iss.id
                    ? 'bg-white text-slate-900 shadow-xs font-semibold'
                    : 'text-slate-600 hover:text-slate-900'
                }`}
              >
                {iss.label}
              </button>
            ))}
          </div>

          {/* Category segmented control */}
          <div className="flex items-center gap-1 p-1 bg-slate-100 rounded-lg overflow-x-auto">
            {categories.map((cat) => (
              <button
                key={cat.id}
                onClick={() => setSelectedCategory(cat.id)}
                className={`px-3 py-1.5 text-xs font-medium rounded-md whitespace-nowrap transition-colors ${
                  selectedCategory === cat.id
                    ? 'bg-white text-slate-900 shadow-xs font-semibold'
                    : 'text-slate-600 hover:text-slate-900'
                }`}
              >
                {cat.label}
              </button>
            ))}
          </div>
        </div>
      </div>

      {/* Document List Table / Cards */}
      <div className="space-y-4">
        <div className="flex items-center justify-between text-xs text-slate-500 px-1">
          <span>Tìm thấy {filteredDocs.length} văn bản phù hợp</span>
          <span>Sắp xếp: Ngày ban hành mới nhất</span>
        </div>

        {filteredDocs.length === 0 ? (
          <div className="bg-white rounded-xl border border-slate-200 p-12 text-center text-slate-500 text-sm">
            Không tìm thấy văn bản phù hợp với bộ lọc. Hãy thử tìm kiếm lại với từ khóa khác.
          </div>
        ) : (
          <div className="grid grid-cols-1 gap-4">
            {filteredDocs.map((doc) => (
              <div
                key={doc.id}
                className="bg-white rounded-xl border border-slate-200 p-5 hover:shadow-xs transition-all flex flex-col md:flex-row md:items-center justify-between gap-5 group"
              >
                <div className="space-y-2 max-w-3xl">
                  {/* Clean unboxed metadata with typographic separators */}
                  <div className="flex flex-wrap items-center gap-2 text-xs text-slate-500 font-mono">
                    <span className="font-semibold text-blue-900 font-sans">{doc.code}</span>
                    <span aria-hidden="true">·</span>
                    <span className="text-slate-700">{doc.issuer}</span>
                    <span aria-hidden="true">·</span>
                    <span>{doc.category}</span>
                    <span aria-hidden="true">·</span>
                    <span>Ban hành: {doc.issuedDate}</span>
                  </div>

                  <h3 className="text-base font-bold text-slate-900 group-hover:text-blue-900 transition-colors leading-snug">
                    {doc.title}
                  </h3>

                  <p className="text-xs text-slate-600 leading-relaxed">
                    {doc.excerpt}
                  </p>

                  <div className="flex items-center gap-3 text-xs text-slate-400 pt-1">
                    <span className="uppercase font-mono font-medium text-slate-600">
                      Định dạng: {doc.fileType} ({doc.fileSize})
                    </span>
                    <span>·</span>
                    <span>{doc.downloadCount} lượt tải</span>
                  </div>
                </div>

                {/* Document Actions */}
                <div className="flex items-center gap-2.5 shrink-0 self-end md:self-center">
                  <button
                    onClick={() => setActivePreviewDoc(doc)}
                    className="px-3.5 py-2 text-xs font-medium text-slate-700 bg-slate-100 hover:bg-slate-200 rounded-lg transition-colors flex items-center gap-1.5"
                  >
                    <Eye className="w-3.5 h-3.5 text-slate-600" />
                    <span>Xem nội dung</span>
                  </button>

                  <button
                    onClick={() => handleDownload(doc)}
                    className="px-4 py-2 text-xs font-semibold text-white bg-blue-900 hover:bg-blue-800 rounded-lg transition-colors flex items-center gap-1.5 shadow-xs"
                  >
                    <Download className="w-3.5 h-3.5" />
                    <span>Tải Về ({doc.fileType.toUpperCase()})</span>
                  </button>
                </div>
              </div>
            ))}
          </div>
        )}
      </div>

      {/* Document Reader / Preview Modal */}
      {activePreviewDoc && (
        <div className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-slate-900/60 backdrop-blur-xs animate-in fade-in">
          <div className="bg-white rounded-2xl max-w-3xl w-full max-h-[85vh] overflow-hidden shadow-2xl border border-slate-200 flex flex-col">
            {/* Header */}
            <div className="px-6 py-4 border-b border-slate-200 flex items-center justify-between bg-slate-900 text-white shrink-0">
              <div className="truncate pr-4">
                <div className="text-xs text-amber-400 font-mono">
                  {activePreviewDoc.code} · {activePreviewDoc.issuer}
                </div>
                <h3 className="text-sm font-semibold truncate text-white">
                  {activePreviewDoc.title}
                </h3>
              </div>
              <button
                onClick={() => setActivePreviewDoc(null)}
                className="p-1 rounded-md text-white/70 hover:text-white hover:bg-white/10"
              >
                <X className="w-5 h-5" />
              </button>
            </div>

            {/* Document Content View */}
            <div className="p-8 overflow-y-auto bg-stone-50 font-serif text-slate-800 text-sm leading-relaxed space-y-4">
              <div className="max-w-prose mx-auto bg-white p-8 sm:p-12 shadow-xs border border-slate-200 rounded-lg whitespace-pre-line font-sans text-xs sm:text-sm">
                {activePreviewDoc.fullContent || activePreviewDoc.excerpt}
              </div>
            </div>

            {/* Footer */}
            <div className="px-6 py-3 border-t border-slate-200 bg-white flex items-center justify-between text-xs text-slate-500 shrink-0">
              <div>
                Định dạng: {activePreviewDoc.fileType.toUpperCase()} ({activePreviewDoc.fileSize})
              </div>
              <div className="flex items-center gap-3">
                <button
                  onClick={() => setActivePreviewDoc(null)}
                  className="px-3 py-1.5 text-slate-600 hover:bg-slate-100 rounded-md"
                >
                  Đóng
                </button>
                <button
                  onClick={() => handleDownload(activePreviewDoc)}
                  className="px-4 py-1.5 bg-blue-900 hover:bg-blue-800 text-white rounded-md font-medium flex items-center gap-1.5"
                >
                  <Download className="w-3.5 h-3.5" />
                  <span>Tải tệp tin về máy</span>
                </button>
              </div>
            </div>
          </div>
        </div>
      )}
    </div>
  );
};
