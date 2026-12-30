import React, { useState } from 'react';
import { 
  GraduationCap, 
  Search, 
  Menu, 
  X, 
  BookOpen, 
  FileText, 
  Award, 
  ClipboardCheck, 
  Camera, 
  Newspaper, 
  PhoneCall, 
  Home,
  ShieldCheck,
  UserCheck,
  UserCog,
  LogIn
} from 'lucide-react';
import { PageType } from '../types';
import { AuthSessionUser } from '../services/auth/authApi';

interface HeaderProps {
  currentPage: PageType;
  onNavigate: (page: PageType) => void;
  onOpenQuickSearch: () => void;
  onOpenNewSurveyModal: () => void;
  onOpenAuthTestHarness?: () => void;
  sessionUser?: AuthSessionUser | null;
  onOpenOtpLogin?: () => void;
  onOpenProfileModal?: () => void;
  onOpenAdminPanel?: () => void;
}

export const Header: React.FC<HeaderProps> = ({
  currentPage,
  onNavigate,
  onOpenQuickSearch,
  onOpenNewSurveyModal,
  onOpenAuthTestHarness,
  sessionUser,
  onOpenOtpLogin,
  onOpenProfileModal,
  onOpenAdminPanel,
}) => {
  const [mobileMenuOpen, setMobileMenuOpen] = useState(false);

  const navItems: { id: PageType; label: string; icon: React.ReactNode }[] = [
    { id: 'home', label: 'Trang chủ', icon: <Home className="w-4 h-4" /> },
    { id: 'activities', label: 'Hoạt động NCKH', icon: <Camera className="w-4 h-4" /> },
    { id: 'surveys', label: 'Khảo sát NCKH', icon: <ClipboardCheck className="w-4 h-4" /> },
    { id: 'documents', label: 'Văn bản & Biểu mẫu', icon: <FileText className="w-4 h-4" /> },
    { id: 'commendations', label: 'Tuyên dương', icon: <Award className="w-4 h-4" /> },
    { id: 'library', label: 'Thư viện NCKH', icon: <BookOpen className="w-4 h-4" /> },
    { id: 'news', label: 'Tin tức & Sự kiện', icon: <Newspaper className="w-4 h-4" /> },
    { id: 'contact', label: 'Liên hệ', icon: <PhoneCall className="w-4 h-4" /> },
  ];

  return (
    <header className="sticky top-0 z-40 bg-white border-b border-slate-200 shadow-xs">
      {/* Institutional Top Utility Ribbon */}
      <div className="bg-slate-900 text-slate-300 text-xs px-4 sm:px-8 py-1.5 flex items-center justify-between border-b border-slate-800">
        <div className="flex items-center gap-3 truncate">
          <span className="font-semibold text-amber-400">NCKH KHGD 2025-2026</span>
          <span className="text-slate-600">|</span>
          <span className="truncate">Hạn nộp báo cáo NCKH cấp Trường: 20/05/2026</span>
        </div>
        <div className="hidden md:flex items-center gap-4 text-slate-400 shrink-0">
          <span>Hotline hỗ trợ SV: (024) 3754.7892</span>
          <span>·</span>
          <span>Email: khgd.nckh@edu-univ.vn</span>
        </div>
      </div>

      {/* Main Top Bar: 3-Zone Contract */}
      <div className="max-w-7xl mx-auto px-4 sm:px-6 lg:px-8">
        <div className="flex items-center justify-between gap-6 h-18">
          {/* Zone 1: Brand Wordmark */}
          <button
            onClick={() => onNavigate('home')}
            className="flex items-center gap-3 text-left group shrink-0 focus-visible:outline-none"
          >
            <div className="w-10 h-10 rounded-lg bg-indigo-950 flex items-center justify-center text-amber-400 shadow-xs group-hover:bg-indigo-900 transition-colors shrink-0">
              <GraduationCap className="w-6 h-6" />
            </div>
            <div>
              <div className="text-base font-bold text-slate-900 tracking-tight leading-tight group-hover:text-indigo-950 transition-colors whitespace-nowrap">
                KHOA KHOA HỌC GIÁO DỤC
              </div>
              <div className="text-xs text-slate-500 font-medium tracking-wide whitespace-nowrap">
                CỔNG THÔNG TIN NCKH SINH VIÊN
              </div>
            </div>
          </button>

          {/* Zone 2: Navigation Links (Desktop) */}
          <nav className="hidden xl:flex items-center gap-1 shrink-0 overflow-x-auto py-1">
            {navItems.map((item) => {
              const isActive = currentPage === item.id;
              return (
                <button
                  key={item.id}
                  onClick={() => onNavigate(item.id)}
                  className={`px-3 py-2 text-sm font-medium rounded-md transition-all whitespace-nowrap shrink-0 flex items-center gap-1.5 ${
                    isActive
                      ? 'text-indigo-950 bg-indigo-50 font-semibold'
                      : 'text-slate-600 hover:text-slate-900 hover:bg-slate-50'
                  }`}
                >
                  {item.label}
                </button>
              );
            })}
          </nav>

          {/* Zone 3: Primary Actions (Search & Quick Action) */}
          <div className="flex items-center gap-2 shrink-0">
            <button
              onClick={onOpenQuickSearch}
              className="p-2 text-slate-600 hover:text-slate-900 hover:bg-slate-100 rounded-lg transition-colors flex items-center gap-1.5 text-xs font-medium border border-slate-200"
              title="Tìm kiếm đề tài, văn bản"
            >
              <Search className="w-4 h-4 text-slate-500" />
              <span className="hidden sm:inline">Tìm kiếm</span>
            </button>

            {onOpenOtpLogin && (
              <button
                type="button"
                onClick={onOpenOtpLogin}
                className={`px-2.5 sm:px-3 py-1.5 sm:py-2 text-xs font-semibold rounded-lg transition-colors flex items-center gap-1.5 shadow-xs shrink-0 ${
                  sessionUser
                    ? 'text-emerald-950 bg-emerald-100 hover:bg-emerald-200 border border-emerald-300'
                    : 'text-indigo-950 bg-indigo-50 hover:bg-indigo-100 border border-indigo-200'
                }`}
                title={sessionUser ? `Đã đăng nhập: ${sessionUser.email}` : 'Đăng nhập bằng OTP @student.hcmue.edu.vn'}
              >
                {sessionUser ? (
                  <>
                    <UserCheck className="w-4 h-4 text-emerald-700" aria-hidden="true" />
                    <span className="hidden md:inline max-w-36 truncate">{sessionUser.email}</span>
                    <span className="md:hidden">
                      {sessionUser.role === 'ADMIN' ? 'Phiên Admin' : 'Phiên SV'}
                    </span>
                  </>
                ) : (
                  <>
                    <LogIn className="w-4 h-4 text-indigo-800" aria-hidden="true" />
                    <span className="hidden sm:inline">Đăng nhập SV</span>
                    <span className="sm:hidden">OTP</span>
                  </>
                )}
              </button>
            )}

            {sessionUser && sessionUser.role !== 'ADMIN' && onOpenProfileModal && (
              <button
                type="button"
                onClick={onOpenProfileModal}
                className="px-2.5 sm:px-3 py-1.5 sm:py-2 text-xs font-semibold text-indigo-950 bg-indigo-50 hover:bg-indigo-100 border border-indigo-200 rounded-lg transition-colors flex items-center gap-1.5 shadow-xs shrink-0"
                title="Cập nhật hồ sơ tự khai và nhóm nghiên cứu"
              >
                <UserCog className="w-4 h-4 text-indigo-800" aria-hidden="true" />
                <span className="hidden sm:inline">Hồ sơ &amp; Nhóm</span>
              </button>
            )}

            {onOpenAdminPanel && (
              <button
                type="button"
                onClick={onOpenAdminPanel}
                className="px-2.5 py-1.5 text-xs font-semibold text-slate-700 bg-slate-100 hover:bg-slate-200 border border-slate-300 rounded-lg transition-colors flex items-center gap-1.5 shrink-0"
                title="Cổng quản trị và xác thực MFA/TOTP"
              >
                <ShieldCheck className="w-3.5 h-3.5 text-slate-700" aria-hidden="true" />
                <span className="hidden sm:inline">
                  {sessionUser?.role === 'ADMIN' ? 'Quản trị' : 'Admin'}
                </span>
              </button>
            )}

            {onOpenAuthTestHarness && (
              <button
                onClick={onOpenAuthTestHarness}
                className="px-2.5 sm:px-3 py-1.5 sm:py-2 text-xs font-bold text-indigo-950 bg-amber-400 hover:bg-amber-300 rounded-lg transition-colors flex items-center gap-1.5 shadow-xs shrink-0"
                title="Mở bảng kiểm thử xác thực sinh viên HCMUE"
              >
                <ShieldCheck className="w-4 h-4 text-indigo-950" />
                <span className="hidden sm:inline">Test Xác Thực SV</span>
                <span className="sm:hidden">Test SV</span>
              </button>
            )}

            <button
              onClick={onOpenNewSurveyModal}
              className="px-3.5 py-2 text-xs font-medium text-white bg-indigo-950 hover:bg-indigo-900 rounded-lg transition-colors whitespace-nowrap shadow-xs"
            >
              Đăng Khảo Sát
            </button>

            {/* Mobile Menu Toggle */}
            <button
              onClick={() => setMobileMenuOpen(!mobileMenuOpen)}
              className="xl:hidden p-2 text-slate-600 hover:text-slate-900 hover:bg-slate-100 rounded-lg transition-colors"
              aria-label="Mở menu"
            >
              {mobileMenuOpen ? <X className="w-5 h-5" /> : <Menu className="w-5 h-5" />}
            </button>
          </div>
        </div>
      </div>

      {/* Secondary desktop sub-navigation for medium screens (between 1024px and 1280px) */}
      <div className="hidden lg:flex xl:hidden border-t border-slate-100 bg-slate-50/70 px-6 py-2 overflow-x-auto gap-2">
        {navItems.map((item) => {
          const isActive = currentPage === item.id;
          return (
            <button
              key={item.id}
              onClick={() => onNavigate(item.id)}
              className={`px-2.5 py-1 text-xs font-medium rounded transition-all whitespace-nowrap shrink-0 ${
                isActive
                  ? 'text-indigo-950 bg-white shadow-xs font-semibold'
                  : 'text-slate-600 hover:text-slate-900'
              }`}
            >
              {item.label}
            </button>
          );
        })}
      </div>

      {/* Mobile Menu Drawer */}
      {mobileMenuOpen && (
        <div className="xl:hidden border-t border-slate-200 bg-white shadow-lg animate-in fade-in slide-in-from-top-2">
          <div className="max-w-7xl mx-auto px-4 py-4 space-y-1">
            {navItems.map((item) => {
              const isActive = currentPage === item.id;
              return (
                <button
                  key={item.id}
                  onClick={() => {
                    onNavigate(item.id);
                    setMobileMenuOpen(false);
                  }}
                  className={`w-full flex items-center gap-3 px-3.5 py-2.5 text-sm font-medium rounded-lg text-left transition-colors ${
                    isActive
                      ? 'bg-indigo-50 text-indigo-950 font-semibold'
                      : 'text-slate-700 hover:bg-slate-50'
                  }`}
                >
                  <span className={isActive ? 'text-indigo-950' : 'text-slate-400'}>
                    {item.icon}
                  </span>
                  <span>{item.label}</span>
                </button>
              );
            })}

            {onOpenOtpLogin && (
              <div className="pt-2 border-t border-slate-100 space-y-2">
                <button
                  type="button"
                  onClick={() => {
                    onOpenOtpLogin();
                    setMobileMenuOpen(false);
                  }}
                  className={`w-full flex items-center justify-center gap-2 px-3.5 py-2.5 text-xs font-semibold rounded-lg transition-colors shadow-xs ${
                    sessionUser
                      ? 'text-emerald-950 bg-emerald-100 hover:bg-emerald-200 border border-emerald-300'
                      : 'text-indigo-950 bg-indigo-50 hover:bg-indigo-100 border border-indigo-200'
                  }`}
                >
                  {sessionUser ? (
                    <>
                      <UserCheck className="w-4 h-4 text-emerald-700" aria-hidden="true" />
                      <span className="truncate">{sessionUser.email}</span>
                    </>
                  ) : (
                    <>
                      <LogIn className="w-4 h-4 text-indigo-800" aria-hidden="true" />
                      <span>Đăng nhập OTP Sinh viên</span>
                    </>
                  )}
                </button>
                {sessionUser && sessionUser.role !== 'ADMIN' && onOpenProfileModal && (
                  <button
                    type="button"
                    onClick={() => {
                      onOpenProfileModal();
                      setMobileMenuOpen(false);
                    }}
                    className="w-full flex items-center justify-center gap-2 px-3.5 py-2.5 text-xs font-semibold rounded-lg text-indigo-950 bg-indigo-50 hover:bg-indigo-100 border border-indigo-200 transition-colors shadow-xs"
                  >
                    <UserCog className="w-4 h-4 text-indigo-800" aria-hidden="true" />
                    <span>Hồ sơ tự khai &amp; Nhóm NCKH</span>
                  </button>
                )}
              </div>
            )}

            {onOpenAdminPanel && (
              <div className="pt-2 border-t border-slate-100">
                <button
                  type="button"
                  onClick={() => {
                    onOpenAdminPanel();
                    setMobileMenuOpen(false);
                  }}
                  className="w-full flex items-center justify-center gap-2 px-3.5 py-2.5 text-xs font-semibold rounded-lg text-slate-800 bg-slate-100 hover:bg-slate-200 border border-slate-300 transition-colors shadow-xs"
                >
                  <ShieldCheck className="w-4 h-4 text-slate-700" aria-hidden="true" />
                  <span>Cổng quản trị &amp; MFA/TOTP</span>
                </button>
              </div>
            )}

            {onOpenAuthTestHarness && (
              <div className="pt-2 border-t border-slate-100">
                <button
                  onClick={() => {
                    onOpenAuthTestHarness();
                    setMobileMenuOpen(false);
                  }}
                  className="w-full flex items-center justify-center gap-2 px-3.5 py-2.5 text-xs font-bold rounded-lg text-indigo-950 bg-amber-400 hover:bg-amber-300 transition-colors shadow-xs"
                >
                  <ShieldCheck className="w-4 h-4" />
                  <span>Mở Bảng Test Xác Thực SV (Option A, B, C, E)</span>
                </button>
              </div>
            )}
          </div>
        </div>
      )}
    </header>
  );
};
