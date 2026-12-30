import React, { useEffect, useRef, useState } from 'react';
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
  const menuButtonRef = useRef<HTMLButtonElement>(null);

  useEffect(() => {
    if (!mobileMenuOpen) return;
    const handleKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        e.preventDefault();
        setMobileMenuOpen(false);
        menuButtonRef.current?.focus();
      }
    };
    window.addEventListener('keydown', handleKeyDown);
    return () => window.removeEventListener('keydown', handleKeyDown);
  }, [mobileMenuOpen]);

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
      <a
        href="#main-content"
        className="visually-hidden fixed top-2 left-2 z-50 px-4 py-2 bg-indigo-950 text-white text-sm font-semibold rounded-lg shadow-lg"
      >
        Chuyển đến nội dung chính
      </a>

      {/* Non-Official Personal Project Notice Ribbon */}
      <div className="bg-slate-900 text-slate-200 text-xs px-4 sm:px-8 py-1.5 flex items-center justify-between gap-4 border-b border-slate-800">
        <div className="flex items-center gap-2.5 min-w-0">
          <span className="font-semibold text-amber-400 shrink-0">DỰ ÁN CÁ NHÂN THỬ NGHIỆM</span>
          <span className="text-slate-600 shrink-0" aria-hidden="true">|</span>
          <span className="truncate">Không phải website chính thức của Khoa KHGD / HCMUE</span>
        </div>
        <div className="hidden md:flex items-center gap-3 text-slate-400 shrink-0">
          <span>Dữ liệu công khai là mẫu minh họa</span>
          <span aria-hidden="true">·</span>
          <span>Khảo sát yêu cầu đăng nhập OTP</span>
        </div>
      </div>

      {/* Main Top Bar: 3-Zone Contract */}
      <div className="max-w-7xl mx-auto px-4 sm:px-6 lg:px-8">
        <div className="flex items-center justify-between gap-4 h-18">
          {/* Zone 1: Brand Wordmark */}
          <button
            type="button"
            onClick={() => onNavigate('home')}
            className="flex items-center gap-3 text-left group shrink-0 rounded-lg"
          >
            <div className="w-10 h-10 rounded-lg bg-indigo-950 flex items-center justify-center text-amber-400 shadow-xs group-hover:bg-indigo-900 transition-colors shrink-0">
              <GraduationCap className="w-6 h-6" aria-hidden="true" />
            </div>
            <div>
              <div className="text-base font-bold text-slate-900 tracking-tight leading-tight group-hover:text-indigo-950 transition-colors whitespace-nowrap">
                KHOA KHOA HỌC GIÁO DỤC
              </div>
              <div className="text-[11px] text-slate-500 font-medium tracking-wide whitespace-nowrap">
                CỔNG NCKH MẪU (DỰ ÁN CÁ NHÂN)
              </div>
            </div>
          </button>

          {/* Zone 2: Navigation Links (Desktop) */}
          <nav aria-label="Chính" className="hidden xl:flex items-center gap-1 min-w-0 overflow-x-auto py-1">
            {navItems.map((item) => {
              const isActive = currentPage === item.id;
              return (
                <button
                  type="button"
                  key={item.id}
                  onClick={() => onNavigate(item.id)}
                  aria-current={isActive ? 'page' : undefined}
                  className={`px-3 py-2 text-sm font-medium rounded-md transition-all whitespace-nowrap shrink-0 flex items-center gap-1.5 border-b-2 ${
                    isActive
                      ? 'text-indigo-950 bg-indigo-50 font-semibold border-indigo-900'
                      : 'text-slate-600 hover:text-slate-900 hover:bg-slate-50 border-transparent'
                  }`}
                >
                  {item.label}
                </button>
              );
            })}
          </nav>

          {/* Zone 3: Primary Actions (Search & Auth/Quick Action) */}
          <div className="flex items-center gap-2 shrink-0">
            <button
              type="button"
              onClick={onOpenQuickSearch}
              className="p-2 text-slate-600 hover:text-slate-900 hover:bg-slate-100 rounded-lg transition-colors flex items-center gap-1.5 text-xs font-medium border border-slate-200"
              aria-label="Tìm kiếm đề tài, văn bản (Ctrl K)"
            >
              <Search className="w-4 h-4 text-slate-500" aria-hidden="true" />
              <span className="hidden sm:inline">Tìm kiếm</span>
              <kbd className="hidden md:inline-block ml-0.5 px-1.5 py-0.5 text-[10px] font-mono bg-slate-100 text-slate-500 border border-slate-200 rounded">
                Ctrl K
              </kbd>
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
                type="button"
                onClick={onOpenAuthTestHarness}
                className="px-2.5 sm:px-3 py-1.5 sm:py-2 text-xs font-bold text-indigo-950 bg-amber-400 hover:bg-amber-300 rounded-lg transition-colors flex items-center gap-1.5 shadow-xs shrink-0"
                title="Mở bảng kiểm thử xác thực (chỉ DEV)"
              >
                <ShieldCheck className="w-4 h-4 text-indigo-950" aria-hidden="true" />
                <span className="hidden sm:inline">Test Xác Thực SV</span>
                <span className="sm:hidden">Test SV</span>
              </button>
            )}

            <button
              type="button"
              onClick={onOpenNewSurveyModal}
              className="px-3.5 py-2 text-xs font-medium text-white bg-indigo-950 hover:bg-indigo-900 rounded-lg transition-colors whitespace-nowrap shadow-xs"
            >
              Đăng Khảo Sát
            </button>

            {/* Mobile Menu Toggle */}
            <button
              ref={menuButtonRef}
              type="button"
              onClick={() => setMobileMenuOpen((prev) => !prev)}
              className="xl:hidden p-2 text-slate-600 hover:text-slate-900 hover:bg-slate-100 rounded-lg transition-colors"
              aria-label={mobileMenuOpen ? 'Đóng menu' : 'Mở menu'}
              aria-expanded={mobileMenuOpen}
              aria-controls="mobile-nav-menu"
            >
              {mobileMenuOpen ? (
                <X className="w-5 h-5" aria-hidden="true" />
              ) : (
                <Menu className="w-5 h-5" aria-hidden="true" />
              )}
            </button>
          </div>
        </div>
      </div>

      {/* Secondary desktop sub-navigation for medium screens (between 1024px and 1280px) */}
      <nav aria-label="Phụ" className="hidden lg:flex xl:hidden border-t border-slate-100 bg-slate-50/70 px-6 py-2 overflow-x-auto gap-2">
        {navItems.map((item) => {
          const isActive = currentPage === item.id;
          return (
            <button
              type="button"
              key={item.id}
              onClick={() => onNavigate(item.id)}
              aria-current={isActive ? 'page' : undefined}
              className={`px-2.5 py-1 text-xs font-medium rounded transition-all whitespace-nowrap shrink-0 border-b-2 ${
                isActive
                  ? 'text-indigo-950 bg-white shadow-xs font-semibold border-indigo-900'
                  : 'text-slate-600 hover:text-slate-900 border-transparent'
              }`}
            >
              {item.label}
            </button>
          );
        })}
      </nav>

      {/* Mobile Menu Drawer */}
      {mobileMenuOpen && (
        <nav
          id="mobile-nav-menu"
          aria-label="Di động"
          className="xl:hidden border-t border-slate-200 bg-white shadow-lg"
        >
          <div className="max-w-7xl mx-auto px-4 py-4 space-y-1">
            {navItems.map((item) => {
              const isActive = currentPage === item.id;
              return (
                <button
                  type="button"
                  key={item.id}
                  onClick={() => {
                    onNavigate(item.id);
                    setMobileMenuOpen(false);
                  }}
                  aria-current={isActive ? 'page' : undefined}
                  className={`w-full flex items-center gap-3 px-3.5 py-2.5 text-sm font-medium rounded-lg text-left transition-colors border-l-4 ${
                    isActive
                      ? 'bg-indigo-50 text-indigo-950 font-semibold border-indigo-900'
                      : 'text-slate-700 hover:bg-slate-50 border-transparent'
                  }`}
                >
                  <span className={isActive ? 'text-indigo-950' : 'text-slate-400'} aria-hidden="true">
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
                  type="button"
                  onClick={() => {
                    onOpenAuthTestHarness();
                    setMobileMenuOpen(false);
                  }}
                  className="w-full flex items-center justify-center gap-2 px-3.5 py-2.5 text-xs font-bold rounded-lg text-indigo-950 bg-amber-400 hover:bg-amber-300 transition-colors shadow-xs"
                >
                  <ShieldCheck className="w-4 h-4" aria-hidden="true" />
                  <span>Mở Bảng Test Xác Thực SV (DEV)</span>
                </button>
              </div>
            )}
          </div>
        </nav>
      )}
    </header>
  );
};
