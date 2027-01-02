import {
  AuthSessionUser,
  parseJsonEnvelope,
  requestWithCsrf,
} from '../auth/authApi';

export interface AdminMfaSetupData {
  base32Secret: string;
  otpAuthUri: string;
  issuer: string;
  accountEmail: string;
}

export interface AdminMfaConfirmData {
  user: AuthSessionUser;
  recoveryCodes: string[];
}

export interface AdminMfaRecoverData {
  user: AuthSessionUser;
  remainingRecoveryCodes: number;
}

export interface AdminUserSummary {
  id: number;
  email: string;
  fullName: string;
  role: string;
  accountStatus: string;
  mssv: string | null;
  facultyName: string | null;
  majorName: string | null;
  academicYear: number | null;
  lockedAt: string | null;
  lockReason: string | null;
  createdAt: string | null;
  updatedAt: string | null;
}

export interface AuditLogEntry {
  id: number;
  action: string;
  actorUserId: number | null;
  actorEmail: string | null;
  targetUserId: number | null;
  targetEmail: string | null;
  reason: string | null;
  clientIp: string | null;
  metadataJson: string | null;
  createdAt: string | null;
}

export interface PagedResult<T> {
  items: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface PricingConfigData {
  id: number;
  version: number;
  active: boolean;
  currencyCode: string;
  roundingMode: string;
  releaseMode: string;
  maxSupportedDurationMinutes: number;
  tierSMaxMinutes: number;
  tierMMaxMinutes: number;
  tierLMaxMinutes: number;
  priceSVnd: number;
  priceMVnd: number;
  priceLVnd: number;
  rewardRateBps: number;
  tierSRewardVnd: number;
  tierSPlatformFeeVnd: number;
  tierMRewardVnd: number;
  tierMPlatformFeeVnd: number;
  tierLRewardVnd: number;
  tierLPlatformFeeVnd: number;
  changeReason: string;
  createdBy: number | null;
  createdByEmail: string | null;
  createdAt: string | null;
}

export interface UpdatePricingConfigPayload {
  priceSVnd: number;
  priceMVnd: number;
  priceLVnd: number;
  rewardRateBps: number;
  tierSMaxMinutes?: number;
  tierMMaxMinutes?: number;
  tierLMaxMinutes?: number;
  reason: string;
}

export interface LedgerEntryItem {
  id: number;
  walletId: number | null;
  accountCode: string;
  direction: 'DEBIT' | 'CREDIT';
  amountVnd: number;
  balanceAfterVnd: number | null;
  surveyId: number | null;
  createdAt: string | null;
}

export interface LedgerJournalItem {
  id: number;
  bookCode: string;
  currencyCode: string;
  eventType: string;
  referenceCode: string;
  idempotencyKey: string | null;
  reversesJournalId: number | null;
  reversedByJournalId: number | null;
  actorUserId: number | null;
  actorEmail: string | null;
  description: string | null;
  totalAmountVnd: number;
  createdAt: string | null;
  entries: LedgerEntryItem[];
}

export interface AdminTestCreditPayload {
  targetUserId: number;
  amountVnd: number;
  reason: string;
  idempotencyKey: string;
}

export interface ReverseJournalPayload {
  reason: string;
  idempotencyKey: string;
}

export interface AdminSurveyModerationItem {
  id: number;
  creatorId: number;
  creatorEmail: string;
  creatorFullName: string;
  creatorAvailableBalanceVnd: number;
  researchGroupId: number | null;
  title: string;
  description: string | null;
  researchPurpose: string | null;
  consentText: string | null;
  externalFormUrl: string;
  externalFormHost: string | null;
  knownFormProvider: boolean;
  punycodeHost: boolean;
  durationMinutes: number;
  targetResponses: number;
  pricePerResponse: number;
  rewardPerResponse: number;
  platformFeePerResponse: number;
  totalBudget: number;
  pricingTier: string | null;
  pricingConfigVersion: number | null;
  rewardRateBpsSnapshot: number | null;
  status: string;
  targetFaculty: string | null;
  targetMajor: string | null;
  targetAcademicYear: number | null;
  targetBatch: number | null;
  deadlineAt: string | null;
  submittedAt: string | null;
  quoteConfirmedAt: string | null;
  quoteConfirmedBudgetVnd: number | null;
  approvedAt: string | null;
  approvedBy: number | null;
  approvedByEmail: string | null;
  approvalNote: string | null;
  approvalHoldId: number | null;
  approvalJournalId: number | null;
  rejectedAt: string | null;
  rejectedBy: number | null;
  rejectedByEmail: string | null;
  rejectionReason: string | null;
  releaseMode: string;
  createdAt: string | null;
  updatedAt: string | null;
}

export interface ApproveSurveyPayload {
  idempotencyKey: string;
  note?: string;
}

export interface RejectSurveyPayload {
  reason: string;
}

export async function adminPasswordLogin(email: string, password: string): Promise<{
  data: AuthSessionUser;
  message: string;
}> {
  const envelope = await requestWithCsrf<AuthSessionUser>('POST', '/api/admin/auth/login', {
    email,
    password,
  });
  return { data: envelope.data as AuthSessionUser, message: envelope.message };
}

export async function beginAdminMfaSetup(): Promise<AdminMfaSetupData> {
  const envelope = await requestWithCsrf<AdminMfaSetupData>('POST', '/api/admin/mfa/setup');
  return envelope.data as AdminMfaSetupData;
}

export async function confirmAdminMfa(code: string): Promise<AdminMfaConfirmData> {
  const envelope = await requestWithCsrf<AdminMfaConfirmData>('POST', '/api/admin/mfa/confirm', {
    code,
  });
  return envelope.data as AdminMfaConfirmData;
}

export async function verifyAdminMfa(code: string): Promise<AuthSessionUser> {
  const envelope = await requestWithCsrf<AuthSessionUser>('POST', '/api/admin/mfa/verify', {
    code,
  });
  return envelope.data as AuthSessionUser;
}

export async function recoverAdminMfa(code: string): Promise<AdminMfaRecoverData> {
  const envelope = await requestWithCsrf<AdminMfaRecoverData>('POST', '/api/admin/mfa/recover', {
    code,
  });
  return envelope.data as AdminMfaRecoverData;
}

export async function regenerateAdminRecoveryCodes(totpCode: string): Promise<string[]> {
  const envelope = await requestWithCsrf<{ recoveryCodes: string[] }>(
    'POST',
    '/api/admin/mfa/recovery-codes/regenerate',
    { code: totpCode }
  );
  return envelope.data?.recoveryCodes ?? [];
}

export async function fetchAdminUsers(params: {
  page?: number;
  size?: number;
  search?: string;
  role?: string;
  status?: string;
} = {}): Promise<PagedResult<AdminUserSummary>> {
  const query = new URLSearchParams();
  query.set('page', String(params.page ?? 0));
  query.set('size', String(params.size ?? 20));
  if (params.search?.trim()) query.set('search', params.search.trim());
  if (params.role?.trim()) query.set('role', params.role.trim());
  if (params.status?.trim()) query.set('status', params.status.trim());

  const response = await fetch(`/api/admin/users?${query.toString()}`, {
    method: 'GET',
    credentials: 'same-origin',
  });
  const envelope = await parseJsonEnvelope<PagedResult<AdminUserSummary>>(response);
  return envelope.data as PagedResult<AdminUserSummary>;
}

export async function lockUserAccount(userId: number, reason: string): Promise<AdminUserSummary> {
  const envelope = await requestWithCsrf<AdminUserSummary>(
    'POST',
    `/api/admin/users/${userId}/lock`,
    { reason }
  );
  return envelope.data as AdminUserSummary;
}

export async function unlockUserAccount(userId: number, reason: string): Promise<AdminUserSummary> {
  const envelope = await requestWithCsrf<AdminUserSummary>(
    'POST',
    `/api/admin/users/${userId}/unlock`,
    { reason }
  );
  return envelope.data as AdminUserSummary;
}

export async function fetchAdminAuditLogs(params: {
  page?: number;
  size?: number;
  targetUserId?: number;
  action?: string;
} = {}): Promise<PagedResult<AuditLogEntry>> {
  const query = new URLSearchParams();
  query.set('page', String(params.page ?? 0));
  query.set('size', String(params.size ?? 20));
  if (params.targetUserId !== undefined) query.set('targetUserId', String(params.targetUserId));
  if (params.action?.trim()) query.set('action', params.action.trim());

  const response = await fetch(`/api/admin/audit-logs?${query.toString()}`, {
    method: 'GET',
    credentials: 'same-origin',
  });
  const envelope = await parseJsonEnvelope<PagedResult<AuditLogEntry>>(response);
  return envelope.data as PagedResult<AuditLogEntry>;
}

export async function fetchAdminPricing(): Promise<PricingConfigData> {
  const response = await fetch('/api/admin/pricing', {
    method: 'GET',
    credentials: 'same-origin',
  });
  const envelope = await parseJsonEnvelope<PricingConfigData>(response);
  return envelope.data as PricingConfigData;
}

export async function updateAdminPricing(
  payload: UpdatePricingConfigPayload
): Promise<{ data: PricingConfigData; message: string }> {
  const envelope = await requestWithCsrf<PricingConfigData>('PUT', '/api/admin/pricing', payload);
  return { data: envelope.data as PricingConfigData, message: envelope.message };
}

export async function fetchAdminPricingHistory(params: {
  page?: number;
  size?: number;
} = {}): Promise<PagedResult<PricingConfigData>> {
  const query = new URLSearchParams();
  query.set('page', String(params.page ?? 0));
  query.set('size', String(params.size ?? 20));

  const response = await fetch(`/api/admin/pricing/history?${query.toString()}`, {
    method: 'GET',
    credentials: 'same-origin',
  });
  const envelope = await parseJsonEnvelope<PagedResult<PricingConfigData>>(response);
  return envelope.data as PagedResult<PricingConfigData>;
}

export async function grantAdminTestCredit(
  payload: AdminTestCreditPayload
): Promise<{ data: LedgerJournalItem; message: string }> {
  const envelope = await requestWithCsrf<LedgerJournalItem>(
    'POST',
    '/api/admin/wallet/test-credit',
    payload
  );
  return { data: envelope.data as LedgerJournalItem, message: envelope.message };
}

export interface LedgerReconciliationData {
  bookCode: string;
  releaseMode: string;
  journalCount: number;
  entryCount: number;
  totalDebitVnd: number;
  totalCreditVnd: number;
  balanced: boolean;
  unbalancedJournalCount: number;
  accountNetBalancesVnd: Record<string, number>;
  totalWalletAvailableColumnVnd: number;
  ledgerWalletAvailableNetVnd: number;
  walletAvailableMatches: boolean;
  totalWalletPendingColumnVnd: number;
  ledgerWalletPendingNetVnd: number;
  walletPendingMatches: boolean;
  totalActiveHoldRemainingColumnVnd: number;
  ledgerSurveyFreeNetVnd: number;
  holdRemainingMatches: boolean;
  allInvariantsMatch: boolean;
  checkedAt: string;
}

export async function fetchAdminLedgerReconciliation(): Promise<LedgerReconciliationData> {
  const response = await fetch('/api/admin/ledger/reconciliation', {
    method: 'GET',
    credentials: 'same-origin',
  });
  const envelope = await parseJsonEnvelope<LedgerReconciliationData>(response);
  return envelope.data as LedgerReconciliationData;
}

export async function fetchAdminLedgerJournals(params: {
  page?: number;
  size?: number;
  userId?: number;
  eventType?: string;
  referenceCode?: string;
} = {}): Promise<PagedResult<LedgerJournalItem>> {
  const query = new URLSearchParams();
  query.set('page', String(params.page ?? 0));
  query.set('size', String(params.size ?? 15));
  if (params.userId !== undefined) query.set('userId', String(params.userId));
  if (params.eventType?.trim()) query.set('eventType', params.eventType.trim());
  if (params.referenceCode?.trim()) query.set('referenceCode', params.referenceCode.trim());

  const response = await fetch(`/api/admin/ledger/journals?${query.toString()}`, {
    method: 'GET',
    credentials: 'same-origin',
  });
  const envelope = await parseJsonEnvelope<PagedResult<LedgerJournalItem>>(response);
  return envelope.data as PagedResult<LedgerJournalItem>;
}

export async function reverseAdminLedgerJournal(
  journalId: number,
  payload: ReverseJournalPayload
): Promise<{ data: LedgerJournalItem; message: string }> {
  const envelope = await requestWithCsrf<LedgerJournalItem>(
    'POST',
    `/api/admin/ledger/journals/${journalId}/reverse`,
    payload
  );
  return { data: envelope.data as LedgerJournalItem, message: envelope.message };
}

export async function fetchAdminSurveys(params: {
  page?: number;
  size?: number;
  status?: string;
  search?: string;
} = {}): Promise<PagedResult<AdminSurveyModerationItem>> {
  const query = new URLSearchParams();
  query.set('page', String(params.page ?? 0));
  query.set('size', String(params.size ?? 15));
  if (params.status?.trim()) query.set('status', params.status.trim());
  if (params.search?.trim()) query.set('search', params.search.trim());

  const response = await fetch(`/api/admin/surveys?${query.toString()}`, {
    method: 'GET',
    credentials: 'same-origin',
  });
  const envelope = await parseJsonEnvelope<PagedResult<AdminSurveyModerationItem>>(response);
  return envelope.data as PagedResult<AdminSurveyModerationItem>;
}

export async function approveAdminSurvey(
  surveyId: number,
  payload: ApproveSurveyPayload
): Promise<{ data: AdminSurveyModerationItem; message: string }> {
  const envelope = await requestWithCsrf<AdminSurveyModerationItem>(
    'POST',
    `/api/admin/surveys/${surveyId}/approve`,
    payload
  );
  return { data: envelope.data as AdminSurveyModerationItem, message: envelope.message };
}

export async function rejectAdminSurvey(
  surveyId: number,
  payload: RejectSurveyPayload
): Promise<{ data: AdminSurveyModerationItem; message: string }> {
  const envelope = await requestWithCsrf<AdminSurveyModerationItem>(
    'POST',
    `/api/admin/surveys/${surveyId}/reject`,
    payload
  );
  return { data: envelope.data as AdminSurveyModerationItem, message: envelope.message };
}

export async function fetchAdminSubmissions(params: {
  surveyId?: number;
  status?: string;
  search?: string;
  page?: number;
  size?: number;
} = {}): Promise<PagedResult<import('../survey/surveyApi').SurveySubmissionReviewItem>> {
  const query = new URLSearchParams();
  query.set('page', String(params.page ?? 0));
  query.set('size', String(params.size ?? 20));
  if (params.surveyId !== undefined) query.set('surveyId', String(params.surveyId));
  if (params.status?.trim()) query.set('status', params.status.trim());
  if (params.search?.trim()) query.set('search', params.search.trim());

  const response = await fetch(`/api/admin/submissions?${query.toString()}`, {
    method: 'GET',
    credentials: 'same-origin',
  });
  const envelope = await parseJsonEnvelope<PagedResult<import('../survey/surveyApi').SurveySubmissionReviewItem>>(response);
  return envelope.data as PagedResult<import('../survey/surveyApi').SurveySubmissionReviewItem>;
}

export async function approveAdminSubmission(
  submissionId: number,
  payload: { reviewNote?: string; idempotencyKey?: string } = {}
): Promise<{ item: import('../survey/surveyApi').SurveySubmissionReviewItem; message: string }> {
  const envelope = await requestWithCsrf<import('../survey/surveyApi').SurveySubmissionReviewItem>(
    'POST',
    `/api/admin/submissions/${submissionId}/approve`,
    payload
  );
  return {
    item: envelope.data as import('../survey/surveyApi').SurveySubmissionReviewItem,
    message: envelope.message,
  };
}

export async function rejectAdminSubmission(
  submissionId: number,
  payload: { reasonCode: import('../survey/surveyApi').RejectionReasonCode; reason: string; idempotencyKey?: string }
): Promise<{ item: import('../survey/surveyApi').SurveySubmissionReviewItem; message: string }> {
  const envelope = await requestWithCsrf<import('../survey/surveyApi').SurveySubmissionReviewItem>(
    'POST',
    `/api/admin/submissions/${submissionId}/reject`,
    payload
  );
  return {
    item: envelope.data as import('../survey/surveyApi').SurveySubmissionReviewItem,
    message: envelope.message,
  };
}
