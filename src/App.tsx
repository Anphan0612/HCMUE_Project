/**
 * @license
 * SPDX-License-Identifier: Apache-2.0
 */

import React, { useState, useEffect, useRef, useCallback } from 'react';
import { flushSync } from 'react-dom';
import { PageType, ResearchActivity, ResearchSurvey, AcademicDocument, ResearchThesis, NewsItem } from './types';
import {
  INITIAL_ACTIVITIES,
  INITIAL_SURVEYS,
  INITIAL_DOCUMENTS,
  INITIAL_AWARDS,
  INITIAL_THESES,
  INITIAL_NEWS
} from './data/initialData';

import { Header } from './components/Header';
import { Footer } from './components/Footer';
import { QuickSearchModal } from './components/QuickSearchModal';
import { StudentOtpLoginModal } from './components/StudentOtpLoginModal';
import { StudentProfileModal } from './components/StudentProfileModal';
import { AdminAuthModal } from './components/AdminAuthModal';
import { AdminManagementPanel } from './components/AdminManagementPanel';
import { AuthSessionUser, fetchCurrentSession } from './services/auth/authApi';

const AuthTestHarnessModal = import.meta.env.DEV
  ? React.lazy(() =>
      import('./components/dev/AuthTestHarnessModal').then((m) => ({
        default: m.AuthTestHarnessModal,
      }))
    )
  : null;

import { HomePage } from './pages/HomePage';
import { ActivitiesPage } from './pages/ActivitiesPage';
import { SurveysPage } from './pages/SurveysPage';
import { DocumentsPage } from './pages/DocumentsPage';
import { CommendationsPage } from './pages/CommendationsPage';
import { LibraryPage } from './pages/LibraryPage';
import { NewsPage } from './pages/NewsPage';
import { ContactPage } from './pages/ContactPage';

const PAGE_TITLES: Record<PageType, string> = {
  home: 'Trang chủ | Cổng NCKH Mẫu (Dự án cá nhân)',
  activities: 'Hoạt động NCKH | Cổng NCKH Mẫu (Dự án cá nhân)',
  surveys: 'Khảo sát NCKH | Cổng NCKH Mẫu (Dự án cá nhân)',
  documents: 'Văn bản & Biểu mẫu | Cổng NCKH Mẫu (Dự án cá nhân)',
  commendations: 'Tuyên dương | Cổng NCKH Mẫu (Dự án cá nhân)',
  library: 'Thư viện NCKH | Cổng NCKH Mẫu (Dự án cá nhân)',
  news: 'Tin tức & Sự kiện | Cổng NCKH Mẫu (Dự án cá nhân)',
  contact: 'Liên hệ mẫu | Cổng NCKH Mẫu (Dự án cá nhân)',
};

const IS_DEV = import.meta.env.DEV;

export default function App() {
  const [currentPage, setCurrentPage] = useState<PageType>('home');
  const [activities, setActivities] = useState<ResearchActivity[]>(INITIAL_ACTIVITIES);
  const [surveys, setSurveys] = useState<ResearchSurvey[]>(INITIAL_SURVEYS);
  const [documents, setDocuments] = useState<AcademicDocument[]>(INITIAL_DOCUMENTS);
  const [awards] = useState(INITIAL_AWARDS);
  const [theses, setTheses] = useState<ResearchThesis[]>(INITIAL_THESES);
  const [news] = useState<NewsItem[]>(INITIAL_NEWS);

  // Modals & Session
  const [isQuickSearchOpen, setIsQuickSearchOpen] = useState(false);
  const [isNewSurveyModalOpen, setIsNewSurveyModalOpen] = useState(false);
  const [isAuthTestModalOpen, setIsAuthTestModalOpen] = useState(false);
  const [isOtpLoginModalOpen, setIsOtpLoginModalOpen] = useState(false);
  const [isProfileModalOpen, setIsProfileModalOpen] = useState(false);
  const [isAdminAuthModalOpen, setIsAdminAuthModalOpen] = useState(false);
  const [isAdminPanelOpen, setIsAdminPanelOpen] = useState(false);
  const [sessionUser, setSessionUser] = useState<AuthSessionUser | null>(null);

  const mainRef = useRef<HTMLElement>(null);
  const handleCloseQuickSearch = useCallback(() => setIsQuickSearchOpen(false), []);

  // Restore server-backed HttpOnly cookie session across page reloads (ADR-001 §5)
  useEffect(() => {
    let active = true;
    fetchCurrentSession()
      .then((user) => {
        if (!active) return;
        setSessionUser(user);
        if (user.role === 'ADMIN' && !user.mfaVerified) {
          setIsAdminAuthModalOpen(true);
        }
      })
      .catch(() => {
        if (active) setSessionUser(null);
      });
    return () => {
      active = false;
    };
  }, []);

  // Update document title per view (WCAG 2.4.2) and scroll to top respecting reduced motion
  useEffect(() => {
    document.title = PAGE_TITLES[currentPage];
    const prefersReducedMotion = window.matchMedia?.('(prefers-reduced-motion: reduce)').matches;
    window.scrollTo({ top: 0, behavior: prefersReducedMotion ? 'auto' : 'smooth' });
  }, [currentPage]);

  const handleNavigate = useCallback((page: PageType) => {
    if (page === currentPage) return;

    const focusMain = () => {
      mainRef.current?.focus({ preventScroll: true });
    };

    const doc = document as Document & {
      startViewTransition?: (callback: () => void) => { finished: Promise<void> };
    };
    const prefersReducedMotion = window.matchMedia?.('(prefers-reduced-motion: reduce)').matches;

    if (!doc.startViewTransition || prefersReducedMotion) {
      setCurrentPage(page);
      requestAnimationFrame(focusMain);
      return;
    }

    const transition = doc.startViewTransition(() => {
      flushSync(() => {
        setCurrentPage(page);
      });
    });
    transition.finished.finally(focusMain);
  }, [currentPage]);

  // Keyboard shortcut Ctrl+K or Cmd+K for quick search
  useEffect(() => {
    const handleKeyDown = (e: KeyboardEvent) => {
      if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === 'k') {
        e.preventDefault();
        setIsQuickSearchOpen((prev) => !prev);
      }
    };
    window.addEventListener('keydown', handleKeyDown);
    return () => window.removeEventListener('keydown', handleKeyDown);
  }, []);

  const handleOpenNewSurveyModal = useCallback(() => {
    if (!sessionUser) {
      setCurrentPage('surveys');
      setIsOtpLoginModalOpen(true);
      return;
    }
    if (sessionUser.role === 'ADMIN' && !sessionUser.mfaVerified) {
      setCurrentPage('surveys');
      setIsAdminAuthModalOpen(true);
      return;
    }
    handleNavigate('surveys');
    setIsNewSurveyModalOpen(true);
  }, [handleNavigate, sessionUser]);

  const handleAddActivity = (newAct: ResearchActivity) => {
    setActivities((prev) => [newAct, ...prev]);
  };

  const handleAddSurvey = (newSurvey: ResearchSurvey) => {
    setSurveys((prev) => [newSurvey, ...prev]);
  };

  const handleAnswerSurvey = (surveyId: string) => {
    setSurveys((prev) =>
      prev.map((s) =>
        s.id === surveyId ? { ...s, currentResponses: s.currentResponses + 1 } : s
      )
    );
  };

  const handleDownloadDocument = (docId: string) => {
    setDocuments((prev) =>
      prev.map((d) =>
        d.id === docId ? { ...d, downloadCount: d.downloadCount + 1 } : d
      )
    );
  };

  const handleDownloadThesis = (thesisId: string) => {
    setTheses((prev) =>
      prev.map((t) =>
        t.id === thesisId ? { ...t, downloads: t.downloads + 1 } : t
      )
    );
  };

  return (
    <div className="min-h-screen flex flex-col bg-stone-50 text-slate-900 font-sans">
      {/* Top Navigation */}
      <Header
        currentPage={currentPage}
        onNavigate={handleNavigate}
        onOpenQuickSearch={() => setIsQuickSearchOpen(true)}
        onOpenNewSurveyModal={handleOpenNewSurveyModal}
        onOpenAuthTestHarness={IS_DEV ? () => setIsAuthTestModalOpen(true) : undefined}
        sessionUser={sessionUser}
        onOpenOtpLogin={() => setIsOtpLoginModalOpen(true)}
        onOpenProfileModal={() => setIsProfileModalOpen(true)}
        onOpenAdminPanel={() => {
          if (sessionUser?.role === 'ADMIN' && sessionUser.mfaVerified) {
            setIsAdminPanelOpen(true);
          } else {
            setIsAdminAuthModalOpen(true);
          }
        }}
      />

      {/* Main Content Area */}
      <main id="main-content" ref={mainRef} tabIndex={-1} className="flex-1 focus-visible:outline-none">
        {currentPage === 'home' && (
          <HomePage
            onNavigate={handleNavigate}
            activities={activities}
            documents={documents}
            awards={awards}
            news={news}
          />
        )}

        {currentPage === 'activities' && (
          <ActivitiesPage
            activities={activities}
            onAddActivity={handleAddActivity}
          />
        )}

        {currentPage === 'surveys' && (
          <SurveysPage
            surveys={surveys}
            onAddSurvey={handleAddSurvey}
            onAnswerSurvey={handleAnswerSurvey}
            isCreateModalOpen={isNewSurveyModalOpen}
            setIsCreateModalOpen={setIsNewSurveyModalOpen}
            sessionUser={sessionUser}
            onRequireLogin={() => setIsOtpLoginModalOpen(true)}
            onRequireAdminMfa={() => setIsAdminAuthModalOpen(true)}
            onSessionExpired={(wasAdmin) => {
              setSessionUser(null);
              setIsNewSurveyModalOpen(false);
              if (wasAdmin) {
                setIsAdminPanelOpen(false);
                setIsAdminAuthModalOpen(true);
              } else {
                setIsProfileModalOpen(false);
                setIsOtpLoginModalOpen(true);
              }
            }}
          />
        )}

        {currentPage === 'documents' && (
          <DocumentsPage
            documents={documents}
            onDownloadDocument={handleDownloadDocument}
          />
        )}

        {currentPage === 'commendations' && (
          <CommendationsPage awards={awards} />
        )}

        {currentPage === 'library' && (
          <LibraryPage
            theses={theses}
            onDownloadThesis={handleDownloadThesis}
          />
        )}

        {currentPage === 'news' && (
          <NewsPage news={news} />
        )}

        {currentPage === 'contact' && (
          <ContactPage />
        )}
      </main>

      {/* Global Quick Search Modal */}
      <QuickSearchModal
        isOpen={isQuickSearchOpen}
        onClose={handleCloseQuickSearch}
        onNavigate={handleNavigate}
        theses={theses}
        documents={documents}
        surveys={surveys}
        news={news}
        activities={activities}
      />

      {/* Real Backend OTP Login Modal (S1-05) */}
      <StudentOtpLoginModal
        isOpen={isOtpLoginModalOpen}
        onClose={() => setIsOtpLoginModalOpen(false)}
        sessionUser={sessionUser}
        onAuthenticated={(user) => setSessionUser(user)}
        onSignedOut={() => {
          setSessionUser(null);
          setIsProfileModalOpen(false);
          setIsNewSurveyModalOpen(false);
        }}
      />

      {/* Self-Declared Profile & Research Group Modal (S2-03) */}
      <StudentProfileModal
        isOpen={isProfileModalOpen}
        onClose={() => setIsProfileModalOpen(false)}
        sessionUser={sessionUser}
        onProfileUpdated={(updatedUser) => setSessionUser(updatedUser)}
        onSessionExpired={() => {
          setSessionUser(null);
          setIsProfileModalOpen(false);
          setIsNewSurveyModalOpen(false);
        }}
      />

      {/* Admin Login & MFA/TOTP Modal (S2-04) */}
      <AdminAuthModal
        isOpen={isAdminAuthModalOpen}
        onClose={() => setIsAdminAuthModalOpen(false)}
        sessionUser={sessionUser}
        onSessionUpdated={(user) => setSessionUser(user)}
        onAdminReady={(user) => {
          setSessionUser(user);
          setIsAdminAuthModalOpen(false);
          setIsAdminPanelOpen(true);
        }}
      />

      {/* Admin Account Governance & Audit Log Panel (S2-04) */}
      <AdminManagementPanel
        isOpen={isAdminPanelOpen}
        onClose={() => setIsAdminPanelOpen(false)}
        sessionUser={sessionUser}
        onMfaOrSessionLost={(reason) => {
          if (reason === 'session-expired') {
            setSessionUser(null);
          }
          setIsNewSurveyModalOpen(false);
          setIsAdminPanelOpen(false);
          setIsAdminAuthModalOpen(true);
        }}
      />

      {/* Auth & Demographic Classification Test Harness Modal (DEV only) */}
      {IS_DEV && AuthTestHarnessModal && isAuthTestModalOpen && (
        <React.Suspense fallback={null}>
          <AuthTestHarnessModal
            isOpen={isAuthTestModalOpen}
            onClose={() => setIsAuthTestModalOpen(false)}
          />
        </React.Suspense>
      )}

      {/* Footer */}
      <Footer onNavigate={handleNavigate} />
    </div>
  );
}
