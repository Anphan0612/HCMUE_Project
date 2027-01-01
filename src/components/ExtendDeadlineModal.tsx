import React, { useEffect, useId, useRef, useState } from 'react';
import { CalendarPlus, ShieldAlert, X } from 'lucide-react';
import { AuthApiError } from '../services/auth/authApi';
import {
  extendSurveyDeadline,
  type BackendSurvey,
  type CreatorSurveyDashboardItem,
} from '../services/survey/surveyApi';
import { formatVnd } from '../services/survey/surveyValidation';

interface ExtendDeadlineModalProps {
  survey: CreatorSurveyDashboardItem | null;
  onClose: () => void;
  onExtended: (survey: BackendSurvey, message: string) => void;
  onSessionExpired: () => void;
}

function toDatetimeLocalValue(iso: string | null | undefined): string {
  const base = iso ? new Date(iso) : new Date();
  const fallback = Number.isNaN(base.getTime()) ? new Date() : base;
  const maxAllowed = Date.now() + 179 * 24 * 60 * 60 * 1000;
  const shiftedMs = Math.min(fallback.getTime() + 7 * 24 * 60 * 60 * 1000, maxAllowed);
  const shifted = new Date(shiftedMs);
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${shifted.getFullYear()}-${pad(shifted.getMonth() + 1)}-${pad(shifted.getDate())}T${pad(shifted.getHours())}:${pad(shifted.getMinutes())}`;
}

function formatDateTimeVi(iso: string | null | undefined): string {
  if (!iso) return 'Không giới hạn';
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return iso;
  return date.toLocaleString('vi-VN', {
    day: '2-digit',
    month: '2-digit',
    year: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  });
}

export const ExtendDeadlineModal: React.FC<ExtendDeadlineModalProps> = ({
  survey,
  onClose,
  onExtended,
  onSessionExpired,
}) => {
  const dialogRef = useRef<HTMLDialogElement>(null);
  const mountedRef = useRef(true);
  const onSessionExpiredRef = useRef(onSessionExpired);
  onSessionExpiredRef.current = onSessionExpired;

  const titleId = useId();
  const deadlineInputId = useId();
  const deadlineHelpId = useId();
  const reasonInputId = useId();

  const [newDeadlineLocal, setNewDeadlineLocal] = useState('');
  const [reason, setReason] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
    };
  }, []);

  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog) return;
    if (survey) {
      setNewDeadlineLocal(toDatetimeLocalValue(survey.deadlineAt));
      setReason('');
      setError(null);
      setSubmitting(false);
      if (!dialog.open) dialog.showModal();
    } else if (dialog.open) {
      dialog.close();
    }
  }, [survey]);

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!survey || submitting) return;

    if (!newDeadlineLocal) {
      setError('Vui lòng chọn hạn chót mới.');
      return;
    }
    const parsed = new Date(newDeadlineLocal);
    if (Number.isNaN(parsed.getTime())) {
      setError('Định dạng ngày giờ hạn chót mới không hợp lệ.');
      return;
    }
    const nowMs = Date.now();
    if (parsed.getTime() <= nowMs + 60 * 60 * 1000) {
      setError('Hạn chót mới phải sau thời điểm hiện tại ít nhất 1 giờ.');
      return;
    }
    if (parsed.getTime() > nowMs + 180 * 24 * 60 * 60 * 1000) {
      setError('Hạn chót mới không được quá 180 ngày kể từ hôm nay.');
      return;
    }
    if (survey.deadlineAt) {
      const currentDeadline = new Date(survey.deadlineAt);
      if (!Number.isNaN(currentDeadline.getTime()) && parsed.getTime() <= currentDeadline.getTime()) {
        setError('Hạn chót mới phải sau hạn chót hiện tại.');
        return;
      }
    }

    setError(null);
    setSubmitting(true);
    try {
      const trimmedReason = reason.trim();
      const result = await extendSurveyDeadline(survey.id, {
        newDeadlineAt: parsed.toISOString(),
        reason: trimmedReason || null,
      });
      if (!mountedRef.current) return;
      onExtended(result.survey, result.message);
      onClose();
    } catch (err) {
      if (!mountedRef.current) return;
      if (err instanceof AuthApiError && (err.status === 401 || err.errorCode === 'MFA_REQUIRED')) {
        onSessionExpiredRef.current();
        return;
      }
      setError(err instanceof Error ? err.message : 'Không thể gia hạn hạn chót khảo sát.');
    } finally {
      if (mountedRef.current) {
        setSubmitting(false);
      }
    }
  };

  return (
    <dialog
      ref={dialogRef}
      aria-labelledby={titleId}
      onCancel={(e) => {
        e.preventDefault();
        if (!submitting) onClose();
      }}
      onClose={() => {
        if (!submitting) onClose();
      }}
      className="app-dialog m-auto bg-white rounded-2xl max-w-lg w-[calc(100%-2rem)] overflow-hidden shadow-2xl border border-slate-200 p-0"
    >
      {survey && (
        <div className="flex flex-col">
          <div className="px-6 py-4 border-b border-slate-200 bg-indigo-950 text-white flex items-start justify-between gap-3">
            <div className="space-y-1 min-w-0">
              <span className="text-[11px] font-semibold uppercase tracking-wider text-amber-300 inline-flex items-center gap-1">
                <CalendarPlus className="w-3.5 h-3.5" aria-hidden="true" />
                <span>Gia hạn hạn chót khảo sát</span>
              </span>
              <h2 id={titleId} className="text-sm font-bold text-white leading-snug break-words">
                {survey.title}
              </h2>
            </div>
            <button
              type="button"
              aria-label="Đóng cửa sổ gia hạn"
              disabled={submitting}
              onClick={onClose}
              className="p-1.5 rounded-md text-white/80 hover:text-white hover:bg-white/10 shrink-0 disabled:opacity-50"
            >
              <X className="w-5 h-5" aria-hidden="true" />
            </button>
          </div>

          <form onSubmit={handleSubmit} className="p-6 space-y-4 text-xs">
            <div role="note" className="rounded-xl border border-indigo-200 bg-indigo-50 px-4 py-3 text-indigo-950 flex items-start gap-2.5">
              <ShieldAlert className="w-4 h-4 text-indigo-700 shrink-0 mt-0.5" aria-hidden="true" />
              <div className="space-y-1">
                <p className="font-semibold">Gia hạn không thay đổi điều khoản tài chính (J0):</p>
                <p className="text-[11px] leading-relaxed">
                  Đơn giá <strong>{formatVnd(survey.pricePerResponse)}</strong> (bậc {survey.pricingTier ?? '—'} · v{survey.pricingConfigVersion ?? '—'}),
                  số mẫu mục tiêu <strong>{survey.targetResponses}</strong> và ngân sách đang tạm giữ{' '}
                  <strong>{survey.holdRemainingVnd != null ? formatVnd(survey.holdRemainingVnd) : '—'}</strong> sẽ được <strong>giữ nguyên</strong>.
                </p>
              </div>
            </div>

            <div className="rounded-lg bg-slate-50 border border-slate-200 px-3 py-2 text-slate-700 tabular-nums">
              <span className="font-medium text-slate-900">Hạn chót hiện tại:</span>{' '}
              {formatDateTimeVi(survey.deadlineAt)}
              {(survey.deadlineExtensionCount ?? 0) > 0 && (
                <span className="ml-2 text-slate-500">(Đã gia hạn {survey.deadlineExtensionCount} lần)</span>
              )}
            </div>

            <div className="space-y-1.5">
              <label htmlFor={deadlineInputId} className="block font-semibold text-slate-800">
                Hạn chót mới (giờ địa phương) <span className="text-rose-600">*</span>
              </label>
              <input
                id={deadlineInputId}
                type="datetime-local"
                required
                aria-invalid={Boolean(error)}
                aria-describedby={deadlineHelpId}
                value={newDeadlineLocal}
                onChange={(e) => setNewDeadlineLocal(e.target.value)}
                className="w-full px-3 py-2 border border-slate-300 rounded-lg text-slate-900 focus:ring-1 focus:ring-indigo-900"
              />
              <p id={deadlineHelpId} className="text-[11px] text-slate-500">
                Phải sau hạn hiện tại, sau thời điểm hiện tại ít nhất 1 giờ và không quá 180 ngày.
              </p>
            </div>

            <div className="space-y-1.5">
              <label htmlFor={reasonInputId} className="block font-semibold text-slate-800">
                Lý do gia hạn (tùy chọn)
              </label>
              <textarea
                id={reasonInputId}
                rows={2}
                maxLength={500}
                value={reason}
                onChange={(e) => setReason(e.target.value)}
                placeholder="Ví dụ: Bổ sung thời gian thu thập thêm mẫu cho đề tài..."
                className="w-full px-3 py-2 border border-slate-300 rounded-lg text-slate-900 focus:ring-1 focus:ring-indigo-900"
              />
            </div>

            {error && (
              <div role="alert" className="rounded-lg border border-rose-200 bg-rose-50 px-3 py-2 text-rose-900">
                {error}
              </div>
            )}

            <div className="pt-2 flex items-center justify-end gap-2 border-t border-slate-200">
              <button
                type="button"
                disabled={submitting}
                onClick={onClose}
                className="px-4 py-2 rounded-lg border border-slate-300 text-slate-700 hover:bg-slate-50 font-medium disabled:opacity-50"
              >
                Hủy
              </button>
              <button
                type="submit"
                disabled={submitting}
                className="px-4 py-2 rounded-lg bg-indigo-950 hover:bg-indigo-900 text-white font-semibold disabled:opacity-50"
              >
                {submitting ? 'Đang gia hạn...' : 'Xác nhận gia hạn'}
              </button>
            </div>
          </form>
        </div>
      )}
    </dialog>
  );
};
