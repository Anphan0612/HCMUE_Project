import React, { useCallback, useEffect, useId, useRef, useState } from 'react';
import {
  AlertTriangle,
  ArrowLeft,
  CheckCircle2,
  ClipboardCheck,
  ExternalLink,
  Info,
  Loader2,
  Save,
  Send,
  ShieldCheck,
  Wallet,
  X,
} from 'lucide-react';
import { AuthApiError } from '../services/auth/authApi';
import { fetchMyGroups, type ResearchGroup } from '../services/user/profileApi';
import { ExternalFormGuidanceCard } from './ExternalFormGuidanceCard';
import {
  createSurveyDraft,
  fetchActivePricing,
  fetchMyWallet,
  requestPricingQuote,
  submitSurveyForApproval,
  updateSurveyDraft,
  type BackendSurvey,
  type PricingQuoteData,
  type PublicPricingConfig,
  type SurveyDraftPayload,
  type WalletSummaryData,
} from '../services/survey/surveyApi';
import {
  SURVEY_LIMITS,
  computeIntegerVndQuotePreview,
  formatVnd,
  toLocalDateTimeInputValue,
  validateSurveyDraft,
  validateSurveyForSubmission,
  type SurveyFieldErrors,
  type SurveyFormInput,
} from '../services/survey/surveyValidation';

export type SurveyDraftModalMode = 'create' | 'edit' | 'submit';

interface SurveyDraftModalProps {
  isOpen: boolean;
  mode: SurveyDraftModalMode;
  initialSurvey: BackendSurvey | null;
  onClose: () => void;
  onSaved: (survey: BackendSurvey, message: string) => void;
  onSessionExpired?: () => void;
}

const EMPTY_FORM: SurveyFormInput = {
  title: '',
  description: '',
  researchPurpose: '',
  consentText: '',
  externalFormUrl: '',
  durationMinutes: '5',
  targetResponses: '30',
  researchGroupId: '',
  targetFaculty: '',
  targetMajor: '',
  targetAcademicYear: '',
  targetBatch: '',
  deadlineLocal: '',
  secretCompletionCode: '',
};

function surveyToFormInput(survey: BackendSurvey): SurveyFormInput {
  return {
    title: survey.title,
    description: survey.description ?? '',
    researchPurpose: survey.researchPurpose ?? '',
    consentText: survey.consentText ?? '',
    externalFormUrl: survey.externalFormUrl,
    durationMinutes: String(survey.durationMinutes),
    targetResponses: String(survey.targetResponses),
    researchGroupId: survey.researchGroupId != null ? String(survey.researchGroupId) : '',
    targetFaculty: survey.targetFaculty ?? '',
    targetMajor: survey.targetMajor ?? '',
    targetAcademicYear: survey.targetAcademicYear != null ? String(survey.targetAcademicYear) : '',
    targetBatch: survey.targetBatch != null ? String(survey.targetBatch) : '',
    deadlineLocal: toLocalDateTimeInputValue(survey.deadlineAt),
    secretCompletionCode: survey.secretCompletionCode ?? '',
  };
}

function toOptionalTrimmed(value: string): string | null {
  const trimmed = value.trim();
  return trimmed === '' ? null : trimmed;
}

function buildPayload(
  form: SurveyFormInput,
  initialDeadlineLocal: string,
  initialDeadlineIso: string | null
): SurveyDraftPayload {
  const trimmedDeadline = form.deadlineLocal.trim();
  const deadlineIso = !trimmedDeadline
    ? null
    : trimmedDeadline === initialDeadlineLocal && initialDeadlineIso
      ? initialDeadlineIso
      : new Date(trimmedDeadline).toISOString();
  return {
    title: form.title.trim(),
    description: toOptionalTrimmed(form.description),
    researchPurpose: toOptionalTrimmed(form.researchPurpose),
    consentText: toOptionalTrimmed(form.consentText),
    externalFormUrl: form.externalFormUrl.trim(),
    durationMinutes: Number(form.durationMinutes.trim()),
    targetResponses: Number(form.targetResponses.trim()),
    researchGroupId: form.researchGroupId.trim() ? Number(form.researchGroupId) : null,
    targetFaculty: toOptionalTrimmed(form.targetFaculty),
    targetMajor: toOptionalTrimmed(form.targetMajor),
    targetAcademicYear: form.targetAcademicYear.trim() ? Number(form.targetAcademicYear) : null,
    targetBatch: form.targetBatch.trim() ? Number(form.targetBatch) : null,
    deadlineAt: deadlineIso,
    secretCompletionCode: toOptionalTrimmed(form.secretCompletionCode),
  };
}

export const SurveyDraftModal: React.FC<SurveyDraftModalProps> = ({
  isOpen,
  mode,
  initialSurvey,
  onClose,
  onSaved,
  onSessionExpired,
}) => {
  const dialogRef = useRef<HTMLDialogElement>(null);
  const titleHeadingId = useId();
  const fieldIds = {
    group: useId(),
    title: useId(),
    description: useId(),
    purpose: useId(),
    consent: useId(),
    url: useId(),
    urlHelp: useId(),
    duration: useId(),
    responses: useId(),
    faculty: useId(),
    major: useId(),
    year: useId(),
    deadline: useId(),
    secretCode: useId(),
    confirmCheckbox: useId(),
  };

  const quoteRequestSeqRef = useRef(0);
  const isMountedAndOpenRef = useRef(false);
  const initialDeadlineLocalRef = useRef('');
  const initialDeadlineIsoRef = useRef<string | null>(null);

  const [step, setStep] = useState<'form' | 'confirm'>('form');
  const [form, setForm] = useState<SurveyFormInput>(EMPTY_FORM);
  const [draftRecord, setDraftRecord] = useState<BackendSurvey | null>(null);
  const [errors, setErrors] = useState<SurveyFieldErrors>({});
  const [serverError, setServerError] = useState<string | null>(null);
  const [quoteError, setQuoteError] = useState<string | null>(null);
  const [quoteChangedNotice, setQuoteChangedNotice] = useState<string | null>(null);
  const [isLoadingMeta, setIsLoadingMeta] = useState(false);
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [isQuoting, setIsQuoting] = useState(false);
  const [consentConfirmed, setConsentConfirmed] = useState(false);

  const [pricingConfig, setPricingConfig] = useState<PublicPricingConfig | null>(null);
  const [groups, setGroups] = useState<ResearchGroup[]>([]);
  const [wallet, setWallet] = useState<WalletSummaryData | null>(null);
  const [serverQuote, setServerQuote] = useState<PricingQuoteData | null>(null);

  const handleAuthError = useCallback(
    (err: unknown): boolean => {
      if (err instanceof AuthApiError && err.status === 401 && onSessionExpired) {
        onSessionExpired();
        return true;
      }
      return false;
    },
    [onSessionExpired]
  );

  // Sync native <dialog>
  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog) return;
    if (isOpen) {
      if (!dialog.open) dialog.showModal();
    } else if (dialog.open) {
      dialog.close();
    }
  }, [isOpen]);

  const refreshServerQuote = useCallback(
    async (durationMinutes: number, targetResponses: number): Promise<PricingQuoteData | null> => {
      const seq = ++quoteRequestSeqRef.current;
      setIsQuoting(true);
      setQuoteError(null);
      try {
        const quote = await requestPricingQuote(durationMinutes, targetResponses);
        if (!isMountedAndOpenRef.current || seq !== quoteRequestSeqRef.current) {
          return null;
        }
        setServerQuote(quote);
        return quote;
      } catch (err) {
        if (!isMountedAndOpenRef.current || seq !== quoteRequestSeqRef.current) {
          return null;
        }
        if (handleAuthError(err)) return null;
        setServerQuote(null);
        setQuoteError(
          err instanceof Error
            ? err.message
            : 'Không thể lấy báo giá chính thức từ máy chủ. Vui lòng thử lại.'
        );
        return null;
      } finally {
        if (isMountedAndOpenRef.current && seq === quoteRequestSeqRef.current) {
          setIsQuoting(false);
        }
      }
    },
    [handleAuthError]
  );

  // Reset state & load pricing/groups/wallet in parallel on open
  useEffect(() => {
    if (!isOpen) {
      isMountedAndOpenRef.current = false;
      quoteRequestSeqRef.current += 1;
      return;
    }
    let cancelled = false;
    isMountedAndOpenRef.current = true;
    quoteRequestSeqRef.current += 1;

    setErrors({});
    setServerError(null);
    setQuoteError(null);
    setQuoteChangedNotice(null);
    setConsentConfirmed(false);
    setServerQuote(null);
    setPricingConfig(null);
    setIsQuoting(false);
    setIsLoadingMeta(true);

    const mapped = initialSurvey ? surveyToFormInput(initialSurvey) : EMPTY_FORM;
    initialDeadlineLocalRef.current = mapped.deadlineLocal;
    initialDeadlineIsoRef.current = initialSurvey?.deadlineAt ?? null;

    if (initialSurvey) {
      setDraftRecord(initialSurvey);
      setForm(mapped);
      if (mode === 'submit') {
        const submitErrors = validateSurveyForSubmission(mapped);
        if (Object.keys(submitErrors).length > 0) {
          setErrors(submitErrors);
          setStep('form');
        } else {
          setStep('confirm');
        }
      } else {
        setStep('form');
      }
    } else {
      setDraftRecord(null);
      setForm(EMPTY_FORM);
      setStep('form');
    }

    Promise.all([fetchActivePricing(), fetchMyGroups(), fetchMyWallet()])
      .then(async ([pricing, myGroups, myWallet]) => {
        if (cancelled) return;
        setPricingConfig(pricing);
        setGroups(myGroups);
        setWallet(myWallet);

        if (initialSurvey && mode === 'submit') {
          const submitErrors = validateSurveyForSubmission(mapped, pricing.tierLMaxMinutes);
          if (Object.keys(submitErrors).length > 0) {
            setErrors(submitErrors);
            setStep('form');
          } else {
            await refreshServerQuote(initialSurvey.durationMinutes, initialSurvey.targetResponses);
          }
        }
      })
      .catch((err) => {
        if (cancelled) return;
        if (handleAuthError(err)) return;
        const msg = err instanceof Error ? err.message : 'Không thể tải cấu hình bảng giá hoặc ví.';
        setServerError(msg);
        setQuoteError(msg);
      })
      .finally(() => {
        if (!cancelled) setIsLoadingMeta(false);
      });

    return () => {
      cancelled = true;
      isMountedAndOpenRef.current = false;
      quoteRequestSeqRef.current += 1;
    };
  }, [isOpen, mode, initialSurvey, handleAuthError, refreshServerQuote]);

  const quotePreview = computeIntegerVndQuotePreview(
    pricingConfig,
    form.durationMinutes,
    form.targetResponses
  );

  // Refresh authoritative server quote only while editing form (debounced)
  useEffect(() => {
    if (!isOpen || step !== 'form' || !pricingConfig) return;
    if (!quotePreview) {
      quoteRequestSeqRef.current += 1;
      setServerQuote(null);
      setQuoteError(null);
      setIsQuoting(false);
      return;
    }
    const duration = Number(form.durationMinutes.trim());
    const targetResponses = Number(form.targetResponses.trim());
    const timer = setTimeout(() => {
      void refreshServerQuote(duration, targetResponses);
    }, 220);
    return () => clearTimeout(timer);
  }, [
    isOpen,
    step,
    pricingConfig,
    form.durationMinutes,
    form.targetResponses,
    quotePreview !== null,
    refreshServerQuote,
  ]);

  const updateField = <K extends keyof SurveyFormInput>(key: K, value: SurveyFormInput[K]) => {
    setForm((prev) => ({ ...prev, [key]: value }));
    setErrors((prev) => (prev[key] ? { ...prev, [key]: undefined } : prev));
    setServerError(null);
    if (key === 'durationMinutes' || key === 'targetResponses') {
      quoteRequestSeqRef.current += 1;
      setServerQuote(null);
      setQuoteError(null);
      setIsQuoting(false);
    }
  };

  const tierLMax = pricingConfig?.tierLMaxMinutes ?? SURVEY_LIMITS.DURATION_MAX;

  const handleSaveDraft = async (e: React.FormEvent) => {
    e.preventDefault();
    setServerError(null);
    setQuoteChangedNotice(null);

    const validationErrors = validateSurveyDraft(form, tierLMax);
    if (Object.keys(validationErrors).length > 0) {
      setErrors(validationErrors);
      return;
    }

    setIsSubmitting(true);
    try {
      const payload = buildPayload(
        form,
        initialDeadlineLocalRef.current,
        initialDeadlineIsoRef.current
      );
      const result = draftRecord
        ? await updateSurveyDraft(draftRecord.id, payload)
        : await createSurveyDraft(payload);
      setDraftRecord(result.survey);
      onSaved(result.survey, result.message);
      onClose();
    } catch (err) {
      if (handleAuthError(err)) return;
      setServerError(err instanceof Error ? err.message : 'Không thể lưu bản nháp khảo sát.');
    } finally {
      setIsSubmitting(false);
    }
  };

  const handlePrepareSubmit = async () => {
    setServerError(null);
    setQuoteError(null);
    setQuoteChangedNotice(null);

    const validationErrors = validateSurveyForSubmission(form, tierLMax);
    if (Object.keys(validationErrors).length > 0) {
      setErrors(validationErrors);
      return;
    }

    setIsSubmitting(true);
    try {
      const payload = buildPayload(
        form,
        initialDeadlineLocalRef.current,
        initialDeadlineIsoRef.current
      );
      const result = draftRecord
        ? await updateSurveyDraft(draftRecord.id, payload)
        : await createSurveyDraft(payload);
      setDraftRecord(result.survey);
      initialDeadlineLocalRef.current = toLocalDateTimeInputValue(result.survey.deadlineAt);
      initialDeadlineIsoRef.current = result.survey.deadlineAt;
      onSaved(result.survey, result.message);

      const freshQuote = await refreshServerQuote(
        result.survey.durationMinutes,
        result.survey.targetResponses
      );
      if (!freshQuote) {
        setServerError('Bản nháp đã được lưu nhưng không thể lấy báo giá mới nhất từ máy chủ. Vui lòng thử lại.');
        return;
      }
      setConsentConfirmed(false);
      setStep('confirm');
    } catch (err) {
      if (handleAuthError(err)) return;
      setServerError(err instanceof Error ? err.message : 'Không thể chuẩn bị gửi duyệt khảo sát.');
    } finally {
      setIsSubmitting(false);
    }
  };

  const handleConfirmSubmitForApproval = async () => {
    if (!draftRecord || !serverQuote) return;
    if (!consentConfirmed) {
      setServerError('Vui lòng tick xác nhận thông tin nghiên cứu và số tiền cần tạm giữ trước khi gửi duyệt.');
      return;
    }

    setServerError(null);
    setQuoteError(null);
    setQuoteChangedNotice(null);
    setIsSubmitting(true);
    try {
      const result = await submitSurveyForApproval(draftRecord.id, {
        confirmedPricingConfigVersion: serverQuote.pricingConfigVersion,
        confirmedTotalBudgetVnd: serverQuote.totalBudget,
        consentDisclaimerConfirmed: true,
      });
      onSaved(result.survey, result.message);
      onClose();
    } catch (err) {
      if (handleAuthError(err)) return;
      if (err instanceof AuthApiError && err.errorCode === 'QUOTE_CHANGED') {
        const seq = ++quoteRequestSeqRef.current;
        setConsentConfirmed(false);
        try {
          const [newPricing, newQuote] = await Promise.all([
            fetchActivePricing(),
            requestPricingQuote(draftRecord.durationMinutes, draftRecord.targetResponses),
          ]);
          if (!isMountedAndOpenRef.current || seq !== quoteRequestSeqRef.current) {
            return;
          }
          setPricingConfig(newPricing);
          setServerQuote(newQuote);
          setQuoteChangedNotice(
            `Bảng giá vừa cập nhật lên phiên bản v${newQuote.pricingConfigVersion} — tổng ngân sách cần tạm giữ mới là ${formatVnd(newQuote.totalBudget)}. Vui lòng kiểm tra và xác nhận lại.`
          );
        } catch (refreshErr) {
          if (!isMountedAndOpenRef.current || seq !== quoteRequestSeqRef.current) {
            return;
          }
          if (handleAuthError(refreshErr)) return;
          setServerQuote(null);
          const msg =
            refreshErr instanceof Error
              ? refreshErr.message
              : 'Bảng giá đã thay đổi nhưng không thể tải báo giá mới. Vui lòng thử lại.';
          setQuoteError(msg);
          setServerError(msg);
        }
        return;
      }
      setServerError(err instanceof Error ? err.message : 'Không thể gửi duyệt khảo sát.');
    } finally {
      setIsSubmitting(false);
    }
  };

  const activeHoldAmount =
    serverQuote !== null
      ? BigInt(serverQuote.totalBudget)
      : quotePreview !== null
        ? quotePreview.totalBudget
        : draftRecord !== null
          ? BigInt(draftRecord.totalBudget)
          : null;

  const isInsufficientBalance =
    wallet !== null && activeHoldAmount !== null && BigInt(wallet.availableBalance) < activeHoldAmount;

  return (
    <dialog
      ref={dialogRef}
      aria-labelledby={titleHeadingId}
      onCancel={(e) => {
        e.preventDefault();
        if (!isSubmitting) onClose();
      }}
      onClose={onClose}
      className="app-dialog m-auto bg-white rounded-2xl max-w-3xl w-[calc(100%-2rem)] max-h-[92vh] overflow-hidden shadow-2xl border border-slate-200 p-0"
    >
      <div className="flex flex-col max-h-[92vh]">
        <div className="px-6 py-4 border-b border-slate-200 bg-indigo-950 text-white flex items-center justify-between gap-3 shrink-0">
          <div className="min-w-0">
            <span className="text-[11px] font-semibold uppercase tracking-wider text-amber-300">
              {step === 'confirm' ? 'BƯỚC 2/2: XÁC NHẬN BÁO GIÁ & GỬI DUYỆT' : 'KHẢO SÁT NGHIÊN CỨU • CHẾ ĐỘ MÔ PHỎNG (SIMULATED)'}
            </span>
            <h1 id={titleHeadingId} className="text-base sm:text-lg font-bold flex items-center gap-2">
              <ClipboardCheck className="w-5 h-5 text-amber-300 shrink-0" aria-hidden="true" />
              <span>
                {step === 'confirm'
                  ? 'Xác nhận số tiền cần tạm giữ & gửi duyệt'
                  : draftRecord
                    ? 'Chỉnh sửa bản nháp khảo sát'
                    : 'Tạo bản nháp khảo sát mới'}
              </span>
            </h1>
          </div>
          <button
            type="button"
            aria-label="Đóng biểu mẫu khảo sát"
            disabled={isSubmitting}
            onClick={onClose}
            className="p-1.5 rounded-md text-white/80 hover:text-white hover:bg-white/10 disabled:opacity-50"
          >
            <X className="w-5 h-5" aria-hidden="true" />
          </button>
        </div>

        <div className="p-6 overflow-y-auto space-y-5 text-xs">
          {isLoadingMeta && (
            <div role="status" className="flex items-center gap-2 text-slate-600 py-2">
              <Loader2 className="w-4 h-4 animate-spin" aria-hidden="true" />
              <span>Đang tải bảng giá hiện hành, nhóm nghiên cứu và số dư ví...</span>
            </div>
          )}

          {quoteChangedNotice && (
            <div role="alert" className="rounded-xl border border-amber-300 bg-amber-50 p-3.5 text-amber-950 flex items-start gap-2.5">
              <AlertTriangle className="w-4 h-4 text-amber-700 shrink-0 mt-0.5" aria-hidden="true" />
              <div>
                <p className="font-semibold">Báo giá đã thay đổi!</p>
                <p className="mt-0.5">{quoteChangedNotice}</p>
              </div>
            </div>
          )}

          {serverError && (
            <div role="alert" className="rounded-xl border border-rose-200 bg-rose-50 p-3.5 text-rose-900 flex items-start gap-2.5">
              <AlertTriangle className="w-4 h-4 text-rose-600 shrink-0 mt-0.5" aria-hidden="true" />
              <span>{serverError}</span>
            </div>
          )}

          {step === 'form' ? (
            <form onSubmit={handleSaveDraft} noValidate className="space-y-4">
              <div className="rounded-xl border border-sky-200 bg-sky-50 px-4 py-3 text-sky-950 flex items-start gap-2.5">
                <Info className="w-4 h-4 text-sky-700 shrink-0 mt-0.5" aria-hidden="true" />
                <p className="leading-relaxed">
                  Khảo sát mới luôn lưu ở trạng thái <strong>Bản nháp (DRAFT)</strong> — <strong>không tự công khai</strong> và <strong>chưa trừ tiền ví</strong>. Ngân sách chỉ được tạm giữ nguyên tử khi quản trị viên duyệt xuất bản (S3-04).
                </p>
              </div>

              {/* Research Group */}
              <div>
                <label htmlFor={fieldIds.group} className="block font-semibold text-slate-800 mb-1">
                  Nhóm NCKH (tùy chọn)
                </label>
                <select
                  id={fieldIds.group}
                  name="researchGroupId"
                  value={form.researchGroupId}
                  onChange={(e) => updateField('researchGroupId', e.target.value)}
                  className="w-full px-3 py-2 border border-slate-300 rounded-lg text-slate-900 bg-white"
                >
                  <option value="">-- Không gắn nhóm cụ thể --</option>
                  {groups.map((g) => (
                    <option key={g.id} value={String(g.id)}>
                      {g.name}
                      {g.majorName ? ` — ${g.majorName}` : ''}
                    </option>
                  ))}
                </select>
              </div>

              {/* Title */}
              <div>
                <label htmlFor={fieldIds.title} className="block font-semibold text-slate-800 mb-1">
                  Tiêu đề khảo sát * ({SURVEY_LIMITS.TITLE_MIN}–{SURVEY_LIMITS.TITLE_MAX} ký tự)
                </label>
                <input
                  id={fieldIds.title}
                  name="title"
                  type="text"
                  autoFocus
                  required
                  value={form.title}
                  aria-invalid={Boolean(errors.title)}
                  aria-describedby={errors.title ? `${fieldIds.title}-err` : undefined}
                  onChange={(e) => updateField('title', e.target.value)}
                  placeholder="VD: Khảo sát thói quen tự học và ứng dụng AI của sinh viên"
                  className={`w-full px-3 py-2 border rounded-lg text-slate-900 ${
                    errors.title ? 'border-rose-500 bg-rose-50/40' : 'border-slate-300'
                  }`}
                />
                {errors.title && (
                  <p id={`${fieldIds.title}-err`} className="mt-1 text-rose-600">{errors.title}</p>
                )}
              </div>

              {/* Description */}
              <div>
                <label htmlFor={fieldIds.description} className="block font-semibold text-slate-800 mb-1">
                  Mô tả ngắn (tối đa {SURVEY_LIMITS.DESCRIPTION_MAX} ký tự)
                </label>
                <textarea
                  id={fieldIds.description}
                  name="description"
                  rows={2}
                  value={form.description}
                  aria-invalid={Boolean(errors.description)}
                  aria-describedby={errors.description ? `${fieldIds.description}-err` : undefined}
                  onChange={(e) => updateField('description', e.target.value)}
                  placeholder="Tóm tắt ngắn gọn nội dung khảo sát hiển thị cho sinh viên..."
                  className={`w-full px-3 py-2 border rounded-lg text-slate-900 ${
                    errors.description ? 'border-rose-500 bg-rose-50/40' : 'border-slate-300'
                  }`}
                />
                {errors.description && (
                  <p id={`${fieldIds.description}-err`} className="mt-1 text-rose-600">{errors.description}</p>
                )}
              </div>

              {/* Research Purpose & Consent */}
              <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
                <div>
                  <label htmlFor={fieldIds.purpose} className="block font-semibold text-slate-800 mb-1">
                    Mục đích nghiên cứu (bắt buộc khi gửi duyệt, ≥{SURVEY_LIMITS.PURPOSE_MIN} ký tự)
                  </label>
                  <textarea
                    id={fieldIds.purpose}
                    name="researchPurpose"
                    rows={3}
                    value={form.researchPurpose}
                    aria-invalid={Boolean(errors.researchPurpose)}
                    aria-describedby={errors.researchPurpose ? `${fieldIds.purpose}-err` : undefined}
                    onChange={(e) => updateField('researchPurpose', e.target.value)}
                    placeholder="Nêu rõ đề tài nghiên cứu, phạm vi sử dụng dữ liệu phi định danh..."
                    className={`w-full px-3 py-2 border rounded-lg text-slate-900 ${
                      errors.researchPurpose ? 'border-rose-500 bg-rose-50/40' : 'border-slate-300'
                    }`}
                  />
                  {errors.researchPurpose && (
                    <p id={`${fieldIds.purpose}-err`} className="mt-1 text-rose-600">{errors.researchPurpose}</p>
                  )}
                </div>

                <div>
                  <label htmlFor={fieldIds.consent} className="block font-semibold text-slate-800 mb-1">
                    Nội dung đồng ý tham gia (bắt buộc khi gửi duyệt, ≥{SURVEY_LIMITS.CONSENT_MIN} ký tự)
                  </label>
                  <textarea
                    id={fieldIds.consent}
                    name="consentText"
                    rows={3}
                    value={form.consentText}
                    aria-invalid={Boolean(errors.consentText)}
                    aria-describedby={errors.consentText ? `${fieldIds.consent}-err` : undefined}
                    onChange={(e) => updateField('consentText', e.target.value)}
                    placeholder="Người tham gia tự nguyện, có quyền dừng bất kỳ lúc nào; dữ liệu chỉ dùng cho NCKH..."
                    className={`w-full px-3 py-2 border rounded-lg text-slate-900 ${
                      errors.consentText ? 'border-rose-500 bg-rose-50/40' : 'border-slate-300'
                    }`}
                  />
                  {errors.consentText && (
                    <p id={`${fieldIds.consent}-err`} className="mt-1 text-rose-600">{errors.consentText}</p>
                  )}
                </div>
              </div>

              {/* External HTTPS Form URL */}
              <div>
                <label htmlFor={fieldIds.url} className="block font-semibold text-slate-800 mb-1">
                  Liên kết form khảo sát ngoài (HTTPS bắt buộc) *
                </label>
                <input
                  id={fieldIds.url}
                  name="externalFormUrl"
                  type="url"
                  required
                  autoCorrect="off"
                  autoCapitalize="none"
                  spellCheck={false}
                  value={form.externalFormUrl}
                  aria-invalid={Boolean(errors.externalFormUrl)}
                  aria-describedby={`${fieldIds.urlHelp}${errors.externalFormUrl ? ` ${fieldIds.url}-err` : ''}`}
                  onChange={(e) => updateField('externalFormUrl', e.target.value)}
                  placeholder="https://docs.google.com/forms/d/e/.../viewform"
                  className={`w-full px-3 py-2 border rounded-lg text-slate-900 font-mono ${
                    errors.externalFormUrl ? 'border-rose-500 bg-rose-50/40' : 'border-slate-300'
                  }`}
                />
                {errors.externalFormUrl && (
                  <p id={`${fieldIds.url}-err`} className="mt-1 text-rose-600">{errors.externalFormUrl}</p>
                )}
                <p id={fieldIds.urlHelp} className="mt-1 text-[11px] text-slate-600">
                  Chỉ chấp nhận <code className="bg-slate-100 px-1 rounded">https://</code> (chặn HTTP, IP trực tiếp, localhost/nội bộ). Khi cấu hình Google/Microsoft Forms, hãy <strong>tắt thu thập email</strong> và thêm câu hỏi nhập mã tham chiếu <code className="bg-slate-100 px-1 rounded">attemptRef</code> để đối chiếu ẩn danh.
                </p>
              </div>

              {/* Duration & Target Responses */}
              <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
                <div>
                  <label htmlFor={fieldIds.duration} className="block font-semibold text-slate-800 mb-1">
                    Thời lượng ước tính (1–{tierLMax} phút) *
                  </label>
                  <input
                    id={fieldIds.duration}
                    name="durationMinutes"
                    type="number"
                    min={1}
                    max={tierLMax}
                    step={1}
                    required
                    value={form.durationMinutes}
                    aria-invalid={Boolean(errors.durationMinutes)}
                    aria-describedby={errors.durationMinutes ? `${fieldIds.duration}-err` : undefined}
                    onChange={(e) => updateField('durationMinutes', e.target.value)}
                    className={`w-full px-3 py-2 border rounded-lg text-slate-900 tabular-nums ${
                      errors.durationMinutes ? 'border-rose-500 bg-rose-50/40' : 'border-slate-300'
                    }`}
                  />
                  {errors.durationMinutes && (
                    <p id={`${fieldIds.duration}-err`} className="mt-1 text-rose-600">{errors.durationMinutes}</p>
                  )}
                </div>

                <div>
                  <label htmlFor={fieldIds.responses} className="block font-semibold text-slate-800 mb-1">
                    Số lượng mẫu cần thu thập (10–100.000) *
                  </label>
                  <input
                    id={fieldIds.responses}
                    name="targetResponses"
                    type="number"
                    min={SURVEY_LIMITS.RESPONSES_MIN}
                    max={SURVEY_LIMITS.RESPONSES_MAX}
                    step={1}
                    required
                    value={form.targetResponses}
                    aria-invalid={Boolean(errors.targetResponses)}
                    aria-describedby={errors.targetResponses ? `${fieldIds.responses}-err` : undefined}
                    onChange={(e) => updateField('targetResponses', e.target.value)}
                    className={`w-full px-3 py-2 border rounded-lg text-slate-900 tabular-nums ${
                      errors.targetResponses ? 'border-rose-500 bg-rose-50/40' : 'border-slate-300'
                    }`}
                  />
                  {errors.targetResponses && (
                    <p id={`${fieldIds.responses}-err`} className="mt-1 text-rose-600">{errors.targetResponses}</p>
                  )}
                </div>
              </div>

              {/* Targeting & Deadline */}
              <fieldset className="rounded-xl border border-slate-200 p-4 space-y-3">
                <legend className="px-2 font-semibold text-slate-700">
                  Đối tượng &amp; hạn chót (tùy chọn)
                </legend>
                <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-3">
                  <div>
                    <label htmlFor={fieldIds.faculty} className="block font-medium text-slate-700 mb-1">
                      Khoa mục tiêu
                    </label>
                    <input
                      id={fieldIds.faculty}
                      type="text"
                      value={form.targetFaculty}
                      aria-invalid={Boolean(errors.targetFaculty)}
                      aria-describedby={errors.targetFaculty ? `${fieldIds.faculty}-err` : undefined}
                      onChange={(e) => updateField('targetFaculty', e.target.value)}
                      placeholder="VD: Khoa học Giáo dục"
                      className={`w-full px-2.5 py-1.5 border rounded-lg text-slate-900 ${
                        errors.targetFaculty ? 'border-rose-500 bg-rose-50/40' : 'border-slate-300'
                      }`}
                    />
                    {errors.targetFaculty && (
                      <p id={`${fieldIds.faculty}-err`} className="mt-1 text-rose-600">{errors.targetFaculty}</p>
                    )}
                  </div>
                  <div>
                    <label htmlFor={fieldIds.major} className="block font-medium text-slate-700 mb-1">
                      Ngành mục tiêu
                    </label>
                    <input
                      id={fieldIds.major}
                      type="text"
                      value={form.targetMajor}
                      aria-invalid={Boolean(errors.targetMajor)}
                      aria-describedby={errors.targetMajor ? `${fieldIds.major}-err` : undefined}
                      onChange={(e) => updateField('targetMajor', e.target.value)}
                      placeholder="VD: Giáo dục học"
                      className={`w-full px-2.5 py-1.5 border rounded-lg text-slate-900 ${
                        errors.targetMajor ? 'border-rose-500 bg-rose-50/40' : 'border-slate-300'
                      }`}
                    />
                    {errors.targetMajor && (
                      <p id={`${fieldIds.major}-err`} className="mt-1 text-rose-600">{errors.targetMajor}</p>
                    )}
                  </div>
                  <div>
                    <label htmlFor={fieldIds.year} className="block font-medium text-slate-700 mb-1">
                      Năm học (1–6)
                    </label>
                    <input
                      id={fieldIds.year}
                      type="number"
                      min={1}
                      max={6}
                      step={1}
                      value={form.targetAcademicYear}
                      aria-invalid={Boolean(errors.targetAcademicYear)}
                      aria-describedby={errors.targetAcademicYear ? `${fieldIds.year}-err` : undefined}
                      onChange={(e) => updateField('targetAcademicYear', e.target.value)}
                      placeholder="Tất cả"
                      className={`w-full px-2.5 py-1.5 border rounded-lg text-slate-900 tabular-nums ${
                        errors.targetAcademicYear ? 'border-rose-500 bg-rose-50/40' : 'border-slate-300'
                      }`}
                    />
                    {errors.targetAcademicYear && (
                      <p id={`${fieldIds.year}-err`} className="mt-1 text-rose-600">{errors.targetAcademicYear}</p>
                    )}
                  </div>
                  <div>
                    <label htmlFor={fieldIds.deadline} className="block font-medium text-slate-700 mb-1">
                      Hạn chót thu thập
                    </label>
                    <input
                      id={fieldIds.deadline}
                      type="datetime-local"
                      value={form.deadlineLocal}
                      aria-invalid={Boolean(errors.deadlineLocal)}
                      aria-describedby={errors.deadlineLocal ? `${fieldIds.deadline}-err` : undefined}
                      onChange={(e) => updateField('deadlineLocal', e.target.value)}
                      className={`w-full px-2.5 py-1.5 border rounded-lg text-slate-900 ${
                        errors.deadlineLocal ? 'border-rose-500 bg-rose-50/40' : 'border-slate-300'
                      }`}
                    />
                    {errors.deadlineLocal && (
                      <p id={`${fieldIds.deadline}-err`} className="mt-1 text-rose-600">{errors.deadlineLocal}</p>
                    )}
                  </div>
                </div>
                <div>
                  <label htmlFor={fieldIds.secretCode} className="block font-medium text-slate-700 mb-1">
                    {draftRecord
                      ? 'Mã xác nhận hoàn thành cuối form (KHÔNG phải mã OTP đăng nhập email — 6–100 ký tự A-Z, 0-9, -, _; để trống để giữ nguyên)'
                      : 'Mã xác nhận hoàn thành cuối form (KHÔNG phải mã OTP đăng nhập email — tùy chọn, để trống để tự sinh 12 ký tự Base32)'}
                  </label>
                  <input
                    id={fieldIds.secretCode}
                    type="text"
                    autoCorrect="off"
                    autoCapitalize="none"
                    spellCheck={false}
                    value={form.secretCompletionCode}
                    aria-invalid={Boolean(errors.secretCompletionCode)}
                    aria-describedby={errors.secretCompletionCode ? `${fieldIds.secretCode}-err` : undefined}
                    onChange={(e) => updateField('secretCompletionCode', e.target.value)}
                    placeholder={draftRecord ? 'Để trống để giữ nguyên mã cũ' : 'Tự động sinh mã bảo mật nếu để trống'}
                    className={`w-full px-3 py-1.5 border rounded-lg text-slate-900 font-mono ${
                      errors.secretCompletionCode ? 'border-rose-500 bg-rose-50/40' : 'border-slate-300'
                    }`}
                  />
                  {errors.secretCompletionCode && (
                    <p id={`${fieldIds.secretCode}-err`} className="mt-1 text-rose-600">{errors.secretCompletionCode}</p>
                  )}
                </div>
                <ExternalFormGuidanceCard />
              </fieldset>

              {/* Live Pricing Quote Summary */}
              <div className="rounded-xl border border-indigo-200 bg-indigo-50/70 p-4 space-y-3">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <span className="font-bold text-indigo-950 flex items-center gap-1.5">
                    <Wallet className="w-4 h-4 text-indigo-700" aria-hidden="true" />
                    <span>Báo giá ngân sách cần tạm giữ (SIMULATED)</span>
                  </span>
                  {isQuoting ? (
                    <span className="text-[11px] text-indigo-700 flex items-center gap-1">
                      <Loader2 className="w-3.5 h-3.5 animate-spin" aria-hidden="true" />
                      <span>Đang xác thực báo giá máy chủ...</span>
                    </span>
                  ) : serverQuote ? (
                    <span className="text-[11px] font-mono bg-white border border-indigo-200 px-2 py-0.5 rounded text-indigo-900">
                      Bảng giá v{serverQuote.pricingConfigVersion} • Bậc {serverQuote.pricingTier}
                    </span>
                  ) : quotePreview ? (
                    <span className="text-[11px] font-mono bg-white border border-indigo-200 px-2 py-0.5 rounded text-indigo-800">
                      Xem trước v{quotePreview.pricingConfigVersion} • Bậc {quotePreview.pricingTier}
                    </span>
                  ) : null}
                </div>

                {activeHoldAmount !== null && (serverQuote || quotePreview) ? (
                  <div className="grid grid-cols-2 sm:grid-cols-4 gap-3 text-center">
                    <div className="bg-white rounded-lg p-2.5 border border-indigo-100">
                      <div className="text-[11px] text-slate-500">Đơn giá / mẫu (P)</div>
                      <div className="font-mono font-bold text-slate-900 tabular-nums mt-0.5">
                        {formatVnd(serverQuote ? serverQuote.pricePerResponse : quotePreview!.pricePerResponse)}
                      </div>
                    </div>
                    <div className="bg-white rounded-lg p-2.5 border border-indigo-100">
                      <div className="text-[11px] text-slate-500">Thưởng SV (R)</div>
                      <div className="font-mono font-bold text-emerald-700 tabular-nums mt-0.5">
                        {formatVnd(serverQuote ? serverQuote.rewardPerResponse : quotePreview!.rewardPerResponse)}
                      </div>
                    </div>
                    <div className="bg-white rounded-lg p-2.5 border border-indigo-100">
                      <div className="text-[11px] text-slate-500">Phí nền tảng (F)</div>
                      <div className="font-mono font-bold text-slate-700 tabular-nums mt-0.5">
                        {formatVnd(serverQuote ? serverQuote.platformFeePerResponse : quotePreview!.platformFeePerResponse)}
                      </div>
                    </div>
                    <div className="bg-indigo-950 text-white rounded-lg p-2.5">
                      <div className="text-[11px] text-indigo-200">Số tiền cần tạm giữ</div>
                      <div className="font-mono font-bold text-amber-300 tabular-nums mt-0.5 text-sm">
                        {formatVnd(activeHoldAmount)}
                      </div>
                    </div>
                  </div>
                ) : (
                  <p className="text-slate-600">Nhập thời lượng (1–{tierLMax} phút) và số mẫu (≥10) hợp lệ để xem báo giá chính xác.</p>
                )}

                {wallet && (
                  <div className={`text-[11px] flex flex-wrap items-center justify-between gap-2 rounded-lg px-3 py-2 ${
                    isInsufficientBalance
                      ? 'bg-amber-100 text-amber-950 border border-amber-300'
                      : 'bg-white text-slate-700 border border-indigo-100'
                  }`}>
                    <span>
                      Số dư khả dụng ví mô phỏng hiện tại:{' '}
                      <strong className="font-mono tabular-nums">{formatVnd(wallet.availableBalance)}</strong>
                    </span>
                    {isInsufficientBalance && (
                      <span className="font-semibold">
                        Lưu ý: Chưa đủ số dư để duyệt — vẫn có thể lưu nháp / gửi duyệt, nhưng cần cấp số dư test trước khi Admin duyệt ACTIVE.
                      </span>
                    )}
                  </div>
                )}
              </div>

              {/* Footer Actions */}
              <div className="pt-3 border-t border-slate-200 flex flex-wrap items-center justify-end gap-2.5">
                <button
                  type="button"
                  disabled={isSubmitting}
                  onClick={onClose}
                  className="px-4 py-2 rounded-lg text-slate-700 hover:bg-slate-100 disabled:opacity-50"
                >
                  Đóng
                </button>
                <button
                  type="submit"
                  disabled={isSubmitting}
                  className="px-4 py-2 rounded-lg border border-indigo-900 text-indigo-950 hover:bg-indigo-50 font-semibold flex items-center gap-1.5 disabled:opacity-50"
                >
                  <Save className="w-4 h-4" aria-hidden="true" />
                  <span>{isSubmitting ? 'Đang lưu...' : 'Lưu bản nháp'}</span>
                </button>
                <button
                  type="button"
                  disabled={isSubmitting || isLoadingMeta}
                  onClick={() => void handlePrepareSubmit()}
                  className="px-4 py-2 rounded-lg bg-indigo-950 hover:bg-indigo-900 text-white font-semibold flex items-center gap-1.5 disabled:opacity-50"
                >
                  <Send className="w-4 h-4" aria-hidden="true" />
                  <span>Xem báo giá &amp; Gửi duyệt</span>
                </button>
              </div>
            </form>
          ) : (
            <div className="space-y-4">
              <div className="rounded-xl border border-indigo-200 bg-indigo-50 p-4 space-y-2">
                <div className="flex items-center justify-between gap-2">
                  <span className="font-bold text-indigo-950 text-sm">
                    Xác nhận ngân sách cần tạm giữ
                  </span>
                  {serverQuote && (
                    <span className="font-mono text-[11px] bg-white border border-indigo-200 px-2 py-0.5 rounded text-indigo-900">
                      Bảng giá v{serverQuote.pricingConfigVersion} • Bậc {serverQuote.pricingTier}
                    </span>
                  )}
                </div>
                <p className="text-indigo-900 leading-relaxed">
                  Khảo sát: <strong>{draftRecord?.title ?? form.title}</strong> ({draftRecord?.durationMinutes ?? form.durationMinutes} phút × {draftRecord?.targetResponses ?? form.targetResponses} mẫu)
                </p>
                {serverQuote ? (
                  <div className="bg-white rounded-lg border border-indigo-200 p-3 grid grid-cols-1 sm:grid-cols-3 gap-2 font-mono tabular-nums">
                    <div>
                      <span className="block text-[11px] text-slate-500 font-sans">Đơn giá P / thưởng R / phí F</span>
                      <span className="font-semibold text-slate-900">
                        {formatVnd(serverQuote.pricePerResponse)} / {formatVnd(serverQuote.rewardPerResponse)} / {formatVnd(serverQuote.platformFeePerResponse)}
                      </span>
                    </div>
                    <div>
                      <span className="block text-[11px] text-slate-500 font-sans">Số dư ví khả dụng (SIMULATED)</span>
                      <span className="font-semibold text-slate-900">
                        {wallet ? formatVnd(wallet.availableBalance) : '—'}
                      </span>
                    </div>
                    <div>
                      <span className="block text-[11px] text-indigo-700 font-sans font-semibold">Tổng số tiền cần tạm giữ</span>
                      <span className="font-bold text-base text-indigo-950">
                        {formatVnd(serverQuote.totalBudget)}
                      </span>
                    </div>
                  </div>
                ) : (isLoadingMeta || isQuoting) && !quoteError ? (
                  <div className="flex items-center gap-2 text-indigo-800 py-2">
                    <Loader2 className="w-4 h-4 animate-spin" aria-hidden="true" />
                    <span>Đang tải báo giá chính thức từ máy chủ...</span>
                  </div>
                ) : (
                  <div role="alert" className="rounded-lg border border-rose-200 bg-rose-50 p-3 text-rose-900 flex flex-wrap items-center justify-between gap-2">
                    <span>{quoteError ?? 'Chưa có báo giá chính thức từ máy chủ.'}</span>
                    {draftRecord && (
                      <button
                        type="button"
                        onClick={() => void refreshServerQuote(draftRecord.durationMinutes, draftRecord.targetResponses)}
                        className="px-3 py-1.5 rounded-md bg-white border border-rose-300 text-rose-900 hover:bg-rose-100 font-semibold"
                      >
                        Thử lấy lại báo giá
                      </button>
                    )}
                  </div>
                )}
              </div>

              <div className="rounded-xl border border-slate-200 p-4 space-y-2.5 bg-slate-50">
                <div>
                  <span className="font-semibold text-slate-800 block">Liên kết form ngoài (HTTPS):</span>
                  <a
                    href={draftRecord?.externalFormUrl ?? form.externalFormUrl}
                    target="_blank"
                    rel="noopener noreferrer"
                    className="inline-flex items-center gap-1 text-indigo-700 hover:underline font-mono break-all"
                  >
                    <span>{draftRecord?.externalFormUrl ?? form.externalFormUrl}</span>
                    <ExternalLink className="w-3.5 h-3.5 shrink-0" aria-hidden="true" />
                  </a>
                </div>
                <div>
                  <span className="font-semibold text-slate-800 block">Mục đích nghiên cứu:</span>
                  <p className="text-slate-700 whitespace-pre-wrap">{draftRecord?.researchPurpose ?? form.researchPurpose}</p>
                </div>
                <div>
                  <span className="font-semibold text-slate-800 block">Nội dung đồng ý tham gia:</span>
                  <p className="text-slate-700 whitespace-pre-wrap">{draftRecord?.consentText ?? form.consentText}</p>
                </div>
              </div>

              <label
                htmlFor={fieldIds.confirmCheckbox}
                className="flex items-start gap-2.5 rounded-xl border border-emerald-200 bg-emerald-50 p-3.5 cursor-pointer text-emerald-950"
              >
                <input
                  id={fieldIds.confirmCheckbox}
                  type="checkbox"
                  checked={consentConfirmed}
                  onChange={(e) => {
                    setConsentConfirmed(e.target.checked);
                    setServerError(null);
                  }}
                  className="mt-0.5 rounded text-emerald-700 focus:ring-emerald-700"
                />
                <span className="leading-relaxed">
                  Tôi xác nhận nội dung mục đích nghiên cứu, thông báo đồng ý và biểu mẫu ngoài đã tuân thủ ẩn danh (tắt thu thập email, có câu hỏi <code className="bg-white/80 px-1 rounded">attemptRef</code>), đồng thời đồng ý mức ngân sách <strong>{serverQuote ? formatVnd(serverQuote.totalBudget) : '—'}</strong> (chế độ mô phỏng <code className="bg-white/80 px-1 rounded">SIMULATED</code>) sẽ được khóa snapshot và <strong>tạm giữ khi quản trị viên duyệt xuất bản</strong>.
                </span>
              </label>

              <div className="pt-3 border-t border-slate-200 flex flex-wrap items-center justify-between gap-2.5">
                <button
                  type="button"
                  disabled={isSubmitting}
                  onClick={() => {
                    setQuoteChangedNotice(null);
                    setServerError(null);
                    setStep('form');
                  }}
                  className="px-4 py-2 rounded-lg text-slate-700 hover:bg-slate-100 flex items-center gap-1.5 disabled:opacity-50"
                >
                  <ArrowLeft className="w-4 h-4" aria-hidden="true" />
                  <span>Quay lại chỉnh sửa nháp</span>
                </button>
                <button
                  type="button"
                  disabled={isSubmitting || !serverQuote}
                  onClick={() => void handleConfirmSubmitForApproval()}
                  className="px-5 py-2.5 rounded-lg bg-indigo-950 hover:bg-indigo-900 text-white font-semibold flex items-center gap-2 disabled:opacity-50"
                >
                  {isSubmitting ? (
                    <Loader2 className="w-4 h-4 animate-spin" aria-hidden="true" />
                  ) : (
                    <ShieldCheck className="w-4 h-4" aria-hidden="true" />
                  )}
                  <span>Xác nhận số tiền cần giữ &amp; Gửi duyệt</span>
                </button>
              </div>
            </div>
          )}

          {draftRecord?.secretCompletionCode && step === 'confirm' && (
            <div className="text-[11px] text-slate-500 flex items-center gap-1.5">
              <CheckCircle2 className="w-3.5 h-3.5 text-emerald-600 shrink-0" aria-hidden="true" />
              <span>
                Mã hoàn thành nội bộ đã sẵn sàng (chỉ chủ sở hữu nhìn thấy) — hãy dán mã <code className="bg-slate-100 px-1 rounded font-mono text-slate-800">{draftRecord.secretCompletionCode}</code> vào trang xác nhận cuối của form ngoài.
              </span>
            </div>
          )}
        </div>
      </div>
    </dialog>
  );
};
