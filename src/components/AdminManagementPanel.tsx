import React, { useCallback, useEffect, useId, useRef, useState } from 'react';
import { AlertCircle, AlertTriangle, CheckCircle2, ClipboardCheck, ExternalLink, History, Lock, RefreshCw, ShieldAlert, ShieldCheck, SlidersHorizontal, Unlock, Users, Wallet, X } from 'lucide-react';
import { AuthApiError, AuthSessionUser } from '../services/auth/authApi';
import { AdminManualSubmissionsTab } from './AdminManualSubmissionsTab';
import {
  AdminSurveyModerationItem,
  AdminUserSummary,
  AuditLogEntry,
  LedgerJournalItem,
  LedgerReconciliationData,
  PricingConfigData,
  approveAdminSurvey,
  fetchAdminAuditLogs,
  fetchAdminLedgerJournals,
  fetchAdminLedgerReconciliation,
  fetchAdminPricing,
  fetchAdminPricingHistory,
  fetchAdminSurveys,
  fetchAdminUsers,
  grantAdminTestCredit,
  lockUserAccount,
  regenerateAdminRecoveryCodes,
  rejectAdminSurvey,
  reverseAdminLedgerJournal,
  unlockUserAccount,
  updateAdminPricing,
} from '../services/admin/adminApi';

interface AdminManagementPanelProps {
  isOpen: boolean;
  onClose: () => void;
  sessionUser: AuthSessionUser | null;
  onMfaOrSessionLost: (reason: 'session-expired' | 'mfa-required') => void;
}

type Tab = 'users' | 'surveys' | 'submissions' | 'pricing' | 'ledger' | 'audit' | 'recovery';

const BPS_DENOMINATOR = BigInt(10000);
const HALF_BPS = BigInt(5000);
const MAX_TIER_PRICE_VND = BigInt(10000000);
const MAX_TEST_CREDIT_VND = BigInt(100000000);

function generateIdempotencyKey(prefix: string): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return `${prefix}-${crypto.randomUUID()}`;
  }
  return `${prefix}-${Date.now()}-${Math.floor(Math.random() * 1000000)}`;
}

function parseNonNegativeInt(raw: string): bigint | null {
  const trimmed = raw.trim();
  if (!/^\d+$/.test(trimmed)) return null;
  return BigInt(trimmed);
}

function calculatePreviewVnd(priceRaw: string, bpsRaw: string): { reward: bigint; fee: bigint } | null {
  const price = parseNonNegativeInt(priceRaw);
  const bps = parseNonNegativeInt(bpsRaw);
  if (price === null || bps === null || price <= BigInt(0) || price > MAX_TIER_PRICE_VND || bps > BPS_DENOMINATOR) {
    return null;
  }
  const reward = (price * bps + HALF_BPS) / BPS_DENOMINATOR;
  const fee = price - reward;
  return { reward, fee };
}

function formatVnd(value: bigint | number): string {
  return `${BigInt(value).toLocaleString('vi-VN')}đ`;
}

function formatBpsPercent(bps: number): string {
  const whole = Math.trunc(bps / 100);
  const frac = Math.abs(bps % 100);
  return `${whole}.${String(frac).padStart(2, '0')}%`;
}

export const AdminManagementPanel: React.FC<AdminManagementPanelProps> = ({
  isOpen,
  onClose,
  sessionUser,
  onMfaOrSessionLost,
}) => {
  const dialogRef = useRef<HTMLDialogElement>(null);
  const titleId = useId();
  const priceSInputId = useId();
  const priceMInputId = useId();
  const priceLInputId = useId();
  const rewardBpsInputId = useId();
  const pricingReasonInputId = useId();
  const priceSHintId = useId();
  const priceMHintId = useId();
  const priceLHintId = useId();
  const rewardBpsHintId = useId();
  const creditUserInputId = useId();
  const creditAmountInputId = useId();
  const creditReasonInputId = useId();
  const creditKeyInputId = useId();
  const pricingReqSeqRef = useRef(0);
  const ledgerReqSeqRef = useRef(0);
  const surveysReqSeqRef = useRef(0);
  const [tab, setTab] = useState<Tab>('users');
  const [users, setUsers] = useState<AdminUserSummary[]>([]);
  const [moderationSurveys, setModerationSurveys] = useState<AdminSurveyModerationItem[]>([]);
  const [surveyStatusFilter, setSurveyStatusFilter] = useState<'PENDING_APPROVAL' | 'ACTIVE' | 'REJECTED' | 'ALL'>('PENDING_APPROVAL');
  const [surveySearch, setSurveySearch] = useState('');
  const [surveysPage, setSurveysPage] = useState(0);
  const [surveysTotalPages, setSurveysTotalPages] = useState(1);
  const [approveNoteBySurvey, setApproveNoteBySurvey] = useState<Record<number, string>>({});
  const [approveKeyBySurvey, setApproveKeyBySurvey] = useState<Record<number, string>>({});
  const [rejectReasonBySurvey, setRejectReasonBySurvey] = useState<Record<number, string>>({});
  const [auditLogs, setAuditLogs] = useState<AuditLogEntry[]>([]);
  const [ledgerJournals, setLedgerJournals] = useState<LedgerJournalItem[]>([]);
  const [ledgerReconciliation, setLedgerReconciliation] = useState<LedgerReconciliationData | null>(null);
  const [reconError, setReconError] = useState<string | null>(null);
  const [reconStale, setReconStale] = useState(false);
  const [ledgerPage, setLedgerPage] = useState(0);
  const [ledgerTotalPages, setLedgerTotalPages] = useState(1);
  const [creditTargetUserId, setCreditTargetUserId] = useState('');
  const [creditAmountInput, setCreditAmountInput] = useState('100000');
  const [creditReason, setCreditReason] = useState('');
  const [creditIdempotencyKey, setCreditIdempotencyKey] = useState(() => generateIdempotencyKey('sim-credit'));
  const [reverseReasonByJournal, setReverseReasonByJournal] = useState<Record<number, string>>({});
  const [reverseKeyByJournal, setReverseKeyByJournal] = useState<Record<number, string>>({});
  const [activePricing, setActivePricing] = useState<PricingConfigData | null>(null);
  const [pricingHistory, setPricingHistory] = useState<PricingConfigData[]>([]);
  const [pricingPage, setPricingPage] = useState(0);
  const [pricingTotalPages, setPricingTotalPages] = useState(1);
  const [priceSInput, setPriceSInput] = useState('5000');
  const [priceMInput, setPriceMInput] = useState('10000');
  const [priceLInput, setPriceLInput] = useState('20000');
  const [rewardBpsInput, setRewardBpsInput] = useState('6000');
  const [pricingReason, setPricingReason] = useState('');
  const [search, setSearch] = useState('');
  const [reasonByUser, setReasonByUser] = useState<Record<number, string>>({});
  const [totpCode, setTotpCode] = useState('');
  const [newRecoveryCodes, setNewRecoveryCodes] = useState<string[]>([]);
  const [loading, setLoading] = useState(false);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);
  const [statusMessage, setStatusMessage] = useState<string | null>(null);

  const resetTransientState = useCallback(() => {
    pricingReqSeqRef.current += 1;
    ledgerReqSeqRef.current += 1;
    surveysReqSeqRef.current += 1;
    setLoading(false);
    setNewRecoveryCodes([]);
    setErrorMessage(null);
    setStatusMessage(null);
    setPricingReason('');
    setCreditReason('');
    setLedgerJournals([]);
    setLedgerReconciliation(null);
    setReconError(null);
    setReconStale(false);
    setReverseReasonByJournal({});
    setReverseKeyByJournal({});
    setApproveNoteBySurvey({});
    setRejectReasonBySurvey({});
  }, []);

  const handleClose = useCallback(() => {
    resetTransientState();
    onClose();
  }, [onClose, resetTransientState]);

  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog) return;
    if (isOpen && !dialog.open) {
      dialog.showModal();
    } else if (!isOpen) {
      if (dialog.open) {
        dialog.close();
      }
      resetTransientState();
    }
  }, [isOpen, resetTransientState]);

  const handleApiError = useCallback(
    (err: unknown, fallback: string) => {
      if (err instanceof AuthApiError) {
        if (err.status === 401 && (err.errorCode === 'UNAUTHORIZED' || err.errorCode === 'ACCOUNT_LOCKED')) {
          resetTransientState();
          onMfaOrSessionLost('session-expired');
          return;
        }
        if (err.errorCode === 'MFA_REQUIRED') {
          resetTransientState();
          onMfaOrSessionLost('mfa-required');
          return;
        }
        setStatusMessage(null);
        setErrorMessage(err.message);
      } else {
        setStatusMessage(null);
        setErrorMessage(fallback);
      }
    },
    [onMfaOrSessionLost, resetTransientState]
  );

  const handleTabChange = (nextTab: Tab) => {
    pricingReqSeqRef.current += 1;
    ledgerReqSeqRef.current += 1;
    surveysReqSeqRef.current += 1;
    setLoading(false);
    setNewRecoveryCodes([]);
    setErrorMessage(null);
    setStatusMessage(null);
    if (nextTab === 'surveys') {
      setSurveyStatusFilter('PENDING_APPROVAL');
      setSurveySearch('');
    }
    setTab(nextTab);
  };

  const loadUsers = useCallback(async (query = '') => {
    setLoading(true);
    setErrorMessage(null);
    try {
      const result = await fetchAdminUsers({ page: 0, size: 30, search: query });
      setUsers(result.items);
    } catch (err) {
      handleApiError(err, 'Không thể tải danh sách tài khoản.');
    } finally {
      setLoading(false);
    }
  }, [handleApiError]);

  const loadAuditLogs = useCallback(async () => {
    setLoading(true);
    setErrorMessage(null);
    try {
      const result = await fetchAdminAuditLogs({ page: 0, size: 30 });
      setAuditLogs(result.items);
    } catch (err) {
      handleApiError(err, 'Không thể tải nhật ký kiểm toán.');
    } finally {
      setLoading(false);
    }
  }, [handleApiError]);

  const loadPricing = useCallback(async (page = 0) => {
    const seq = ++pricingReqSeqRef.current;
    setLoading(true);
    setErrorMessage(null);
    try {
      const [current, history] = await Promise.all([
        fetchAdminPricing(),
        fetchAdminPricingHistory({ page, size: 10 }),
      ]);
      if (seq !== pricingReqSeqRef.current) return;
      setActivePricing(current);
      setPricingHistory(history.items);
      setPricingPage(history.page);
      setPricingTotalPages(Math.max(1, history.totalPages));
      setPriceSInput(String(current.priceSVnd));
      setPriceMInput(String(current.priceMVnd));
      setPriceLInput(String(current.priceLVnd));
      setRewardBpsInput(String(current.rewardRateBps));
    } catch (err) {
      if (seq !== pricingReqSeqRef.current) return;
      handleApiError(err, 'Không thể tải cấu hình bảng giá.');
    } finally {
      if (seq === pricingReqSeqRef.current) {
        setLoading(false);
      }
    }
  }, [handleApiError]);

  const loadPricingHistoryPage = useCallback(async (page: number) => {
    const seq = ++pricingReqSeqRef.current;
    setLoading(true);
    setErrorMessage(null);
    try {
      const history = await fetchAdminPricingHistory({ page, size: 10 });
      if (seq !== pricingReqSeqRef.current) return;
      setPricingHistory(history.items);
      setPricingPage(history.page);
      setPricingTotalPages(Math.max(1, history.totalPages));
    } catch (err) {
      if (seq !== pricingReqSeqRef.current) return;
      handleApiError(err, 'Không thể tải lịch sử bảng giá.');
    } finally {
      if (seq === pricingReqSeqRef.current) {
        setLoading(false);
      }
    }
  }, [handleApiError]);

  const applyReconciliationOutcome = useCallback(
    (reconResult: PromiseSettledResult<LedgerReconciliationData>) => {
      if (reconResult.status === 'fulfilled') {
        setLedgerReconciliation(reconResult.value);
        setReconError(null);
        setReconStale(false);
        return;
      }
      const err = reconResult.reason;
      if (err instanceof AuthApiError && (err.status === 401 || err.errorCode === 'MFA_REQUIRED')) {
        handleApiError(err, 'Phiên làm việc đã hết hạn.');
        return;
      }
      setReconStale(true);
      setReconError(err instanceof Error ? err.message : 'Không thể tải dữ liệu đối soát sổ cái.');
    },
    [handleApiError]
  );

  const loadLedgerJournals = useCallback(async (page = 0) => {
    const seq = ++ledgerReqSeqRef.current;
    setLoading(true);
    setErrorMessage(null);
    try {
      const [journalsRes, reconRes] = await Promise.allSettled([
        fetchAdminLedgerJournals({ page, size: 10 }),
        fetchAdminLedgerReconciliation(),
      ]);
      if (seq !== ledgerReqSeqRef.current) return;
      if (journalsRes.status === 'fulfilled') {
        setLedgerJournals(journalsRes.value.items);
        setLedgerPage(journalsRes.value.page);
        setLedgerTotalPages(Math.max(1, journalsRes.value.totalPages));
      } else {
        if (
          journalsRes.reason instanceof AuthApiError &&
          (journalsRes.reason.status === 401 || journalsRes.reason.errorCode === 'MFA_REQUIRED')
        ) {
          handleApiError(journalsRes.reason, 'Phiên quản trị đã hết hạn.');
          return;
        }
        handleApiError(journalsRes.reason, 'Không thể tải nhật ký sổ cái bất biến.');
      }
      applyReconciliationOutcome(reconRes);
    } finally {
      if (seq === ledgerReqSeqRef.current) {
        setLoading(false);
      }
    }
  }, [applyReconciliationOutcome, handleApiError]);

  const loadModerationSurveys = useCallback(
    async (page = 0, status = 'PENDING_APPROVAL', query = '') => {
      const seq = ++surveysReqSeqRef.current;
      setLoading(true);
      setErrorMessage(null);
      try {
        const result = await fetchAdminSurveys({ page, size: 10, status, search: query });
        if (seq !== surveysReqSeqRef.current) return;
        setModerationSurveys(result.items);
        setSurveysPage(result.page);
        setSurveysTotalPages(Math.max(1, result.totalPages));
        setApproveKeyBySurvey((prev) => {
          const next = { ...prev };
          for (const item of result.items) {
            if (!next[item.id]) {
              next[item.id] = generateIdempotencyKey(`approve-${item.id}`);
            }
          }
          return next;
        });
      } catch (err) {
        if (seq !== surveysReqSeqRef.current) return;
        handleApiError(err, 'Không thể tải hàng chờ duyệt khảo sát.');
      } finally {
        if (seq === surveysReqSeqRef.current) {
          setLoading(false);
        }
      }
    },
    [handleApiError]
  );

  useEffect(() => {
    if (!isOpen || sessionUser?.role !== 'ADMIN' || !sessionUser.mfaVerified) return;
    if (tab === 'users') {
      loadUsers();
    } else if (tab === 'surveys') {
      loadModerationSurveys(0, 'PENDING_APPROVAL', '');
    } else if (tab === 'pricing') {
      loadPricing(0);
    } else if (tab === 'ledger') {
      loadLedgerJournals(0);
    } else if (tab === 'audit') {
      loadAuditLogs();
    }
  }, [isOpen, tab, sessionUser?.role, sessionUser?.mfaVerified, loadUsers, loadModerationSurveys, loadPricing, loadLedgerJournals, loadAuditLogs]);

  const handleApproveSurvey = async (item: AdminSurveyModerationItem) => {
    const seq = ++surveysReqSeqRef.current;
    const idempotencyKey = approveKeyBySurvey[item.id] || generateIdempotencyKey(`approve-${item.id}`);
    setApproveKeyBySurvey((prev) => ({ ...prev, [item.id]: idempotencyKey }));
    const note = (approveNoteBySurvey[item.id] || '').trim();
    setLoading(true);
    setErrorMessage(null);
    setStatusMessage(null);
    try {
      const result = await approveAdminSurvey(item.id, {
        idempotencyKey,
        note: note || undefined,
      });
      if (seq !== surveysReqSeqRef.current) return;
      setStatusMessage(
        `Đã duyệt khảo sát #${item.id}, tạm giữ ${formatVnd(result.data.totalBudget)} (Hold #${result.data.approvalHoldId ?? '?'}) và chuyển sang ACTIVE.`
      );
      setApproveNoteBySurvey((prev) => ({ ...prev, [item.id]: '' }));
      setApproveKeyBySurvey((prev) => {
        const next = { ...prev };
        delete next[item.id];
        return next;
      });
      const nextPage = moderationSurveys.length === 1 && surveysPage > 0 ? surveysPage - 1 : surveysPage;
      try {
        const refreshed = await fetchAdminSurveys({ page: nextPage, size: 10, status: surveyStatusFilter, search: surveySearch });
        if (seq !== surveysReqSeqRef.current) return;
        setModerationSurveys(refreshed.items);
        setSurveysPage(refreshed.page);
        setSurveysTotalPages(Math.max(1, refreshed.totalPages));
        setApproveKeyBySurvey((prev) => {
          const next = { ...prev };
          for (const row of refreshed.items) {
            if (!next[row.id]) {
              next[row.id] = generateIdempotencyKey(`approve-${row.id}`);
            }
          }
          return next;
        });
      } catch (refreshErr) {
        if (seq !== surveysReqSeqRef.current) return;
        if (
          refreshErr instanceof AuthApiError &&
          (refreshErr.status === 401 || refreshErr.errorCode === 'MFA_REQUIRED')
        ) {
          handleApiError(refreshErr, 'Phiên làm việc đã hết hạn.');
          return;
        }
        setErrorMessage('Đã duyệt khảo sát thành công nhưng chưa tải lại được hàng chờ. Vui lòng nhấn Tìm để làm mới.');
      }
    } catch (err) {
      if (seq !== surveysReqSeqRef.current) return;
      handleApiError(err, 'Không thể phê duyệt khảo sát.');
    } finally {
      if (seq === surveysReqSeqRef.current) {
        setLoading(false);
      }
    }
  };

  const handleRejectSurvey = async (item: AdminSurveyModerationItem) => {
    const reason = (rejectReasonBySurvey[item.id] || '').trim();
    if (reason.length < 10 || reason.length > 500) {
      setErrorMessage('Lý do từ chối khảo sát phải từ 10 đến 500 ký tự.');
      return;
    }
    const seq = ++surveysReqSeqRef.current;
    setLoading(true);
    setErrorMessage(null);
    setStatusMessage(null);
    try {
      await rejectAdminSurvey(item.id, { reason });
      if (seq !== surveysReqSeqRef.current) return;
      setStatusMessage(`Đã từ chối khảo sát #${item.id} và lưu lý do phản hồi.`);
      setRejectReasonBySurvey((prev) => ({ ...prev, [item.id]: '' }));
      const nextPage = moderationSurveys.length === 1 && surveysPage > 0 ? surveysPage - 1 : surveysPage;
      try {
        const refreshed = await fetchAdminSurveys({ page: nextPage, size: 10, status: surveyStatusFilter, search: surveySearch });
        if (seq !== surveysReqSeqRef.current) return;
        setModerationSurveys(refreshed.items);
        setSurveysPage(refreshed.page);
        setSurveysTotalPages(Math.max(1, refreshed.totalPages));
        setApproveKeyBySurvey((prev) => {
          const next = { ...prev };
          for (const row of refreshed.items) {
            if (!next[row.id]) {
              next[row.id] = generateIdempotencyKey(`approve-${row.id}`);
            }
          }
          return next;
        });
      } catch (refreshErr) {
        if (seq !== surveysReqSeqRef.current) return;
        if (
          refreshErr instanceof AuthApiError &&
          (refreshErr.status === 401 || refreshErr.errorCode === 'MFA_REQUIRED')
        ) {
          handleApiError(refreshErr, 'Phiên làm việc đã hết hạn.');
          return;
        }
        setErrorMessage('Đã từ chối khảo sát thành công nhưng chưa tải lại được hàng chờ. Vui lòng nhấn Tìm để làm mới.');
      }
    } catch (err) {
      if (seq !== surveysReqSeqRef.current) return;
      handleApiError(err, 'Không thể từ chối khảo sát.');
    } finally {
      if (seq === surveysReqSeqRef.current) {
        setLoading(false);
      }
    }
  };

  const handleGrantTestCredit = async (e: React.FormEvent) => {
    e.preventDefault();
    const parsedUserId = parseNonNegativeInt(creditTargetUserId);
    const parsedAmount = parseNonNegativeInt(creditAmountInput);
    const trimmedReason = creditReason.trim();
    const trimmedKey = creditIdempotencyKey.trim();

    if (parsedUserId === null || parsedUserId < BigInt(1) || parsedUserId > BigInt(Number.MAX_SAFE_INTEGER)) {
      setErrorMessage('Mã người dùng (userId) phải là số nguyên dương hợp lệ.');
      return;
    }
    if (parsedAmount === null || parsedAmount < BigInt(1) || parsedAmount > MAX_TEST_CREDIT_VND) {
      setErrorMessage('Số tiền cấp thử nghiệm phải từ 1đ đến 100.000.000đ.');
      return;
    }
    if (trimmedReason.length < 3 || trimmedReason.length > 500) {
      setErrorMessage('Lý do cấp số dư phải từ 3 đến 500 ký tự.');
      return;
    }
    if (trimmedKey.length < 1 || trimmedKey.length > 128) {
      setErrorMessage('Khóa chống lặp (idempotencyKey) phải từ 1 đến 128 ký tự.');
      return;
    }

    const seq = ++ledgerReqSeqRef.current;
    setLoading(true);
    setErrorMessage(null);
    setStatusMessage(null);
    try {
      const result = await grantAdminTestCredit({
        targetUserId: Number(parsedUserId),
        amountVnd: Number(parsedAmount),
        reason: trimmedReason,
        idempotencyKey: trimmedKey,
      });
      if (seq !== ledgerReqSeqRef.current) return;
      setCreditReason('');
      setCreditIdempotencyKey(generateIdempotencyKey('sim-credit'));
      setStatusMessage(`${result.message} Mã tham chiếu: ${result.data.referenceCode}.`);
      const [journalsRes, reconRes] = await Promise.allSettled([
        fetchAdminLedgerJournals({ page: 0, size: 10 }),
        fetchAdminLedgerReconciliation(),
      ]);
      if (seq !== ledgerReqSeqRef.current) return;
      if (journalsRes.status === 'fulfilled') {
        setLedgerJournals(journalsRes.value.items);
        setLedgerPage(journalsRes.value.page);
        setLedgerTotalPages(Math.max(1, journalsRes.value.totalPages));
      } else if (
        journalsRes.reason instanceof AuthApiError
        && (journalsRes.reason.status === 401 || journalsRes.reason.errorCode === 'MFA_REQUIRED')
      ) {
        handleApiError(journalsRes.reason, 'Phiên làm việc đã hết hạn.');
        return;
      } else {
        setStatusMessage(`Đã cấp số dư (${result.data.referenceCode}) nhưng chưa tải lại được bảng sổ cái.`);
      }
      applyReconciliationOutcome(reconRes);
    } catch (err) {
      if (seq !== ledgerReqSeqRef.current) return;
      handleApiError(err, 'Không thể cấp số dư thử nghiệm.');
    } finally {
      if (seq === ledgerReqSeqRef.current) {
        setLoading(false);
      }
    }
  };

  const handleReverseJournal = async (journal: LedgerJournalItem) => {
    const reason = (reverseReasonByJournal[journal.id] || '').trim();
    if (reason.length < 3 || reason.length > 500) {
      setErrorMessage('Vui lòng nhập lý do tạo bút toán bù từ 3 đến 500 ký tự.');
      return;
    }

    const existingKey = reverseKeyByJournal[journal.id];
    const idempotencyKey = existingKey || generateIdempotencyKey(`rev-${journal.id}`);
    if (!existingKey) {
      setReverseKeyByJournal((prev) => ({ ...prev, [journal.id]: idempotencyKey }));
    }

    const seq = ++ledgerReqSeqRef.current;
    setLoading(true);
    setErrorMessage(null);
    setStatusMessage(null);
    try {
      const result = await reverseAdminLedgerJournal(journal.id, {
        reason,
        idempotencyKey,
      });
      if (seq !== ledgerReqSeqRef.current) return;
      setReverseReasonByJournal((prev) => ({ ...prev, [journal.id]: '' }));
      setReverseKeyByJournal((prev) => {
        const next = { ...prev };
        delete next[journal.id];
        return next;
      });
      setStatusMessage(`${result.message} Mã bút toán bù: ${result.data.referenceCode}.`);
      const [journalsRes, reconRes] = await Promise.allSettled([
        fetchAdminLedgerJournals({ page: ledgerPage, size: 10 }),
        fetchAdminLedgerReconciliation(),
      ]);
      if (seq !== ledgerReqSeqRef.current) return;
      if (journalsRes.status === 'fulfilled') {
        setLedgerJournals(journalsRes.value.items);
        setLedgerPage(journalsRes.value.page);
        setLedgerTotalPages(Math.max(1, journalsRes.value.totalPages));
      } else if (
        journalsRes.reason instanceof AuthApiError
        && (journalsRes.reason.status === 401 || journalsRes.reason.errorCode === 'MFA_REQUIRED')
      ) {
        handleApiError(journalsRes.reason, 'Phiên làm việc đã hết hạn.');
        return;
      } else {
        setStatusMessage(`Đã tạo bút toán bù (${result.data.referenceCode}) nhưng chưa tải lại được bảng sổ cái.`);
      }
      applyReconciliationOutcome(reconRes);
    } catch (err) {
      if (seq !== ledgerReqSeqRef.current) return;
      handleApiError(err, 'Không thể tạo bút toán bù.');
    } finally {
      if (seq === ledgerReqSeqRef.current) {
        setLoading(false);
      }
    }
  };

  const handleSavePricing = async (e: React.FormEvent) => {
    e.preventDefault();
    const parsedS = parseNonNegativeInt(priceSInput);
    const parsedM = parseNonNegativeInt(priceMInput);
    const parsedL = parseNonNegativeInt(priceLInput);
    const parsedBps = parseNonNegativeInt(rewardBpsInput);
    const trimmedReason = pricingReason.trim();

    if (parsedS === null || parsedM === null || parsedL === null || parsedBps === null) {
      setErrorMessage('Giá VND và tỷ lệ thưởng (basis points) phải là số nguyên không âm.');
      return;
    }
    if (
      parsedS < BigInt(1) || parsedS > MAX_TIER_PRICE_VND
      || parsedM < BigInt(1) || parsedM > MAX_TIER_PRICE_VND
      || parsedL < BigInt(1) || parsedL > MAX_TIER_PRICE_VND
    ) {
      setErrorMessage('Đơn giá mỗi bậc phải nằm trong khoảng 1đ đến 10.000.000đ.');
      return;
    }
    if (parsedS > parsedM || parsedM > parsedL) {
      setErrorMessage('Đơn giá phải thỏa mãn S ≤ M ≤ L.');
      return;
    }
    if (parsedBps > BPS_DENOMINATOR) {
      setErrorMessage('Tỷ lệ thưởng phải nằm trong khoảng 0–10000 basis points (0%–100%).');
      return;
    }
    if (trimmedReason.length < 3 || trimmedReason.length > 500) {
      setErrorMessage('Vui lòng nhập lý do cập nhật bảng giá từ 3 đến 500 ký tự.');
      return;
    }

    setLoading(true);
    setErrorMessage(null);
    setStatusMessage(null);
    try {
      const result = await updateAdminPricing({
        priceSVnd: Number(parsedS),
        priceMVnd: Number(parsedM),
        priceLVnd: Number(parsedL),
        rewardRateBps: Number(parsedBps),
        reason: trimmedReason,
      });
      const seq = ++pricingReqSeqRef.current;
      setActivePricing(result.data);
      setPriceSInput(String(result.data.priceSVnd));
      setPriceMInput(String(result.data.priceMVnd));
      setPriceLInput(String(result.data.priceLVnd));
      setRewardBpsInput(String(result.data.rewardRateBps));
      setPricingReason('');
      setStatusMessage(result.message);
      try {
        const history = await fetchAdminPricingHistory({ page: 0, size: 10 });
        if (seq !== pricingReqSeqRef.current) return;
        setPricingHistory(history.items);
        setPricingPage(history.page);
        setPricingTotalPages(Math.max(1, history.totalPages));
      } catch (refreshErr) {
        if (seq !== pricingReqSeqRef.current) return;
        setStatusMessage(null);
        handleApiError(refreshErr, 'Đã lưu bảng giá mới nhưng chưa tải lại được lịch sử phiên bản.');
      }
    } catch (err) {
      handleApiError(err, 'Không thể cập nhật cấu hình bảng giá.');
    } finally {
      setLoading(false);
    }
  };

  const handleLockToggle = async (target: AdminUserSummary) => {
    const reason = (reasonByUser[target.id] || '').trim();
    if (reason.length < 3) {
      setErrorMessage('Vui lòng nhập lý do tối thiểu 3 ký tự trước khi khóa/mở khóa tài khoản.');
      return;
    }
    setLoading(true);
    setErrorMessage(null);
    setStatusMessage(null);
    try {
      if (target.accountStatus === 'ACTIVE') {
        await lockUserAccount(target.id, reason);
        setStatusMessage(`Đã khóa tài khoản ${target.email} và thu hồi toàn bộ phiên.`);
      } else {
        await unlockUserAccount(target.id, reason);
        setStatusMessage(`Đã mở khóa tài khoản ${target.email}.`);
      }
      setReasonByUser((prev) => ({ ...prev, [target.id]: '' }));
      await loadUsers(search);
    } catch (err) {
      handleApiError(err, 'Thao tác khóa/mở khóa thất bại.');
    } finally {
      setLoading(false);
    }
  };

  const handleRegenerateCodes = async (e: React.FormEvent) => {
    e.preventDefault();
    setLoading(true);
    setErrorMessage(null);
    setStatusMessage(null);
    try {
      const codes = await regenerateAdminRecoveryCodes(totpCode);
      setTotpCode('');
      setNewRecoveryCodes(codes);
      setStatusMessage('Đã tạo 8 mã khôi phục mới. Vui lòng lưu lại ngay (chỉ hiển thị một lần).');
    } catch (err) {
      handleApiError(err, 'Không thể tạo lại mã khôi phục.');
    } finally {
      setLoading(false);
    }
  };

  return (
    <dialog
      ref={dialogRef}
      aria-labelledby={titleId}
      onCancel={(e) => {
        e.preventDefault();
        handleClose();
      }}
      className="m-auto w-full max-w-4xl rounded-2xl border border-slate-200 bg-white p-0 shadow-2xl backdrop:bg-slate-900/60"
    >
      <div className="flex items-center justify-between border-b border-slate-200 px-5 py-4 bg-slate-900 text-white rounded-t-2xl">
        <div className="flex items-center gap-2.5">
          <ShieldCheck className="w-5 h-5 text-amber-400" aria-hidden="true" />
          <div>
            <h2 id={titleId} className="text-base font-bold">
              Quản trị tài khoản &amp; Nhật ký bảo mật
            </h2>
            <p className="text-xs text-slate-300">{sessionUser?.email} (MFA đã xác thực)</p>
          </div>
        </div>
        <button
          type="button"
          onClick={handleClose}
          className="rounded-lg p-1 text-slate-300 hover:bg-slate-800 hover:text-white"
          aria-label="Đóng bảng quản trị"
        >
          <X className="w-5 h-5" />
        </button>
      </div>

      <div
        role="tablist"
        aria-label="Danh mục quản trị"
        className="border-b border-slate-200 bg-slate-50 px-5 py-2 flex items-center gap-2 overflow-x-auto"
      >
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'users'}
          onClick={() => handleTabChange('users')}
          className={`inline-flex items-center gap-1.5 rounded-lg px-3 py-1.5 text-xs font-semibold whitespace-nowrap ${
            tab === 'users' ? 'bg-indigo-950 text-white' : 'text-slate-700 hover:bg-slate-200'
          }`}
        >
          <Users className="w-3.5 h-3.5" aria-hidden="true" />
          Tài khoản
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'surveys'}
          onClick={() => handleTabChange('surveys')}
          className={`inline-flex items-center gap-1.5 rounded-lg px-3 py-1.5 text-xs font-semibold whitespace-nowrap ${
            tab === 'surveys' ? 'bg-indigo-950 text-white' : 'text-slate-700 hover:bg-slate-200'
          }`}
        >
          <ClipboardCheck className="w-3.5 h-3.5" aria-hidden="true" />
          Duyệt khảo sát
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'submissions'}
          onClick={() => handleTabChange('submissions')}
          className={`inline-flex items-center gap-1.5 rounded-lg px-3 py-1.5 text-xs font-semibold whitespace-nowrap ${
            tab === 'submissions' ? 'bg-indigo-950 text-white' : 'text-slate-700 hover:bg-slate-200'
          }`}
        >
          <ShieldAlert className="w-3.5 h-3.5" aria-hidden="true" />
          Kiểm duyệt phản hồi
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'pricing'}
          onClick={() => handleTabChange('pricing')}
          className={`inline-flex items-center gap-1.5 rounded-lg px-3 py-1.5 text-xs font-semibold whitespace-nowrap ${
            tab === 'pricing' ? 'bg-indigo-950 text-white' : 'text-slate-700 hover:bg-slate-200'
          }`}
        >
          <SlidersHorizontal className="w-3.5 h-3.5" aria-hidden="true" />
          Bảng giá
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'ledger'}
          onClick={() => handleTabChange('ledger')}
          className={`inline-flex items-center gap-1.5 rounded-lg px-3 py-1.5 text-xs font-semibold whitespace-nowrap ${
            tab === 'ledger' ? 'bg-indigo-950 text-white' : 'text-slate-700 hover:bg-slate-200'
          }`}
        >
          <Wallet className="w-3.5 h-3.5" aria-hidden="true" />
          Ví test &amp; Sổ cái
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'audit'}
          onClick={() => handleTabChange('audit')}
          className={`inline-flex items-center gap-1.5 rounded-lg px-3 py-1.5 text-xs font-semibold whitespace-nowrap ${
            tab === 'audit' ? 'bg-indigo-950 text-white' : 'text-slate-700 hover:bg-slate-200'
          }`}
        >
          <History className="w-3.5 h-3.5" aria-hidden="true" />
          Audit logs
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'recovery'}
          onClick={() => handleTabChange('recovery')}
          className={`inline-flex items-center gap-1.5 rounded-lg px-3 py-1.5 text-xs font-semibold whitespace-nowrap ${
            tab === 'recovery' ? 'bg-indigo-950 text-white' : 'text-slate-700 hover:bg-slate-200'
          }`}
        >
          <RefreshCw className="w-3.5 h-3.5" aria-hidden="true" />
          Mã khôi phục MFA
        </button>
      </div>

      <div role="tabpanel" className="max-h-[70vh] overflow-y-auto p-5 space-y-4">
        {errorMessage && (
          <div role="alert" className="flex items-start gap-2 rounded-lg border border-red-200 bg-red-50 p-3 text-xs text-red-800">
            <AlertCircle className="w-4 h-4 shrink-0 mt-0.5" aria-hidden="true" />
            <span>{errorMessage}</span>
          </div>
        )}
        {statusMessage && (
          <div role="status" className="rounded-lg border border-emerald-200 bg-emerald-50 p-3 text-xs text-emerald-900">
            {statusMessage}
          </div>
        )}

        {tab === 'users' && (
          <div className="space-y-3">
            <form
              onSubmit={(e) => {
                e.preventDefault();
                loadUsers(search);
              }}
              className="flex gap-2"
            >
              <input
                type="search"
                value={search}
                onChange={(e) => setSearch(e.target.value)}
                placeholder="Tìm theo email, họ tên hoặc MSSV tự khai..."
                className="flex-1 rounded-lg border border-slate-300 px-3 py-2 text-xs focus:border-indigo-600 focus:outline-none"
              />
              <button
                type="submit"
                disabled={loading}
                className="rounded-lg bg-slate-900 px-4 py-2 text-xs font-semibold text-white hover:bg-slate-800 disabled:opacity-60"
              >
                Tìm
              </button>
            </form>

            <div className="overflow-x-auto rounded-lg border border-slate-200">
              <table className="min-w-full divide-y divide-slate-200 text-xs">
                <thead className="bg-slate-50 text-left text-slate-600">
                  <tr>
                    <th scope="col" className="px-3 py-2 font-semibold">Email / Tên</th>
                    <th scope="col" className="px-3 py-2 font-semibold">Vai trò</th>
                    <th scope="col" className="px-3 py-2 font-semibold">Trạng thái</th>
                    <th scope="col" className="px-3 py-2 font-semibold">Thao tác khóa / mở khóa</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100 bg-white">
                  {users.map((u) => (
                    <tr key={u.id}>
                      <td className="px-3 py-2">
                        <div className="font-semibold text-slate-900">{u.email}</div>
                        <div className="text-slate-500">{u.fullName}</div>
                      </td>
                      <td className="px-3 py-2 font-mono text-[11px]">{u.role}</td>
                      <td className="px-3 py-2">
                        <span
                          className={`inline-block rounded-full px-2 py-0.5 text-[11px] font-semibold ${
                            u.accountStatus === 'ACTIVE'
                              ? 'bg-emerald-100 text-emerald-800'
                              : 'bg-red-100 text-red-800'
                          }`}
                        >
                          {u.accountStatus}
                        </span>
                      </td>
                      <td className="px-3 py-2">
                        {u.role === 'ADMIN' ? (
                          <span className="text-slate-400 italic">Bảo vệ</span>
                        ) : (
                          <div className="flex items-center gap-2">
                            <input
                              type="text"
                              maxLength={500}
                              placeholder="Lý do (≥3 ký tự)"
                              value={reasonByUser[u.id] || ''}
                              onChange={(e) =>
                                setReasonByUser((prev) => ({ ...prev, [u.id]: e.target.value }))
                              }
                              className="w-40 rounded border border-slate-300 px-2 py-1 text-[11px]"
                            />
                            <button
                              type="button"
                              disabled={loading}
                              onClick={() => handleLockToggle(u)}
                              className={`inline-flex items-center gap-1 rounded px-2.5 py-1 text-[11px] font-semibold text-white disabled:opacity-60 ${
                                u.accountStatus === 'ACTIVE'
                                  ? 'bg-red-700 hover:bg-red-800'
                                  : 'bg-emerald-700 hover:bg-emerald-800'
                              }`}
                            >
                              {u.accountStatus === 'ACTIVE' ? (
                                <>
                                  <Lock className="w-3 h-3" aria-hidden="true" /> Khóa
                                </>
                              ) : (
                                <>
                                  <Unlock className="w-3 h-3" aria-hidden="true" /> Mở
                                </>
                              )}
                            </button>
                          </div>
                        )}
                      </td>
                    </tr>
                  ))}
                  {users.length === 0 && !loading && (
                    <tr>
                      <td colSpan={4} className="px-3 py-6 text-center text-slate-500">
                        Không có tài khoản phù hợp.
                      </td>
                    </tr>
                  )}
                </tbody>
              </table>
            </div>
          </div>
        )}

        {tab === 'pricing' && (() => {
          const previewS = calculatePreviewVnd(priceSInput, rewardBpsInput);
          const previewM = calculatePreviewVnd(priceMInput, rewardBpsInput);
          const previewL = calculatePreviewVnd(priceLInput, rewardBpsInput);
          const parsedBps = parseNonNegativeInt(rewardBpsInput);
          return (
            <div className="space-y-4">
              <div className="rounded-lg border border-amber-200 bg-amber-50 p-3 text-xs text-amber-950 space-y-1">
                <p className="font-semibold">
                  Chế độ mô phỏng ({activePricing?.releaseMode || 'SIMULATED'}) · Đơn vị {activePricing?.currencyCode || 'VND'} · Làm tròn {activePricing?.roundingMode || 'HALF_UP_1_VND'}
                </p>
                <p>
                  Bậc thời lượng: S (≤{activePricing?.tierSMaxMinutes ?? 5}p), M ({(activePricing?.tierSMaxMinutes ?? 5) + 1}–{activePricing?.tierMMaxMinutes ?? 10}p), L ({(activePricing?.tierMMaxMinutes ?? 10) + 1}–{activePricing?.tierLMaxMinutes ?? 20}p). Khảo sát &gt;20 phút hiện chưa hỗ trợ.
                </p>
                <p className="font-medium">
                  Đổi cấu hình chỉ áp dụng cho khảo sát mới; cam kết/snapshot giá khảo sát cũ giữ nguyên bất biến.
                </p>
              </div>

              <form onSubmit={handleSavePricing} className="rounded-lg border border-slate-200 bg-slate-50/70 p-4 space-y-4 text-xs">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <h3 className="font-bold text-slate-900">
                    Cập nhật bảng giá mới (hiện tại: v{activePricing?.version ?? '-'})
                  </h3>
                  {parsedBps !== null && parsedBps <= BPS_DENOMINATOR && (
                    <span className="font-mono text-[11px] text-indigo-950 bg-indigo-50 px-2 py-0.5 rounded">
                      Tỷ lệ thưởng: {formatBpsPercent(Number(parsedBps))} ({parsedBps.toString()} bps)
                    </span>
                  )}
                </div>

                <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-3">
                  <div>
                    <label htmlFor={priceSInputId} className="block font-semibold text-slate-700 mb-1">
                      Giá bậc S (≤{activePricing?.tierSMaxMinutes ?? 5}p, VND)
                    </label>
                    <input
                      id={priceSInputId}
                      type="text"
                      inputMode="numeric"
                      maxLength={12}
                      required
                      aria-invalid={previewS === null}
                      aria-describedby={priceSHintId}
                      value={priceSInput}
                      onChange={(e) => setPriceSInput(e.target.value)}
                      className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 font-mono text-xs"
                    />
                    <p id={priceSHintId} className={`mt-1 text-[11px] tabular-nums ${previewS ? 'text-slate-600' : 'text-red-700'}`}>
                      {previewS ? `R: ${formatVnd(previewS.reward)} · F: ${formatVnd(previewS.fee)}` : 'Nhập số nguyên 1–10.000.000đ'}
                    </p>
                  </div>
                  <div>
                    <label htmlFor={priceMInputId} className="block font-semibold text-slate-700 mb-1">
                      Giá bậc M ({(activePricing?.tierSMaxMinutes ?? 5) + 1}–{activePricing?.tierMMaxMinutes ?? 10}p, VND)
                    </label>
                    <input
                      id={priceMInputId}
                      type="text"
                      inputMode="numeric"
                      maxLength={12}
                      required
                      aria-invalid={previewM === null}
                      aria-describedby={priceMHintId}
                      value={priceMInput}
                      onChange={(e) => setPriceMInput(e.target.value)}
                      className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 font-mono text-xs"
                    />
                    <p id={priceMHintId} className={`mt-1 text-[11px] tabular-nums ${previewM ? 'text-slate-600' : 'text-red-700'}`}>
                      {previewM ? `R: ${formatVnd(previewM.reward)} · F: ${formatVnd(previewM.fee)}` : 'Nhập số nguyên 1–10.000.000đ'}
                    </p>
                  </div>
                  <div>
                    <label htmlFor={priceLInputId} className="block font-semibold text-slate-700 mb-1">
                      Giá bậc L ({(activePricing?.tierMMaxMinutes ?? 10) + 1}–{activePricing?.tierLMaxMinutes ?? 20}p, VND)
                    </label>
                    <input
                      id={priceLInputId}
                      type="text"
                      inputMode="numeric"
                      maxLength={12}
                      required
                      aria-invalid={previewL === null}
                      aria-describedby={priceLHintId}
                      value={priceLInput}
                      onChange={(e) => setPriceLInput(e.target.value)}
                      className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 font-mono text-xs"
                    />
                    <p id={priceLHintId} className={`mt-1 text-[11px] tabular-nums ${previewL ? 'text-slate-600' : 'text-red-700'}`}>
                      {previewL ? `R: ${formatVnd(previewL.reward)} · F: ${formatVnd(previewL.fee)}` : 'Nhập số nguyên 1–10.000.000đ'}
                    </p>
                  </div>
                  <div>
                    <label htmlFor={rewardBpsInputId} className="block font-semibold text-slate-700 mb-1">
                      Tỷ lệ thưởng (bps, 0–10000)
                    </label>
                    <input
                      id={rewardBpsInputId}
                      type="text"
                      inputMode="numeric"
                      maxLength={12}
                      required
                      aria-invalid={parsedBps === null || parsedBps > BPS_DENOMINATOR}
                      aria-describedby={rewardBpsHintId}
                      value={rewardBpsInput}
                      onChange={(e) => setRewardBpsInput(e.target.value)}
                      className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 font-mono text-xs"
                    />
                    <p id={rewardBpsHintId} className={`mt-1 text-[11px] ${parsedBps !== null && parsedBps <= BPS_DENOMINATOR ? 'text-slate-500' : 'text-red-700'}`}>
                      {parsedBps !== null && parsedBps <= BPS_DENOMINATOR ? '6000 bps = 60.00%' : 'Nhập số nguyên 0–10000 bps'}
                    </p>
                  </div>
                </div>

                <div className="flex flex-col sm:flex-row gap-2 sm:items-end">
                  <div className="flex-1">
                    <label htmlFor={pricingReasonInputId} className="block font-semibold text-slate-700 mb-1">
                      Lý do cập nhật (bắt buộc, lưu audit log)
                    </label>
                    <input
                      id={pricingReasonInputId}
                      type="text"
                      maxLength={500}
                      required
                      placeholder="VD: Điều chỉnh tỷ lệ thưởng cho đợt thử nghiệm Q2"
                      value={pricingReason}
                      onChange={(e) => setPricingReason(e.target.value)}
                      className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-xs"
                    />
                  </div>
                  <button
                    type="submit"
                    disabled={loading}
                    className="rounded-lg bg-indigo-950 px-4 py-2 text-xs font-semibold text-white hover:bg-indigo-900 disabled:opacity-60 shrink-0"
                  >
                    Phát hành phiên bản mới
                  </button>
                </div>
              </form>

              <div className="overflow-x-auto rounded-lg border border-slate-200">
                <table className="min-w-full divide-y divide-slate-200 text-xs">
                  <thead className="bg-slate-50 text-left text-slate-600">
                    <tr>
                      <th scope="col" className="px-3 py-2 font-semibold">Phiên bản</th>
                      <th scope="col" className="px-3 py-2 font-semibold">Giá S / M / L</th>
                      <th scope="col" className="px-3 py-2 font-semibold">Thưởng</th>
                      <th scope="col" className="px-3 py-2 font-semibold">Lý do</th>
                      <th scope="col" className="px-3 py-2 font-semibold">Người cập nhật / Thời gian</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-slate-100 bg-white">
                    {pricingHistory.map((item) => (
                      <tr key={item.id}>
                        <td className="px-3 py-2 font-mono whitespace-nowrap">
                          <span className="font-bold text-slate-900">v{item.version}</span>{' '}
                          {item.active && (
                            <span className="rounded-full bg-emerald-100 px-2 py-0.5 text-[10px] font-sans font-semibold text-emerald-800">
                              Đang áp dụng
                            </span>
                          )}
                        </td>
                        <td className="px-3 py-2 font-mono tabular-nums whitespace-nowrap">
                          {formatVnd(item.priceSVnd)} / {formatVnd(item.priceMVnd)} / {formatVnd(item.priceLVnd)}
                        </td>
                        <td className="px-3 py-2 font-mono tabular-nums whitespace-nowrap">
                          {formatBpsPercent(item.rewardRateBps)} ({item.rewardRateBps} bps)
                        </td>
                        <td className="px-3 py-2 text-slate-700">{item.changeReason}</td>
                        <td className="px-3 py-2 text-slate-500 whitespace-nowrap">
                          <div>{item.createdByEmail || 'Hệ thống (seed)'}</div>
                          <div className="text-[11px]">
                            {item.createdAt ? new Date(item.createdAt).toLocaleString('vi-VN') : '-'}
                          </div>
                        </td>
                      </tr>
                    ))}
                    {pricingHistory.length === 0 && !loading && (
                      <tr>
                        <td colSpan={5} className="px-3 py-6 text-center text-slate-500">
                          Chưa có lịch sử cấu hình bảng giá.
                        </td>
                      </tr>
                    )}
                  </tbody>
                </table>
              </div>

              {pricingTotalPages > 1 && (
                <div className="flex items-center justify-between text-xs text-slate-600">
                  <span>
                    Trang {pricingPage + 1} / {pricingTotalPages}
                  </span>
                  <div className="flex gap-2">
                    <button
                      type="button"
                      disabled={loading || pricingPage <= 0}
                      onClick={() => loadPricingHistoryPage(pricingPage - 1)}
                      className="rounded-lg border border-slate-300 bg-white px-3 py-1 font-semibold hover:bg-slate-50 disabled:opacity-50"
                    >
                      Trước
                    </button>
                    <button
                      type="button"
                      disabled={loading || pricingPage + 1 >= pricingTotalPages}
                      onClick={() => loadPricingHistoryPage(pricingPage + 1)}
                      className="rounded-lg border border-slate-300 bg-white px-3 py-1 font-semibold hover:bg-slate-50 disabled:opacity-50"
                    >
                      Sau
                    </button>
                  </div>
                </div>
              )}
            </div>
          );
        })()}

        {tab === 'ledger' && (
          <div className="space-y-4">
            <div className="rounded-lg border border-amber-300 bg-amber-50 p-3 text-xs text-amber-950 space-y-1">
              <p className="font-bold">
                MÔ PHỎNG (SIMULATED) — KHÔNG QUY ĐỔI TIỀN THẬT (Gate B đang đóng)
              </p>
              <p>
                Mọi bút toán trong sổ cái đều bất biến (chặn UPDATE/DELETE ở PostgreSQL). Điều chỉnh sai sót chỉ thực hiện bằng bút toán bù đảo chiều (COMPENSATING_REVERSAL) và có ghi nhận audit log.
              </p>
            </div>

            {reconError && (
              <div role="alert" className="rounded-lg border border-amber-300 bg-amber-50 px-3 py-2 text-xs text-amber-950 flex items-center justify-between gap-2">
                <span>Lỗi tải đối soát: {reconError}{ledgerReconciliation ? ' (đang hiển thị dữ liệu cũ)' : ''}</span>
                <button
                  type="button"
                  disabled={loading}
                  onClick={() => void loadLedgerJournals(ledgerPage)}
                  className="rounded border border-amber-400 bg-white px-2.5 py-1 text-[11px] font-semibold hover:bg-amber-100 disabled:opacity-50"
                >
                  Thử lại
                </button>
              </div>
            )}

            {ledgerReconciliation && (
              <div
                role={ledgerReconciliation.allInvariantsMatch && !reconStale ? 'status' : 'alert'}
                className={`rounded-lg border p-3.5 text-xs space-y-2 ${
                  ledgerReconciliation.allInvariantsMatch && !reconStale
                    ? 'border-emerald-300 bg-emerald-50/70 text-emerald-950'
                    : reconStale
                      ? 'border-amber-300 bg-amber-50/70 text-amber-950'
                      : 'border-rose-300 bg-rose-50 text-rose-950'
                }`}
              >
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <div className="font-bold flex items-center gap-1.5">
                    {reconStale ? (
                      <AlertTriangle className="w-4 h-4 text-amber-700" aria-hidden="true" />
                    ) : ledgerReconciliation.allInvariantsMatch ? (
                      <CheckCircle2 className="w-4 h-4 text-emerald-700" aria-hidden="true" />
                    ) : (
                      <AlertTriangle className="w-4 h-4 text-rose-700" aria-hidden="true" />
                    )}
                    <span>
                      Đối soát sổ cái ({ledgerReconciliation.bookCode}):{' '}
                      {reconStale
                        ? 'DỮ LIỆU CŨ — CẦN LÀM MỚI'
                        : ledgerReconciliation.allInvariantsMatch
                          ? 'KHỚP TOÀN VẸN'
                          : 'PHÁT HIỆN LỆCH'}
                    </span>
                  </div>
                  <button
                    type="button"
                    disabled={loading}
                    onClick={() => void loadLedgerJournals(ledgerPage)}
                    className="rounded border border-current/25 bg-white/80 px-2.5 py-1 text-[11px] font-semibold hover:bg-white disabled:opacity-50"
                  >
                    Làm mới đối soát
                  </button>
                </div>
                <div className="grid grid-cols-2 sm:grid-cols-4 gap-2 tabular-nums">
                  <div className="rounded bg-white/75 border border-black/5 px-2.5 py-1.5">
                    <div className="text-[10px] opacity-80">Tổng DEBIT / CREDIT</div>
                    <div className="font-semibold">
                      {formatVnd(ledgerReconciliation.totalDebitVnd)} / {formatVnd(ledgerReconciliation.totalCreditVnd)}
                    </div>
                  </div>
                  <div className="rounded bg-white/75 border border-black/5 px-2.5 py-1.5">
                    <div className="text-[10px] opacity-80">Bút toán lệch / rỗng</div>
                    <div className="font-semibold">{ledgerReconciliation.unbalancedJournalCount}</div>
                  </div>
                  <div className="rounded bg-white/75 border border-black/5 px-2.5 py-1.5">
                    <div className="text-[10px] opacity-80">Ví khả dụng / Sổ cái</div>
                    <div className="font-semibold">
                      {formatVnd(ledgerReconciliation.totalWalletAvailableColumnVnd)} / {formatVnd(ledgerReconciliation.ledgerWalletAvailableNetVnd)}{' '}
                      <span aria-hidden="true">{ledgerReconciliation.walletAvailableMatches ? '✓' : '✗'}</span>
                      <span className="sr-only">{ledgerReconciliation.walletAvailableMatches ? 'Khớp' : 'Lệch'}</span>
                    </div>
                  </div>
                  <div className="rounded bg-white/75 border border-black/5 px-2.5 py-1.5">
                    <div className="text-[10px] opacity-80">Ví tạm giữ / Sổ cái</div>
                    <div className="font-semibold">
                      {formatVnd(ledgerReconciliation.totalWalletPendingColumnVnd)} / {formatVnd(ledgerReconciliation.ledgerWalletPendingNetVnd)}{' '}
                      <span aria-hidden="true">{ledgerReconciliation.walletPendingMatches ? '✓' : '✗'}</span>
                      <span className="sr-only">{ledgerReconciliation.walletPendingMatches ? 'Khớp' : 'Lệch'}</span>
                    </div>
                  </div>
                </div>
                <div className="flex flex-wrap gap-x-4 gap-y-1 text-[11px] tabular-nums opacity-90">
                  <span>
                    Hold ACTIVE / survey_free: {formatVnd(ledgerReconciliation.totalActiveHoldRemainingColumnVnd)} / {formatVnd(ledgerReconciliation.ledgerSurveyFreeNetVnd)}{' '}
                    (<span aria-hidden="true">{ledgerReconciliation.holdRemainingMatches ? '✓' : '✗'}</span>
                    <span className="sr-only">{ledgerReconciliation.holdRemainingMatches ? 'Khớp' : 'Lệch'}</span>)
                  </span>
                  <span>Chờ duyệt SV: {formatVnd(ledgerReconciliation.accountNetBalancesVnd.student_pending ?? 0)}</span>
                  <span>Dự phòng khiếu nại: {formatVnd(ledgerReconciliation.accountNetBalancesVnd.rejection_reserve ?? 0)}</span>
                  <span>Doanh thu nền tảng: {formatVnd(ledgerReconciliation.accountNetBalancesVnd.platform_revenue ?? 0)}</span>
                </div>
              </div>
            )}

            <form onSubmit={handleGrantTestCredit} className="rounded-lg border border-slate-200 bg-slate-50/70 p-4 space-y-3 text-xs">
              <h3 className="font-bold text-slate-900">Cấp số dư thử nghiệm (chỉ chế độ SIMULATED)</h3>
              <div className="grid grid-cols-1 sm:grid-cols-3 gap-3">
                <div>
                  <label htmlFor={creditUserInputId} className="block font-semibold text-slate-700 mb-1">
                    User ID nhận số dư
                  </label>
                  <input
                    id={creditUserInputId}
                    type="text"
                    inputMode="numeric"
                    maxLength={12}
                    required
                    placeholder="VD: 2"
                    value={creditTargetUserId}
                    onChange={(e) => setCreditTargetUserId(e.target.value)}
                    className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 font-mono text-xs"
                  />
                </div>
                <div>
                  <label htmlFor={creditAmountInputId} className="block font-semibold text-slate-700 mb-1">
                    Số tiền VND (1–100.000.000đ)
                  </label>
                  <input
                    id={creditAmountInputId}
                    type="text"
                    inputMode="numeric"
                    maxLength={12}
                    required
                    value={creditAmountInput}
                    onChange={(e) => setCreditAmountInput(e.target.value)}
                    className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 font-mono text-xs"
                  />
                </div>
                <div>
                  <label htmlFor={creditKeyInputId} className="block font-semibold text-slate-700 mb-1">
                    Idempotency key
                  </label>
                  <div className="flex gap-1.5">
                    <input
                      id={creditKeyInputId}
                      type="text"
                      maxLength={128}
                      required
                      value={creditIdempotencyKey}
                      onChange={(e) => setCreditIdempotencyKey(e.target.value)}
                      className="flex-1 min-w-0 rounded-lg border border-slate-300 bg-white px-2.5 py-2 font-mono text-[11px]"
                    />
                    <button
                      type="button"
                      onClick={() => setCreditIdempotencyKey(generateIdempotencyKey('sim-credit'))}
                      className="rounded-lg border border-slate-300 bg-white px-2.5 py-2 text-[11px] font-semibold text-slate-700 hover:bg-slate-100 shrink-0"
                    >
                      Mới
                    </button>
                  </div>
                </div>
              </div>
              <div className="flex flex-col sm:flex-row gap-2 sm:items-end">
                <div className="flex-1">
                  <label htmlFor={creditReasonInputId} className="block font-semibold text-slate-700 mb-1">
                    Lý do cấp số dư (bắt buộc, lưu audit log &amp; hiển thị trong lịch sử ví người nhận)
                  </label>
                  <input
                    id={creditReasonInputId}
                    type="text"
                    maxLength={500}
                    required
                    placeholder="VD: Cấp ngân sách kiểm thử khảo sát nhóm NCKH"
                    value={creditReason}
                    onChange={(e) => setCreditReason(e.target.value)}
                    className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-xs"
                  />
                </div>
                <button
                  type="submit"
                  disabled={loading}
                  className="rounded-lg bg-indigo-950 px-4 py-2 text-xs font-semibold text-white hover:bg-indigo-900 disabled:opacity-60 shrink-0"
                >
                  Cấp số dư test
                </button>
              </div>
            </form>

            <div className="overflow-x-auto rounded-lg border border-slate-200">
              <table className="min-w-full divide-y divide-slate-200 text-xs">
                <thead className="bg-slate-50 text-left text-slate-600">
                  <tr>
                    <th scope="col" className="px-3 py-2 font-semibold">Mã tham chiếu / Sự kiện</th>
                    <th scope="col" className="px-3 py-2 font-semibold">Số tiền</th>
                    <th scope="col" className="px-3 py-2 font-semibold">Bút toán Nợ / Có</th>
                    <th scope="col" className="px-3 py-2 font-semibold">Thời gian / Actor</th>
                    <th scope="col" className="px-3 py-2 font-semibold">Bút toán bù</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100 bg-white">
                  {ledgerJournals.map((j) => {
                    const isSurveyHold =
                      j.eventType === 'HOLD_BUDGET' && j.entries.some((e) => e.surveyId !== null);
                    const reversible =
                      !isSurveyHold && j.reversesJournalId === null && j.reversedByJournalId === null;
                    return (
                      <tr key={j.id}>
                        <td className="px-3 py-2 align-top">
                          <div className="font-mono font-semibold text-slate-900">{j.referenceCode}</div>
                          <div className="text-[11px] font-semibold text-indigo-900">{j.eventType} ({j.bookCode})</div>
                          {j.description && <div className="text-[11px] text-slate-600 max-w-xs">{j.description}</div>}
                        </td>
                        <td className="px-3 py-2 align-top font-mono font-semibold tabular-nums whitespace-nowrap">
                          {formatVnd(j.totalAmountVnd)}
                        </td>
                        <td className="px-3 py-2 align-top font-mono text-[11px] space-y-0.5">
                          {j.entries.map((entry) => (
                            <div key={entry.id} className="whitespace-nowrap">
                              <span className={entry.direction === 'DEBIT' ? 'text-rose-700 font-semibold' : 'text-emerald-700 font-semibold'}>
                                {entry.direction === 'DEBIT' ? 'Dr' : 'Cr'}
                              </span>{' '}
                              {entry.accountCode}: {formatVnd(entry.amountVnd)}
                            </div>
                          ))}
                        </td>
                        <td className="px-3 py-2 align-top text-slate-500 whitespace-nowrap">
                          <div>{j.actorEmail || (j.actorUserId ? `User #${j.actorUserId}` : '-')}</div>
                          <div className="text-[11px]">
                            {j.createdAt ? new Date(j.createdAt).toLocaleString('vi-VN') : '-'}
                          </div>
                        </td>
                        <td className="px-3 py-2 align-top">
                          {j.reversesJournalId !== null ? (
                            <span className="inline-block rounded-full bg-amber-100 px-2 py-0.5 text-[10px] font-semibold text-amber-900">
                              Đảo #{j.reversesJournalId}
                            </span>
                          ) : j.reversedByJournalId !== null ? (
                            <span className="inline-block rounded-full bg-slate-100 px-2 py-0.5 text-[10px] font-semibold text-slate-700">
                              Đã bù #{j.reversedByJournalId}
                            </span>
                          ) : isSurveyHold ? (
                            <span className="inline-block rounded bg-slate-100 px-2 py-1 text-[10px] font-medium text-slate-700 max-w-36">
                              Gắn khảo sát — chỉ giải phóng qua luồng hủy/đóng khảo sát
                            </span>
                          ) : reversible ? (
                            <div className="flex flex-col gap-1.5 min-w-36">
                              <input
                                type="text"
                                maxLength={500}
                                aria-label={`Lý do bút toán bù cho ${j.referenceCode}`}
                                placeholder="Lý do đảo (≥3 ký tự)"
                                value={reverseReasonByJournal[j.id] || ''}
                                onChange={(e) =>
                                  setReverseReasonByJournal((prev) => ({ ...prev, [j.id]: e.target.value }))
                                }
                                className="rounded border border-slate-300 px-2 py-1 text-[11px]"
                              />
                              <button
                                type="button"
                                disabled={loading}
                                onClick={() => handleReverseJournal(j)}
                                className="rounded bg-rose-700 px-2.5 py-1 text-[11px] font-semibold text-white hover:bg-rose-800 disabled:opacity-60"
                              >
                                Tạo bút toán bù
                              </button>
                            </div>
                          ) : null}
                        </td>
                      </tr>
                    );
                  })}
                  {ledgerJournals.length === 0 && !loading && (
                    <tr>
                      <td colSpan={5} className="px-3 py-6 text-center text-slate-500">
                        Chưa có bút toán sổ cái nào.
                      </td>
                    </tr>
                  )}
                </tbody>
              </table>
            </div>

            {ledgerTotalPages > 1 && (
              <div className="flex items-center justify-between text-xs text-slate-600">
                <span>
                  Trang {ledgerPage + 1} / {ledgerTotalPages}
                </span>
                <div className="flex gap-2">
                  <button
                    type="button"
                    disabled={loading || ledgerPage <= 0}
                    onClick={() => loadLedgerJournals(ledgerPage - 1)}
                    className="rounded-lg border border-slate-300 bg-white px-3 py-1 font-semibold hover:bg-slate-50 disabled:opacity-50"
                  >
                    Trước
                  </button>
                  <button
                    type="button"
                    disabled={loading || ledgerPage + 1 >= ledgerTotalPages}
                    onClick={() => loadLedgerJournals(ledgerPage + 1)}
                    className="rounded-lg border border-slate-300 bg-white px-3 py-1 font-semibold hover:bg-slate-50 disabled:opacity-50"
                  >
                    Sau
                  </button>
                </div>
              </div>
            )}
          </div>
        )}

        {tab === 'surveys' && (
          <div className="space-y-4">
            <div className="flex flex-wrap items-center gap-2">
              <select
                aria-label="Lọc trạng thái khảo sát"
                value={surveyStatusFilter}
                onChange={(e) => {
                  const next = e.target.value as 'PENDING_APPROVAL' | 'ACTIVE' | 'REJECTED' | 'ALL';
                  setSurveyStatusFilter(next);
                  void loadModerationSurveys(0, next, surveySearch);
                }}
                className="rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-xs font-medium text-slate-800"
              >
                <option value="PENDING_APPROVAL">Chờ duyệt (PENDING_APPROVAL)</option>
                <option value="ACTIVE">Đã duyệt / Đang mở (ACTIVE)</option>
                <option value="REJECTED">Đã từ chối (REJECTED)</option>
                <option value="ALL">Tất cả trạng thái</option>
              </select>
              <form
                onSubmit={(e) => {
                  e.preventDefault();
                  void loadModerationSurveys(0, surveyStatusFilter, surveySearch);
                }}
                className="flex flex-1 min-w-[200px] gap-2"
              >
                <input
                  type="text"
                  aria-label="Tìm kiếm khảo sát trong hàng chờ duyệt"
                  value={surveySearch}
                  onChange={(e) => setSurveySearch(e.target.value)}
                  placeholder="Tìm theo tiêu đề, email người đăng hoặc URL..."
                  className="flex-1 rounded-lg border border-slate-300 px-3 py-1.5 text-xs"
                />
                <button
                  type="submit"
                  disabled={loading}
                  className="rounded-lg bg-slate-900 px-3 py-1.5 text-xs font-semibold text-white hover:bg-slate-800 disabled:opacity-50"
                >
                  Tìm
                </button>
              </form>
            </div>

            {moderationSurveys.length === 0 && !loading ? (
              <div className="rounded-lg border border-dashed border-slate-300 bg-slate-50 px-4 py-8 text-center text-xs text-slate-500">
                Không có khảo sát nào phù hợp bộ lọc hiện tại.
              </div>
            ) : (
              <div className="space-y-3">
                {moderationSurveys.map((item) => {
                  const isOwnSurvey = sessionUser?.userId === item.creatorId;
                  const insufficientFunds = BigInt(item.creatorAvailableBalanceVnd) < BigInt(item.totalBudget);
                  return (
                    <article
                      key={item.id}
                      className="rounded-xl border border-slate-200 bg-white p-4 space-y-3 text-xs"
                    >
                      <div className="flex flex-wrap items-start justify-between gap-2">
                        <div className="space-y-1 min-w-0">
                          <div className="flex flex-wrap items-center gap-2">
                            <span className="font-mono text-[11px] text-slate-500">#{item.id}</span>
                            <span className="rounded-full border border-indigo-200 bg-indigo-50 px-2 py-0.5 text-[11px] font-semibold text-indigo-900">
                              {item.status}
                            </span>
                            {item.pricingTier && (
                              <span className="rounded bg-slate-100 px-2 py-0.5 font-mono text-[11px] text-slate-800">
                                Bậc {item.pricingTier} • v{item.pricingConfigVersion ?? '?'}
                              </span>
                            )}
                            {item.punycodeHost && (
                              <span className="inline-flex items-center gap-1 rounded bg-rose-100 px-2 py-0.5 text-[11px] font-semibold text-rose-900">
                                <AlertTriangle className="w-3 h-3" aria-hidden="true" />
                                Punycode / Homograph warning
                              </span>
                            )}
                            {!item.knownFormProvider && (
                              <span className="inline-flex items-center gap-1 rounded bg-amber-100 px-2 py-0.5 text-[11px] font-semibold text-amber-950">
                                <AlertTriangle className="w-3 h-3" aria-hidden="true" />
                                Domain ngoài danh sách quen thuộc ({item.externalFormHost || 'unknown'})
                              </span>
                            )}
                          </div>
                          <h3 className="text-sm font-bold text-slate-900 break-words">{item.title}</h3>
                          <p className="text-slate-600">
                            Người đăng: <strong>{item.creatorFullName}</strong> ({item.creatorEmail})
                          </p>
                        </div>

                        <div className="rounded-lg border border-slate-200 bg-slate-50 px-3 py-2 text-right font-mono tabular-nums shrink-0">
                          <div className="font-sans text-[11px] text-slate-500">Ngân sách cần giữ</div>
                          <div className="text-sm font-bold text-indigo-950">{formatVnd(item.totalBudget)}</div>
                          <div className={`font-sans text-[11px] ${insufficientFunds ? 'font-semibold text-rose-700' : 'text-emerald-700'}`}>
                            Ví khả dụng: <span className="font-mono">{formatVnd(item.creatorAvailableBalanceVnd)}</span>
                          </div>
                        </div>
                      </div>

                      <div className="grid grid-cols-1 md:grid-cols-2 gap-3 rounded-lg bg-slate-50 p-3 text-slate-700">
                        <div>
                          <span className="block font-semibold text-slate-900">Mục đích nghiên cứu:</span>
                          <p className="whitespace-pre-wrap">{item.researchPurpose || '—'}</p>
                        </div>
                        <div>
                          <span className="block font-semibold text-slate-900">Nội dung đồng ý tham gia:</span>
                          <p className="whitespace-pre-wrap">{item.consentText || '—'}</p>
                        </div>
                      </div>

                      <div className="flex flex-wrap items-center justify-between gap-2 text-slate-600">
                        <a
                          href={item.externalFormUrl}
                          target="_blank"
                          rel="noopener noreferrer"
                          className="inline-flex items-center gap-1 font-mono text-indigo-700 hover:underline break-all"
                        >
                          <span>{item.externalFormUrl}</span>
                          <ExternalLink className="w-3.5 h-3.5 shrink-0" aria-hidden="true" />
                        </a>
                        <span className="tabular-nums">
                          {item.durationMinutes} phút × {item.targetResponses} mẫu • Thưởng SV {formatVnd(item.rewardPerResponse)}/mẫu
                        </span>
                      </div>

                      {item.status === 'PENDING_APPROVAL' && (
                        isOwnSurvey ? (
                          <div className="rounded-lg border border-amber-300 bg-amber-50 px-3 py-2 text-amber-950">
                            Bạn là người tạo khảo sát này — không thể tự phê duyệt hoặc tự từ chối (chống xung đột lợi ích).
                          </div>
                        ) : (
                          <div className="grid grid-cols-1 lg:grid-cols-2 gap-3 pt-2 border-t border-slate-100">
                            <div className="space-y-2">
                              <input
                                type="text"
                                maxLength={500}
                                aria-label={`Ghi chú phê duyệt cho khảo sát #${item.id}`}
                                placeholder="Ghi chú phê duyệt (tùy chọn)"
                                value={approveNoteBySurvey[item.id] || ''}
                                onChange={(e) =>
                                  setApproveNoteBySurvey((prev) => ({ ...prev, [item.id]: e.target.value }))
                                }
                                className="w-full rounded-lg border border-slate-300 px-3 py-1.5 text-xs"
                              />
                              <button
                                type="button"
                                disabled={loading}
                                onClick={() => void handleApproveSurvey(item)}
                                className="inline-flex items-center gap-1.5 rounded-lg bg-emerald-700 px-3.5 py-2 font-semibold text-white hover:bg-emerald-800 disabled:opacity-50"
                              >
                                <CheckCircle2 className="w-4 h-4" aria-hidden="true" />
                                <span>Duyệt &amp; Tạm giữ {formatVnd(item.totalBudget)}</span>
                              </button>
                            </div>
                            <div className="space-y-2">
                              <input
                                type="text"
                                maxLength={500}
                                aria-label={`Lý do từ chối khảo sát #${item.id}`}
                                placeholder="Lý do từ chối bắt buộc (10–500 ký tự)"
                                value={rejectReasonBySurvey[item.id] || ''}
                                onChange={(e) =>
                                  setRejectReasonBySurvey((prev) => ({ ...prev, [item.id]: e.target.value }))
                                }
                                className="w-full rounded-lg border border-slate-300 px-3 py-1.5 text-xs"
                              />
                              <button
                                type="button"
                                disabled={loading}
                                onClick={() => void handleRejectSurvey(item)}
                                className="inline-flex items-center gap-1.5 rounded-lg border border-rose-300 bg-rose-50 px-3.5 py-2 font-semibold text-rose-800 hover:bg-rose-100 disabled:opacity-50"
                              >
                                <span>Từ chối khảo sát</span>
                              </button>
                            </div>
                          </div>
                        )
                      )}

                      {item.status === 'ACTIVE' && item.approvalHoldId != null && (
                        <div className="rounded-lg border border-emerald-200 bg-emerald-50 px-3 py-2 text-emerald-950">
                          Đã duyệt bởi <strong>{item.approvedByEmail || `#${item.approvedBy}`}</strong> • Hold <code className="font-mono">#{item.approvalHoldId}</code> • Journal <code className="font-mono">#{item.approvalJournalId}</code>
                        </div>
                      )}

                      {item.status === 'REJECTED' && item.rejectionReason && (
                        <div className="rounded-lg border border-rose-200 bg-rose-50 px-3 py-2 text-rose-900">
                          Từ chối bởi <strong>{item.rejectedByEmail || `#${item.rejectedBy}`}</strong>: {item.rejectionReason}
                        </div>
                      )}
                    </article>
                  );
                })}
              </div>
            )}

            {surveysTotalPages > 1 && (
              <div className="flex items-center justify-between text-xs text-slate-600">
                <span>Trang {surveysPage + 1} / {surveysTotalPages}</span>
                <div className="flex gap-2">
                  <button
                    type="button"
                    disabled={loading || surveysPage <= 0}
                    onClick={() => void loadModerationSurveys(surveysPage - 1, surveyStatusFilter, surveySearch)}
                    className="rounded-lg border border-slate-300 bg-white px-3 py-1 font-semibold hover:bg-slate-50 disabled:opacity-50"
                  >
                    Trước
                  </button>
                  <button
                    type="button"
                    disabled={loading || surveysPage + 1 >= surveysTotalPages}
                    onClick={() => void loadModerationSurveys(surveysPage + 1, surveyStatusFilter, surveySearch)}
                    className="rounded-lg border border-slate-300 bg-white px-3 py-1 font-semibold hover:bg-slate-50 disabled:opacity-50"
                  >
                    Sau
                  </button>
                </div>
              </div>
            )}
          </div>
        )}

        {tab === 'audit' && (
          <div className="overflow-x-auto rounded-lg border border-slate-200">
            <table className="min-w-full divide-y divide-slate-200 text-xs">
              <thead className="bg-slate-50 text-left text-slate-600">
                <tr>
                  <th scope="col" className="px-3 py-2 font-semibold">Thời gian</th>
                  <th scope="col" className="px-3 py-2 font-semibold">Hành động</th>
                  <th scope="col" className="px-3 py-2 font-semibold">Actor</th>
                  <th scope="col" className="px-3 py-2 font-semibold">Target</th>
                  <th scope="col" className="px-3 py-2 font-semibold">Lý do</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100 bg-white">
                {auditLogs.map((log) => (
                  <tr key={log.id}>
                    <td className="px-3 py-2 whitespace-nowrap text-slate-500">
                      {log.createdAt ? new Date(log.createdAt).toLocaleString('vi-VN') : '-'}
                    </td>
                    <td className="px-3 py-2 font-mono text-[11px] font-semibold text-indigo-950">
                      {log.action}
                    </td>
                    <td className="px-3 py-2">{log.actorEmail || '-'}</td>
                    <td className="px-3 py-2">{log.targetEmail || '-'}</td>
                    <td className="px-3 py-2 text-slate-600">{log.reason || '-'}</td>
                  </tr>
                ))}
                {auditLogs.length === 0 && !loading && (
                  <tr>
                    <td colSpan={5} className="px-3 py-6 text-center text-slate-500">
                      Chưa có bản ghi kiểm toán.
                    </td>
                  </tr>
                )}
              </tbody>
            </table>
          </div>
        )}

        {isOpen && tab === 'submissions' && sessionUser?.role === 'ADMIN' && Boolean(sessionUser.mfaVerified) && (
          <AdminManualSubmissionsTab
            currentAdminUserId={sessionUser.userId}
            onApiError={handleApiError}
            onStatus={setStatusMessage}
            onError={setErrorMessage}
          />
        )}

        {tab === 'recovery' && (
          <div className="space-y-4 max-w-md">
            <p className="text-xs text-slate-600">
              Tạo lại bộ 8 mã khôi phục mới (toàn bộ mã cũ sẽ bị vô hiệu hóa ngay). Bắt buộc nhập mã TOTP mới từ ứng dụng xác thực.
            </p>
            <form onSubmit={handleRegenerateCodes} className="flex gap-2">
              <input
                type="text"
                inputMode="numeric"
                required
                placeholder="Mã TOTP 6 số"
                value={totpCode}
                onChange={(e) => setTotpCode(e.target.value)}
                className="flex-1 rounded-lg border border-slate-300 px-3 py-2 text-center font-mono text-sm tracking-widest"
              />
              <button
                type="submit"
                disabled={loading}
                className="rounded-lg bg-amber-600 px-4 py-2 text-xs font-semibold text-white hover:bg-amber-700 disabled:opacity-60"
              >
                Tạo lại mã
              </button>
            </form>
            {newRecoveryCodes.length > 0 && (
              <div className="grid grid-cols-2 gap-2 rounded-lg border border-amber-200 bg-amber-50 p-3 font-mono text-sm font-semibold text-amber-950">
                {newRecoveryCodes.map((rc) => (
                  <div key={rc} className="rounded bg-white px-2.5 py-1.5 text-center border border-amber-200">
                    {rc}
                  </div>
                ))}
              </div>
            )}
          </div>
        )}
      </div>
    </dialog>
  );
};
