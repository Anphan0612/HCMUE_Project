/**
 * @license
 * SPDX-License-Identifier: Apache-2.0
 */

import React, { useState, useEffect } from 'react';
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
import { AuthTestHarnessModal } from './components/dev/AuthTestHarnessModal';
import { StudentOtpLoginModal } from './components/StudentOtpLoginModal';
import { StudentProfileModal } from './components/StudentProfileModal';
import { AdminAuthModal } from './components/AdminAuthModal';
import { AdminManagementPanel } from './components/AdminManagementPanel';
import { AuthSessionUser, fetchCurrentSession } from './services/auth/authApi';

import { HomePage } from './pages/HomePage';
import { ActivitiesPage } from './pages/ActivitiesPage';
import { SurveysPage } from './pages/SurveysPage';
import { DocumentsPage } from './pages/DocumentsPage';
import { CommendationsPage } from './pages/CommendationsPage';
import { LibraryPage } from './pages/LibraryPage';
import { NewsPage } from './pages/NewsPage';
import { ContactPage } from './pages/ContactPage';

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

  // Smooth scroll to top when changing pages
  useEffect(() => {
    window.scrollTo({ top: 0, behavior: 'smooth' });
  }, [currentPage]);

  // Keyboard shortcut Ctrl+K or Cmd+K for quick search
  useEffect(() => {
    const handleKeyDown = (e: KeyboardEvent) => {
      if ((e.metaKey || e.ctrlKey) && e.key === 'k') {
        e.preventDefault();
        setIsQuickSearchOpen((prev) => !prev);
      }
    };
    window.addEventListener('keydown', handleKeyDown);
    return () => window.removeEventListener('keydown', handleKeyDown);
  }, []);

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
        onNavigate={setCurrentPage}
        onOpenQuickSearch={() => setIsQuickSearchOpen(true)}
        onOpenNewSurveyModal={() => {
          setCurrentPage('surveys');
          setIsNewSurveyModalOpen(true);
        }}
        onOpenAuthTestHarness={() => setIsAuthTestModalOpen(true)}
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
      <main className="flex-1">
        {currentPage === 'home' && (
          <HomePage
            onNavigate={setCurrentPage}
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
        onClose={() => setIsQuickSearchOpen(false)}
        onNavigate={setCurrentPage}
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
          setIsAdminPanelOpen(false);
          setIsAdminAuthModalOpen(true);
        }}
      />

      {/* Auth & Demographic Classification Test Harness Modal */}
      <AuthTestHarnessModal
        isOpen={isAuthTestModalOpen}
        onClose={() => setIsAuthTestModalOpen(false)}
      />

      {/* Footer */}
      <Footer onNavigate={setCurrentPage} />
    </div>
  );
}
