import React, { useState, useMemo, useRef, useEffect, useId, useCallback } from 'react';
import { Search, X, FileText, BookOpen, ClipboardCheck, Newspaper, ArrowRight, Camera } from 'lucide-react';
import { PageType, ResearchThesis, AcademicDocument, ResearchSurvey, NewsItem, ResearchActivity } from '../types';

let supportsDisplayTransitionCache: boolean | undefined;

function canTransitionDisplay(): boolean {
  if (supportsDisplayTransitionCache !== undefined) return supportsDisplayTransitionCache;
  if (typeof window === 'undefined' || !window.CSS?.supports?.('transition-behavior', 'allow-discrete') || !document.body) {
    return false;
  }
  const probe = document.createElement('div');
  probe.style.cssText = 'transition: display 1s allow-discrete !important; display: block;';
  document.body.appendChild(probe);
  getComputedStyle(probe).display;
  probe.style.display = 'none';
  supportsDisplayTransitionCache = getComputedStyle(probe).display === 'block';
  probe.remove();
  return supportsDisplayTransitionCache;
}

function supportsTopLayerExit(): boolean {
  return typeof window !== 'undefined' && Boolean(window.CSS?.supports?.('overlay', 'auto')) && canTransitionDisplay();
}

function isOutsideDialog(e: PointerEvent, dialog: HTMLDialogElement): boolean {
  const rect = dialog.getBoundingClientRect();
  return e.clientX < rect.left || e.clientX > rect.right || e.clientY < rect.top || e.clientY > rect.bottom;
}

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
  const dialogRef = useRef<HTMLDialogElement>(null);
  const inputRef = useRef<HTMLInputElement>(null);
  const titleId = useId();
  const inputId = useId();

  const closeDialogWithAnimation = useCallback(async () => {
    const dialog = dialogRef.current;
    if (!dialog || !dialog.open) return;

    if (!supportsTopLayerExit()) {
      dialog.setAttribute('data-closing', '');
      const animations = dialog.getAnimations({ subtree: true });
      if (animations.length > 0) {
        await Promise.race([
          Promise.allSettled(animations.map((a) => a.finished)),
          new Promise((resolve) => setTimeout(resolve, 400)),
        ]);
      }
      if (!dialog.hasAttribute('data-closing')) return;
      dialog.removeAttribute('data-closing');
    }

    if (dialog.open) {
      dialog.close();
    }
  }, []);

  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog) return;

    if (isOpen) {
      dialog.removeAttribute('data-closing');
      if (!dialog.open) {
        dialog.showModal();
      }
      inputRef.current?.focus();
    } else if (dialog.open) {
      void closeDialogWithAnimation();
    }
  }, [isOpen, closeDialogWithAnimation]);

  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog) return;

    const handleClose = () => {
      dialog.returnValue = '';
      dialog.removeAttribute('data-closing');
      onClose();
    };

    const handleCancel = (event: Event) => {
      if (!supportsTopLayerExit()) {
        event.preventDefault();
        void closeDialogWithAnimation();
      }
    };

    dialog.addEventListener('close', handleClose);
    dialog.addEventListener('cancel', handleCancel);

    // Fallback light-dismiss for browsers without native closedby support (e.g. Safari)
    let cleanupOutside: (() => void) | undefined;
    if (typeof HTMLDialogElement !== 'undefined' && !('closedBy' in HTMLDialogElement.prototype)) {
      let pressedOutside = false;
      const onPointerDown = (e: PointerEvent) => {
        pressedOutside = isOutsideDialog(e, dialog);
      };
      const onPointerUp = (e: PointerEvent) => {
        if (pressedOutside && isOutsideDialog(e, dialog)) {
          void closeDialogWithAnimation();
        }
        pressedOutside = false;
      };
      dialog.addEventListener('pointerdown', onPointerDown);
      dialog.addEventListener('pointerup', onPointerUp);
      cleanupOutside = () => {
        dialog.removeEventListener('pointerdown', onPointerDown);
        dialog.removeEventListener('pointerup', onPointerUp);
      };
    }

    return () => {
      dialog.removeEventListener('close', handleClose);
      dialog.removeEventListener('cancel', handleCancel);
      cleanupOutside?.();
    };
  }, [onClose, closeDialogWithAnimation]);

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
          icon: <BookOpen className="w-4 h-4 text-indigo-600" aria-hidden="true" />,
          meta: `Năm ${t.year} · Tác giả: ${t.authors.join(', ')}`,
        });
      }
    });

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
          icon: <FileText className="w-4 h-4 text-emerald-600" aria-hidden="true" />,
          meta: `${d.code} · ${d.issuer} · Ban hành ${d.issuedDate}`,
        });
      }
    });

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
          icon: <ClipboardCheck className="w-4 h-4 text-amber-600" aria-hidden="true" />,
          meta: `Nhóm: ${s.teamName} · Đã thu thập ${s.currentResponses}/${s.targetResponses} mẫu`,
        });
      }
    });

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
          icon: <Newspaper className="w-4 h-4 text-rose-600" aria-hidden="true" />,
          meta: `Ngày đăng: ${n.publishedDate}`,
        });
      }
    });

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
          icon: <Camera className="w-4 h-4 text-cyan-600" aria-hidden="true" />,
          meta: `${a.date} · ${a.location}`,
        });
      }
    });

    return results.slice(0, 8);
  }, [query, theses, documents, surveys, news, activities]);

  return (
    <dialog
      ref={dialogRef}
      aria-labelledby={titleId}
      {...({ closedby: 'any' } as Record<string, string>)}
      className="app-dialog mx-auto mt-20 mb-auto w-[calc(100%-2rem)] max-w-2xl bg-white rounded-xl shadow-2xl border border-slate-200 p-0 overflow-hidden"
    >
      <h2 id={titleId} className="visually-hidden">
        Tìm kiếm nhanh trên Cổng NCKH mẫu
      </h2>

      {/* Search Input Bar */}
      <div className="relative flex items-center px-4 py-3.5 border-b border-slate-200">
        <Search className="w-5 h-5 text-slate-400 shrink-0 mr-3" aria-hidden="true" />
        <label htmlFor={inputId} className="visually-hidden">
          Từ khóa tìm kiếm
        </label>
        <input
          ref={inputRef}
          id={inputId}
          type="search"
          value={query}
          onChange={(e) => setQuery(e.target.value)}
          placeholder="Tìm kiếm đề tài mẫu, biểu mẫu, khảo sát, tin tức..."
          className="w-full text-sm text-slate-900 placeholder-slate-500 rounded-md"
        />
        {query && (
          <button
            type="button"
            onClick={() => {
              setQuery('');
              inputRef.current?.focus();
            }}
            className="text-xs text-slate-600 hover:text-slate-900 px-2 py-1 mr-1 rounded"
          >
            Xóa
          </button>
        )}
        <button
          type="button"
          onClick={() => void closeDialogWithAnimation()}
          aria-label="Đóng tìm kiếm"
          className="p-1.5 rounded-md text-slate-500 hover:text-slate-800 hover:bg-slate-100 transition-colors"
        >
          <X className="w-5 h-5" aria-hidden="true" />
        </button>
      </div>

      {/* Live region announcing result count for assistive technologies */}
      <div className="visually-hidden" aria-live="polite" aria-atomic="true">
        {query.trim()
          ? searchResults.length > 0
            ? `Tìm thấy ${searchResults.length} kết quả cho ${query.trim()}`
            : `Không tìm thấy kết quả cho ${query.trim()}`
          : ''}
      </div>

      {/* Search Results Area */}
      <div className="max-h-96 overflow-y-auto p-3">
        {!query.trim() ? (
          <div className="py-8 text-center text-xs text-slate-500 space-y-2">
            <p>Nhập từ khóa như: "Lớp học đảo ngược", "Thuyết minh Mẫu 01", "AI", "Euréka", "Tâm lý"...</p>
            <div className="flex flex-wrap justify-center gap-1.5 pt-2">
              {['Mẫu 01', 'Flipped Classroom', 'APA 7th', 'Bảo vệ đề tài', 'Euréka', 'Quy chế NCKH'].map((tag) => (
                <button
                  type="button"
                  key={tag}
                  onClick={() => setQuery(tag)}
                  className="px-2.5 py-1 bg-slate-100 hover:bg-slate-200 text-slate-700 text-xs rounded transition-colors"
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
          <ul className="space-y-1">
            {searchResults.map((res) => (
              <li key={`${res.page}-${res.id}`}>
                <button
                  type="button"
                  onClick={() => {
                    const targetPage = res.page;
                    void closeDialogWithAnimation().then(() => {
                      onNavigate(targetPage);
                    });
                  }}
                  className="w-full text-left p-2.5 rounded-lg hover:bg-indigo-50/70 border border-transparent hover:border-indigo-100 transition-all flex items-start justify-between gap-3 group"
                >
                  <div className="flex items-start gap-3">
                    <div className="p-2 bg-slate-100 group-hover:bg-white rounded-md shrink-0 mt-0.5" aria-hidden="true">
                      {res.icon}
                    </div>
                    <div>
                      <div className="text-xs font-semibold text-indigo-900/80 mb-0.5">
                        {res.typeLabel} · {res.category}
                      </div>
                      <h2 className="text-sm font-medium text-slate-900 group-hover:text-indigo-950 line-clamp-1">
                        {res.title}
                      </h2>
                      <p className="text-xs text-slate-500 mt-0.5">{res.meta}</p>
                    </div>
                  </div>
                  <ArrowRight className="w-4 h-4 text-slate-400 group-hover:text-indigo-700 shrink-0 mt-2 transition-transform group-hover:translate-x-0.5" aria-hidden="true" />
                </button>
              </li>
            ))}
          </ul>
        )}
      </div>

      {/* Modal Footer Note */}
      <div className="bg-slate-50 px-4 py-2 text-xs text-slate-500 border-t border-slate-200 flex justify-between items-center gap-3">
        <span>Tìm kiếm dữ liệu mẫu trên Cổng NCKH thử nghiệm</span>
        <span className="shrink-0">
          Nhấn <kbd className="px-1.5 py-0.5 bg-white border border-slate-200 rounded text-[11px] font-mono text-slate-600">ESC</kbd> hoặc bấm ngoài để đóng
        </span>
      </div>
    </dialog>
  );
};
