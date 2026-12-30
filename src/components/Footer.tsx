import React from 'react';
import { GraduationCap, Mail, Info, ExternalLink, ShieldAlert } from 'lucide-react';
import { PageType } from '../types';
import { FACULTY_INFO } from '../data/initialData';

interface FooterProps {
  onNavigate: (page: PageType) => void;
}

export const Footer: React.FC<FooterProps> = ({ onNavigate }) => {
  return (
    <footer className="bg-slate-950 text-slate-300 border-t border-slate-800">
      {/* Upper Footer: Demo Info & Navigation */}
      <div className="max-w-7xl mx-auto px-4 sm:px-6 lg:px-8 py-12 lg:py-16">
        <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-5 gap-10">
          {/* Column 1 & 2: Project Identity */}
          <div className="lg:col-span-2 space-y-4">
            <div className="flex items-center gap-3">
              <div className="w-10 h-10 rounded-lg bg-indigo-900 text-amber-400 flex items-center justify-center shrink-0">
                <GraduationCap className="w-6 h-6" aria-hidden="true" />
              </div>
              <div>
                <h2 className="text-base font-bold text-white tracking-wide">
                  CỔNG NCKH MẪU — {FACULTY_INFO.name.toUpperCase()}
                </h2>
                <p className="text-xs text-slate-400">Dự án cá nhân thử nghiệm (Simulated Prototype)</p>
              </div>
            </div>

            <p className="text-sm text-slate-400 leading-relaxed max-w-md">
              Ứng dụng web thử nghiệm mô phỏng không gian tra cứu, khảo sát học thuật và chia sẻ biểu mẫu. Toàn bộ số liệu, văn bản, bảng vàng và thông tin liên hệ trên trang công khai là dữ liệu mẫu minh họa.
            </p>

            <div className="space-y-2 text-xs text-slate-300 pt-2">
              <div className="flex items-start gap-2.5">
                <Info className="w-4 h-4 text-amber-400 shrink-0 mt-0.5" aria-hidden="true" />
                <span>{FACULTY_INFO.address}</span>
              </div>
              <div className="flex items-center gap-2.5">
                <Mail className="w-4 h-4 text-amber-400 shrink-0" aria-hidden="true" />
                <span>Email mẫu: {FACULTY_INFO.email}</span>
              </div>
            </div>
          </div>

          {/* Column 3: Site Map - Pages */}
          <div className="space-y-3">
            <h3 className="text-sm font-semibold text-white tracking-wide uppercase">
              Cổng Chức Năng
            </h3>
            <ul className="space-y-2 text-xs text-slate-400">
              <li>
                <button type="button" onClick={() => onNavigate('home')} className="hover:text-amber-400 transition-colors text-left">
                  Trang chủ &amp; Tổng quan mẫu
                </button>
              </li>
              <li>
                <button type="button" onClick={() => onNavigate('activities')} className="hover:text-amber-400 transition-colors text-left">
                  Hoạt động NCKH &amp; Thư viện ảnh
                </button>
              </li>
              <li>
                <button type="button" onClick={() => onNavigate('surveys')} className="hover:text-amber-400 transition-colors text-left">
                  Khảo sát NCKH (yêu cầu đăng nhập)
                </button>
              </li>
              <li>
                <button type="button" onClick={() => onNavigate('documents')} className="hover:text-amber-400 transition-colors text-left">
                  Văn bản &amp; Biểu mẫu minh họa
                </button>
              </li>
              <li>
                <button type="button" onClick={() => onNavigate('commendations')} className="hover:text-amber-400 transition-colors text-left">
                  Bảng vàng tuyên dương mẫu
                </button>
              </li>
            </ul>
          </div>

          {/* Column 4: Research Archive & Open Resources */}
          <div className="space-y-3">
            <h3 className="text-sm font-semibold text-white tracking-wide uppercase">
              Học Thuật &amp; Tham Khảo
            </h3>
            <ul className="space-y-2 text-xs text-slate-400">
              <li>
                <button type="button" onClick={() => onNavigate('library')} className="hover:text-amber-400 transition-colors text-left">
                  Thư viện NCKH mẫu
                </button>
              </li>
              <li>
                <button type="button" onClick={() => onNavigate('news')} className="hover:text-amber-400 transition-colors text-left">
                  Tin tức &amp; Lịch mẫu
                </button>
              </li>
              <li>
                <button type="button" onClick={() => onNavigate('contact')} className="hover:text-amber-400 transition-colors text-left">
                  Liên hệ &amp; Hỏi đáp mẫu
                </button>
              </li>
              <li className="pt-2">
                <a
                  href="https://doaj.org"
                  target="_blank"
                  rel="noopener noreferrer"
                  className="inline-flex items-center gap-1.5 text-slate-300 hover:text-amber-400 transition-colors"
                >
                  <span>DOAJ (Open Access)</span>
                  <ExternalLink className="w-3 h-3" aria-hidden="true" />
                </a>
              </li>
              <li>
                <a
                  href="https://eric.ed.gov"
                  target="_blank"
                  rel="noopener noreferrer"
                  className="inline-flex items-center gap-1.5 text-slate-300 hover:text-amber-400 transition-colors"
                >
                  <span>CSDL Giáo dục ERIC</span>
                  <ExternalLink className="w-3 h-3" aria-hidden="true" />
                </a>
              </li>
            </ul>
          </div>

          {/* Column 5: Non-Official Disclaimer */}
          <div className="space-y-3">
            <h3 className="text-sm font-semibold text-white tracking-wide uppercase">
              Tuyên Bố Miễn Trừ
            </h3>
            <p className="text-xs text-slate-400 leading-relaxed">
              Đây là <strong>dự án cá nhân thử nghiệm</strong> độc lập, không liên kết, không đại diện và <strong>không phải website chính thức</strong> của Khoa Khoa học Giáo dục hay Trường ĐH Sư phạm TP.HCM (HCMUE).
            </p>
            <div className="pt-1 flex items-start gap-2 text-xs text-amber-300">
              <ShieldAlert className="w-4 h-4 shrink-0 mt-0.5" aria-hidden="true" />
              <span>Chế độ mô phỏng (Gate B tiền thật đang đóng).</span>
            </div>
          </div>
        </div>
      </div>

      {/* Bottom Disclaimer Bar */}
      <div className="border-t border-slate-900 bg-black/40 py-4 px-4 sm:px-8 text-center text-xs text-slate-400">
        <div className="max-w-7xl mx-auto flex flex-col sm:flex-row items-center justify-between gap-2">
          <span>
            Dự án cá nhân thử nghiệm · Không phải cổng thông tin chính thức của Trường/Khoa.
          </span>
          <div className="flex items-center gap-3 text-slate-400">
            <span>Dữ liệu công khai là dữ liệu mẫu</span>
            <span aria-hidden="true">·</span>
            <span>Simulated Mode</span>
          </div>
        </div>
      </div>
    </footer>
  );
};
