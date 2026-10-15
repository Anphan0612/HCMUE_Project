import React from 'react';
import { GraduationCap, Mail, Phone, MapPin, ExternalLink, ShieldCheck } from 'lucide-react';
import { PageType } from '../types';
import { FACULTY_INFO } from '../data/initialData';

interface FooterProps {
  onNavigate: (page: PageType) => void;
}

export const Footer: React.FC<FooterProps> = ({ onNavigate }) => {
  return (
    <footer className="bg-slate-950 text-slate-300 border-t border-slate-800">
      {/* Upper Footer: Academic Credentials & Navigation */}
      <div className="max-w-7xl mx-auto px-4 sm:px-6 lg:px-8 py-12 lg:py-16">
        <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-5 gap-10">
          {/* Column 1 & 2: Faculty Identity */}
          <div className="lg:col-span-2 space-y-4">
            <div className="flex items-center gap-3">
              <div className="w-10 h-10 rounded-lg bg-indigo-900 text-amber-400 flex items-center justify-center">
                <GraduationCap className="w-6 h-6" />
              </div>
              <div>
                <h3 className="text-base font-bold text-white tracking-wide">
                  {FACULTY_INFO.name.toUpperCase()}
                </h3>
                <p className="text-xs text-slate-400">{FACULTY_INFO.englishName}</p>
              </div>
            </div>
            
            <p className="text-sm text-slate-400 leading-relaxed max-w-md">
              {FACULTY_INFO.slogan}. Cổng thông tin hỗ trợ sinh viên công bố công trình nghiên cứu, khảo sát học thuật, chia sẻ biểu mẫu và vinh danh tài năng khoa học giáo dục.
            </p>

            <div className="space-y-2 text-xs text-slate-300 pt-2">
              <div className="flex items-start gap-2.5">
                <MapPin className="w-4 h-4 text-amber-400 shrink-0 mt-0.5" />
                <span>{FACULTY_INFO.address}</span>
              </div>
              <div className="flex items-center gap-2.5">
                <Phone className="w-4 h-4 text-amber-400 shrink-0" />
                <span>{FACULTY_INFO.hotline}</span>
              </div>
              <div className="flex items-center gap-2.5">
                <Mail className="w-4 h-4 text-amber-400 shrink-0" />
                <span>{FACULTY_INFO.email}</span>
              </div>
            </div>
          </div>

          {/* Column 3: Site Map - Pages */}
          <div className="space-y-3">
            <h4 className="text-sm font-semibold text-white tracking-wide uppercase">
              Cổng Chức Năng
            </h4>
            <ul className="space-y-2 text-xs text-slate-400">
              <li>
                <button onClick={() => onNavigate('home')} className="hover:text-amber-400 transition-colors">
                  Trang chủ & Giới thiệu Khoa
                </button>
              </li>
              <li>
                <button onClick={() => onNavigate('activities')} className="hover:text-amber-400 transition-colors">
                  Hoạt động NCKH & Thư viện ảnh
                </button>
              </li>
              <li>
                <button onClick={() => onNavigate('surveys')} className="hover:text-amber-400 transition-colors">
                  Khảo sát NCKH & Đóng góp số liệu
                </button>
              </li>
              <li>
                <button onClick={() => onNavigate('documents')} className="hover:text-amber-400 transition-colors">
                  Văn bản & Biểu mẫu nghiên cứu
                </button>
              </li>
              <li>
                <button onClick={() => onNavigate('commendations')} className="hover:text-amber-400 transition-colors">
                  Bảng vàng Tuyên dương thành tích
                </button>
              </li>
            </ul>
          </div>

          {/* Column 4: Research Archive & Portal */}
          <div className="space-y-3">
            <h4 className="text-sm font-semibold text-white tracking-wide uppercase">
              Học Thuật & Kết Nối
            </h4>
            <ul className="space-y-2 text-xs text-slate-400">
              <li>
                <button onClick={() => onNavigate('library')} className="hover:text-amber-400 transition-colors">
                  Thư viện NCKH Sinh viên
                </button>
              </li>
              <li>
                <button onClick={() => onNavigate('news')} className="hover:text-amber-400 transition-colors">
                  Tin tức & Lịch thi nghiên cứu
                </button>
              </li>
              <li>
                <button onClick={() => onNavigate('contact')} className="hover:text-amber-400 transition-colors">
                  Liên hệ & Đăng ký GVHD
                </button>
              </li>
              <li className="pt-2">
                <a
                  href="https://dspace.edu-univ.vn"
                  target="_blank"
                  rel="noreferrer"
                  className="flex items-center gap-1.5 text-slate-300 hover:text-amber-400 transition-colors"
                >
                  <span>Thư viện số DSpace Trường</span>
                  <ExternalLink className="w-3 h-3" />
                </a>
              </li>
              <li>
                <a
                  href="https://eric.ed.gov"
                  target="_blank"
                  rel="noreferrer"
                  className="flex items-center gap-1.5 text-slate-300 hover:text-amber-400 transition-colors"
                >
                  <span>CSDL Giáo dục ERIC (US)</span>
                  <ExternalLink className="w-3 h-3" />
                </a>
              </li>
            </ul>
          </div>

          {/* Column 5: Academic Ethics & Support */}
          <div className="space-y-3">
            <h4 className="text-sm font-semibold text-white tracking-wide uppercase">
              Liêm Chính Học Thuật
            </h4>
            <p className="text-xs text-slate-400 leading-relaxed">
              Mọi đề tài NCKH sinh viên Khoa KHGD đều tuân thủ chuẩn trích dẫn APA 7th, cam kết tính độc lập và liêm chính trong số liệu nghiên cứu giáo dục.
            </p>
            <div className="pt-2 flex items-center gap-2 text-xs text-emerald-400">
              <ShieldCheck className="w-4 h-4 shrink-0" />
              <span>Kiểm định trùng lặp Turnitin &lt; 20%</span>
            </div>
          </div>
        </div>
      </div>

      {/* Copyright Bar */}
      <div className="border-t border-slate-900 bg-black/40 py-4 px-4 sm:px-8 text-center text-xs text-slate-500">
        <div className="max-w-7xl mx-auto flex flex-col sm:flex-row items-center justify-between gap-2">
          <span>
            © 2026 Khoa Khoa Học Giáo Dục. Bản quyền thuộc về Trường Đại học Sư phạm.
          </span>
          <div className="flex items-center gap-4 text-slate-400">
            <span>Tiêu chuẩn ISO 9001:2015</span>
            <span>·</span>
            <span>Chuẩn kiểm định AUN-QA</span>
          </div>
        </div>
      </div>
    </footer>
  );
};
