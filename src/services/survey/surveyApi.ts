import { parseJsonEnvelope, requestWithCsrf } from '../auth/authApi';
import { validateExternalFormUrl } from './surveyValidation';

export type SurveyStatus =
  | 'DRAFT'
  | 'PENDING_APPROVAL'
  | 'ACTIVE'
  | 'PAUSED'
  | 'COMPLETED'
  | 'CLOSED'
  | 'REJECTED'
  | 'CANCELLED';

export interface BackendSurvey {
  id: number;
  creatorId: number;
  researchGroupId: number | null;
  title: string;
  description: string | null;
  researchPurpose: string | null;
  consentText: string | null;
  externalFormUrl: string;
  durationMinutes: number;
  targetResponses: number;
  currentResponses: number;
  pricePerResponse: number;
  rewardPerResponse: number;
  platformFeePerResponse: number;
  totalBudget: number;
  pricingTier: 'S' | 'M' | 'L' | null;
  pricingConfigVersion: number | null;
  rewardRateBpsSnapshot: number | null;
  pricingSnapshotAt: string | null;
  status: SurveyStatus;
  targetFaculty: string | null;
  targetMajor: string | null;
  targetAcademicYear: number | null;
  targetBatch: number | null;
  deadlineAt: string | null;
  submittedAt: string | null;
  quoteConfirmedAt: string | null;
  quoteConfirmedBudgetVnd: number | null;
  approvedAt: string | null;
  approvalHoldId: number | null;
  rejectedAt: string | null;
  rejectionReason: string | null;
  cancelledAt: string | null;
  pausedAt?: string | null;
  resumedAt?: string | null;
  deadlineExtendedAt?: string | null;
  deadlineExtensionCount?: number | null;
  releaseMode: string;
  secretCompletionCode?: string;
  createdAt: string;
  updatedAt: string;
  remainingSlots?: number;
  deadlinePassed?: boolean;
  ownSurvey?: boolean;
  eligibleByProfile?: boolean;
  eligibilityReasons?: string[];
  acceptingParticipation?: boolean;
  participationBlockReason?: string | null;
  creatorDisplayName?: string | null;
  researchGroupName?: string | null;
  researchGroupAdvisor?: string | null;
}

export interface PagedResult<T> {
  items: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export type SurveyCatalogSort = 'newest' | 'reward_desc' | 'duration_asc' | 'deadline_asc';

export interface SurveyCatalogItem {
  id: number;
  title: string;
  description: string | null;
  researchPurpose: string | null;
  consentText: string | null;
  externalFormUrl: string;
  durationMinutes: number;
  targetResponses: number;
  currentResponses: number;
  remainingSlots: number;
  rewardPerResponse: number;
  pricingTier: 'S' | 'M' | 'L' | null;
  status: SurveyStatus;
  targetFaculty: string | null;
  targetMajor: string | null;
  targetAcademicYear: number | null;
  targetBatch: number | null;
  deadlineAt: string | null;
  deadlinePassed: boolean;
  approvedAt: string | null;
  createdAt: string;
  creatorDisplayName: string | null;
  researchGroupName: string | null;
  researchGroupAdvisor: string | null;
  ownSurvey: boolean;
  eligibleByProfile: boolean;
  eligibilityReasons: string[];
  acceptingParticipation: boolean;
  participationBlockReason: string | null;
  releaseMode: string;
}

export interface SurveyCatalogQuery {
  page?: number;
  size?: number;
  search?: string;
  faculty?: string;
  major?: string;
  academicYear?: number | null;
  pricingTier?: '' | 'S' | 'M' | 'L';
  maxDurationMinutes?: number | null;
  minRewardVnd?: number | null;
  eligibleOnly?: boolean;
  sort?: SurveyCatalogSort;
}

export interface CreatorDashboardSummary {
  totalSurveys: number;
  draftCount: number;
  pendingApprovalCount: number;
  activeCount: number;
  pausedCount: number;
  completedCount: number;
  closedCount: number;
  rejectedCount: number;
  cancelledCount: number;
  publishedTargetResponses: number;
  publishedCurrentResponses: number;
  walletAvailableBalanceVnd: number;
  walletPendingBalanceVnd: number;
  totalActiveHoldAmountVnd: number;
  totalActiveHoldRemainingVnd: number;
  releaseMode: string;
}

export interface CreatorSurveyDashboardItem {
  id: number;
  creatorId: number;
  researchGroupId: number | null;
  researchGroupName: string | null;
  researchGroupAdvisor: string | null;
  title: string;
  description: string | null;
  researchPurpose: string | null;
  consentText: string | null;
  externalFormUrl: string;
  durationMinutes: number;
  targetResponses: number;
  currentResponses: number;
  remainingSlots: number;
  pricePerResponse: number;
  rewardPerResponse: number;
  platformFeePerResponse: number;
  totalBudget: number;
  pricingTier: 'S' | 'M' | 'L' | null;
  pricingConfigVersion: number | null;
  rewardRateBpsSnapshot: number | null;
  pricingSnapshotAt: string | null;
  status: SurveyStatus;
  targetFaculty: string | null;
  targetMajor: string | null;
  targetAcademicYear: number | null;
  targetBatch: number | null;
  deadlineAt: string | null;
  deadlinePassed: boolean;
  submittedAt: string | null;
  quoteConfirmedAt: string | null;
  quoteConfirmedBudgetVnd: number | null;
  approvedAt: string | null;
  approvalNote: string | null;
  approvalHoldId: number | null;
  holdStatus: string | null;
  holdAmountVnd: number | null;
  holdRemainingVnd: number | null;
  rejectedAt: string | null;
  rejectionReason: string | null;
  cancelledAt: string | null;
  pausedAt: string | null;
  resumedAt: string | null;
  deadlineExtendedAt: string | null;
  deadlineExtensionCount: number | null;
  secretCompletionCode?: string | null;
  releaseMode: string;
  createdAt: string;
  updatedAt: string;
}

export interface CreatorDashboardQuery {
  page?: number;
  size?: number;
  status?: 'ALL' | SurveyStatus;
  search?: string;
}

export interface CreatorDashboardData {
  summary: CreatorDashboardSummary;
  surveys: PagedResult<CreatorSurveyDashboardItem>;
}

export interface PublicPricingConfig {
  id: number;
  version: number;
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
}

export interface PricingQuoteData {
  pricingConfigId: number;
  pricingConfigVersion: number;
  pricingTier: 'S' | 'M' | 'L';
  durationMinutes: number;
  targetResponses: number;
  currencyCode: string;
  roundingMode: string;
  rewardRateBps: number;
  pricePerResponse: number;
  rewardPerResponse: number;
  platformFeePerResponse: number;
  totalBudget: number;
  totalRewardBudget: number;
  totalPlatformFee: number;
  releaseMode: string;
}

export interface WalletSummaryData {
  walletId: number | null;
  userId: number;
  bookCode: string;
  releaseMode: string;
  availableBalance: number;
  pendingBalance: number;
  totalEarned: number;
  studentPendingRewardVnd?: number;
  studentWithdrawingVnd?: number;
  creatorSurveyEscrowVnd?: number;
}

export interface SurveyDraftPayload {
  title: string;
  description?: string | null;
  researchPurpose?: string | null;
  consentText?: string | null;
  externalFormUrl: string;
  durationMinutes: number;
  targetResponses: number;
  researchGroupId?: number | null;
  targetFaculty?: string | null;
  targetMajor?: string | null;
  targetAcademicYear?: number | null;
  targetBatch?: number | null;
  deadlineAt?: string | null;
  secretCompletionCode?: string | null;
}

export interface SubmitForApprovalPayload {
  confirmedPricingConfigVersion: number;
  confirmedTotalBudgetVnd: number;
  consentDisclaimerConfirmed: boolean;
}

export async function fetchActivePricing(): Promise<PublicPricingConfig> {
  const response = await fetch('/api/pricing/active', {
    method: 'GET',
    credentials: 'same-origin',
  });
  const envelope = await parseJsonEnvelope<PublicPricingConfig>(response);
  return envelope.data as PublicPricingConfig;
}

export async function requestPricingQuote(
  durationMinutes: number,
  targetResponses: number
): Promise<PricingQuoteData> {
  const envelope = await requestWithCsrf<PricingQuoteData>('POST', '/api/pricing/quote', {
    durationMinutes,
    targetResponses,
  });
  return envelope.data as PricingQuoteData;
}

export async function fetchMyWallet(): Promise<WalletSummaryData> {
  const response = await fetch('/api/wallet/me', {
    method: 'GET',
    credentials: 'same-origin',
  });
  const envelope = await parseJsonEnvelope<WalletSummaryData>(response);
  return envelope.data as WalletSummaryData;
}

export async function fetchMySurveys(): Promise<BackendSurvey[]> {
  const response = await fetch('/api/surveys/mine', {
    method: 'GET',
    credentials: 'same-origin',
  });
  const envelope = await parseJsonEnvelope<BackendSurvey[]>(response);
  return (envelope.data as BackendSurvey[]) || [];
}

export async function fetchSurveyCatalog(
  query: SurveyCatalogQuery = {}
): Promise<PagedResult<SurveyCatalogItem>> {
  const params = new URLSearchParams();
  if (query.page !== undefined) params.set('page', String(query.page));
  if (query.size !== undefined) params.set('size', String(query.size));
  if (query.search?.trim()) params.set('search', query.search.trim());
  if (query.faculty?.trim()) params.set('faculty', query.faculty.trim());
  if (query.major?.trim()) params.set('major', query.major.trim());
  if (query.academicYear !== undefined && query.academicYear !== null) {
    params.set('academicYear', String(query.academicYear));
  }
  if (query.pricingTier) params.set('pricingTier', query.pricingTier);
  if (query.maxDurationMinutes !== undefined && query.maxDurationMinutes !== null) {
    params.set('maxDurationMinutes', String(query.maxDurationMinutes));
  }
  if (query.minRewardVnd !== undefined && query.minRewardVnd !== null) {
    params.set('minRewardVnd', String(query.minRewardVnd));
  }
  if (query.eligibleOnly) params.set('eligibleOnly', 'true');
  if (query.sort) params.set('sort', query.sort);

  const qs = params.toString();
  const response = await fetch(`/api/surveys/catalog${qs ? `?${qs}` : ''}`, {
    method: 'GET',
    credentials: 'same-origin',
  });
  const envelope = await parseJsonEnvelope<PagedResult<SurveyCatalogItem>>(response);
  return envelope.data as PagedResult<SurveyCatalogItem>;
}

export async function fetchSurveyDetail(surveyId: number): Promise<BackendSurvey> {
  const response = await fetch(`/api/surveys/${surveyId}`, {
    method: 'GET',
    credentials: 'same-origin',
  });
  const envelope = await parseJsonEnvelope<BackendSurvey>(response);
  return envelope.data as BackendSurvey;
}

export async function fetchCreatorDashboard(
  query: CreatorDashboardQuery = {}
): Promise<CreatorDashboardData> {
  const params = new URLSearchParams();
  if (query.page !== undefined) params.set('page', String(query.page));
  if (query.size !== undefined) params.set('size', String(query.size));
  if (query.status) params.set('status', query.status);
  if (query.search?.trim()) params.set('search', query.search.trim());

  const qs = params.toString();
  const response = await fetch(`/api/surveys/creator/dashboard${qs ? `?${qs}` : ''}`, {
    method: 'GET',
    credentials: 'same-origin',
  });
  const envelope = await parseJsonEnvelope<CreatorDashboardData>(response);
  return envelope.data as CreatorDashboardData;
}

export async function fetchCreatorSurveyDetail(
  surveyId: number
): Promise<CreatorSurveyDashboardItem> {
  const response = await fetch(`/api/surveys/creator/surveys/${surveyId}`, {
    method: 'GET',
    credentials: 'same-origin',
  });
  const envelope = await parseJsonEnvelope<CreatorSurveyDashboardItem>(response);
  return envelope.data as CreatorSurveyDashboardItem;
}

export function isSafeHttpsUrl(value: string | null | undefined): boolean {
  if (!value) return false;
  return validateExternalFormUrl(value) === null;
}

export async function createSurveyDraft(
  payload: SurveyDraftPayload
): Promise<{ survey: BackendSurvey; message: string }> {
  const envelope = await requestWithCsrf<BackendSurvey>('POST', '/api/surveys', payload);
  return {
    survey: envelope.data as BackendSurvey,
    message: envelope.message,
  };
}

export async function updateSurveyDraft(
  surveyId: number,
  payload: SurveyDraftPayload
): Promise<{ survey: BackendSurvey; message: string }> {
  const envelope = await requestWithCsrf<BackendSurvey>(
    'PUT',
    `/api/surveys/${surveyId}`,
    payload
  );
  return {
    survey: envelope.data as BackendSurvey,
    message: envelope.message,
  };
}

export async function submitSurveyForApproval(
  surveyId: number,
  payload: SubmitForApprovalPayload
): Promise<{ survey: BackendSurvey; message: string }> {
  const envelope = await requestWithCsrf<BackendSurvey>(
    'POST',
    `/api/surveys/${surveyId}/submit-for-approval`,
    payload
  );
  return {
    survey: envelope.data as BackendSurvey,
    message: envelope.message,
  };
}

export interface ExtendDeadlinePayload {
  newDeadlineAt: string;
  reason?: string | null;
}

export async function cancelSurvey(
  surveyId: number
): Promise<{ survey: BackendSurvey; message: string }> {
  const envelope = await requestWithCsrf<BackendSurvey>(
    'POST',
    `/api/surveys/${surveyId}/cancel`
  );
  return {
    survey: envelope.data as BackendSurvey,
    message: envelope.message,
  };
}

export async function pauseSurvey(
  surveyId: number
): Promise<{ survey: BackendSurvey; message: string }> {
  const envelope = await requestWithCsrf<BackendSurvey>(
    'POST',
    `/api/surveys/${surveyId}/pause`
  );
  return {
    survey: envelope.data as BackendSurvey,
    message: envelope.message,
  };
}

export async function resumeSurvey(
  surveyId: number
): Promise<{ survey: BackendSurvey; message: string }> {
  const envelope = await requestWithCsrf<BackendSurvey>(
    'POST',
    `/api/surveys/${surveyId}/resume`
  );
  return {
    survey: envelope.data as BackendSurvey,
    message: envelope.message,
  };
}

export async function extendSurveyDeadline(
  surveyId: number,
  payload: ExtendDeadlinePayload
): Promise<{ survey: BackendSurvey; message: string }> {
  const envelope = await requestWithCsrf<BackendSurvey>(
    'POST',
    `/api/surveys/${surveyId}/extend-deadline`,
    payload
  );
  return {
    survey: envelope.data as BackendSurvey,
    message: envelope.message,
  };
}

export type AttemptState =
  | 'ATT_STARTED'
  | 'ATT_EXPIRED'
  | 'ATT_ABANDONED'
  | 'ATT_CODE_LOCKED'
  | 'ATT_CANCELLED'
  | 'ATT_SUBMITTED';

export interface SurveyAttempt {
  attemptId: number;
  participationId: number;
  surveyId: number;
  surveyTitle: string;
  attemptRef: string;
  sequence: number;
  state: AttemptState;
  startedAt: string;
  expiresAt: string;
  serverNow: string;
  remainingSeconds: number;
  minDurationSeconds: number;
  reservedRewardVnd: number;
  externalFormUrl: string;
  endedAt: string | null;
  endReason: string | null;
  dailyStartsUsed: number;
  dailyStartsLimit: number;
  concurrentActiveCount: number;
  concurrentActiveLimit: number;
  releaseMode: string;
}

export interface ActiveAttemptLookup {
  hasActiveAttempt: boolean;
  attempt: SurveyAttempt | null;
  serverNow: string;
  dailyStartsUsed: number;
  dailyStartsLimit: number;
  concurrentActiveCount: number;
  concurrentActiveLimit: number;
}

export interface MyParticipationsData {
  serverNow: string;
  dailyStartsUsed: number;
  dailyStartsLimit: number;
  concurrentActiveCount: number;
  concurrentActiveLimit: number;
  attempts: SurveyAttempt[];
}

export async function startSurveyAttempt(
  surveyId: number,
  idempotencyKey?: string
): Promise<{ attempt: SurveyAttempt; message: string }> {
  const payload = idempotencyKey ? { idempotencyKey } : {};
  const envelope = await requestWithCsrf<SurveyAttempt>(
    'POST',
    `/api/surveys/${surveyId}/attempts/start`,
    payload
  );
  return {
    attempt: envelope.data as SurveyAttempt,
    message: envelope.message,
  };
}

export async function fetchActiveSurveyAttempt(
  surveyId: number
): Promise<ActiveAttemptLookup> {
  const response = await fetch(`/api/surveys/${surveyId}/attempts/active`, {
    method: 'GET',
    credentials: 'same-origin',
  });
  const envelope = await parseJsonEnvelope<ActiveAttemptLookup>(response);
  return envelope.data as ActiveAttemptLookup;
}

export async function abandonSurveyAttempt(
  surveyId: number,
  attemptId: number
): Promise<{ attempt: SurveyAttempt; message: string }> {
  const envelope = await requestWithCsrf<SurveyAttempt>(
    'POST',
    `/api/surveys/${surveyId}/attempts/${attemptId}/abandon`
  );
  return {
    attempt: envelope.data as SurveyAttempt,
    message: envelope.message,
  };
}

export async function fetchMyParticipations(): Promise<MyParticipationsData> {
  const response = await fetch('/api/participations/me', {
    method: 'GET',
    credentials: 'same-origin',
  });
  const envelope = await parseJsonEnvelope<MyParticipationsData>(response);
  return envelope.data as MyParticipationsData;
}

export type SubmissionStatus =
  | 'PENDING'
  | 'MANUAL_REVIEW'
  | 'APPROVED'
  | 'REJECTED'
  | 'AUTO_APPROVED'
  | 'DISPUTED'
  | 'REJECTED_FINAL';

export interface AttemptSubmissionResult {
  submissionId: number;
  attemptId: number;
  participationId: number;
  surveyId: number;
  surveyTitle: string;
  attemptRef: string;
  attemptState: AttemptState;
  submissionStatus: SubmissionStatus;
  tooFastFlag: boolean;
  elapsedSeconds: number;
  minDurationSeconds: number;
  reservedRewardVnd: number;
  submittedAt: string;
  autoApproveDueAt: string | null;
  serverNow: string;
  codeAttemptsUsed: number;
  allowedCodeAttempts: number;
  releaseMode: string;
}

export async function submitSurveyAttempt(
  surveyId: number,
  attemptId: number,
  completionCode: string,
  idempotencyKey?: string
): Promise<{ submission: AttemptSubmissionResult; message: string }> {
  const payload = idempotencyKey
    ? { completionCode, idempotencyKey }
    : { completionCode };
  const envelope = await requestWithCsrf<AttemptSubmissionResult>(
    'POST',
    `/api/surveys/${surveyId}/attempts/${attemptId}/submit`,
    payload
  );
  return {
    submission: envelope.data as AttemptSubmissionResult,
    message: envelope.message,
  };
}

export type RejectionReasonCode =
  | 'MISSING_EXTERNAL_RESPONSE'
  | 'FAILED_ATTENTION_CHECK'
  | 'DUPLICATE_OR_LOW_EFFORT'
  | 'SUSPECTED_FRAUD'
  | 'OTHER';

export const REJECTION_REASON_LABELS: Record<RejectionReasonCode, string> = {
  MISSING_EXTERNAL_RESPONSE: 'Không tìm thấy phản hồi trên biểu mẫu ngoài',
  FAILED_ATTENTION_CHECK: 'Không đạt câu hỏi kiểm tra chú ý (attention check)',
  DUPLICATE_OR_LOW_EFFORT: 'Phản hồi trùng lặp hoặc thiếu nghiêm túc',
  SUSPECTED_FRAUD: 'Nghi ngờ gian lận / lộ mã hoàn thành',
  OTHER: 'Lý do khác (ghi rõ bên dưới)',
};

export interface SurveySubmissionReviewItem {
  submissionId: number;
  surveyId: number;
  surveyTitle: string;
  attemptId: number | null;
  attemptRef: string | null;
  studentId: number;
  studentDisplayName: string;
  studentMaskedEmail: string;
  studentMssv: string | null;
  durationSeconds: number;
  minDurationSeconds: number | null;
  tooFastFlag: boolean;
  status: SubmissionStatus;
  submittedAt: string;
  autoApproveDueAt: string | null;
  reviewedAt: string | null;
  reviewerRole: string | null;
  rejectionReasonCode: RejectionReasonCode | null;
  rejectionReason: string | null;
  reviewNote: string | null;
  rejectionNoticeAt: string | null;
  appealDeadlineAt: string | null;
  reservedPriceVnd: number | null;
  reservedRewardVnd: number | null;
  reservedFeeVnd: number | null;
  decisionJournalId: number | null;
  releaseMode: string;
}

export interface SurveySubmissionsPageData {
  surveyId: number;
  surveyTitle: string;
  surveyStatus: SurveyStatus;
  targetResponses: number;
  currentResponses: number;
  pendingCount: number;
  manualReviewCount: number;
  approvedCount: number;
  rejectedCount: number;
  page: PagedResult<SurveySubmissionReviewItem>;
}

export interface StudentSubmissionHistoryItem {
  submissionId: number;
  surveyId: number;
  surveyTitle: string;
  attemptRef: string | null;
  status: SubmissionStatus;
  tooFastFlag: boolean;
  durationSeconds: number;
  minDurationSeconds: number | null;
  reservedRewardVnd: number | null;
  submittedAt: string;
  autoApproveDueAt: string | null;
  reviewedAt: string | null;
  reviewerRole: string | null;
  rejectionReasonCode: RejectionReasonCode | null;
  rejectionReason: string | null;
  rejectionNoticeAt: string | null;
  appealDeadlineAt: string | null;
  releaseMode: string;
}

export interface StudentSubmissionHistoryData {
  walletAvailableVnd: number;
  walletPendingVnd: number;
  walletTotalEarnedVnd: number;
  studentPendingRewardVnd?: number;
  studentWithdrawingVnd?: number;
  creatorSurveyEscrowVnd?: number;
  releaseMode: string;
  page: PagedResult<StudentSubmissionHistoryItem>;
}

export async function fetchSurveySubmissions(
  surveyId: number,
  params: { status?: string; search?: string; page?: number; size?: number } = {}
): Promise<SurveySubmissionsPageData> {
  const query = new URLSearchParams();
  query.set('page', String(params.page ?? 0));
  query.set('size', String(params.size ?? 20));
  if (params.status) query.set('status', params.status);
  if (params.search?.trim()) query.set('search', params.search.trim());

  const response = await fetch(`/api/surveys/${surveyId}/submissions?${query.toString()}`, {
    method: 'GET',
    credentials: 'same-origin',
  });
  const envelope = await parseJsonEnvelope<SurveySubmissionsPageData>(response);
  return envelope.data as SurveySubmissionsPageData;
}

export async function approveSurveySubmission(
  surveyId: number,
  submissionId: number,
  payload: { reviewNote?: string; idempotencyKey?: string } = {}
): Promise<{ item: SurveySubmissionReviewItem; message: string }> {
  const envelope = await requestWithCsrf<SurveySubmissionReviewItem>(
    'POST',
    `/api/surveys/${surveyId}/submissions/${submissionId}/approve`,
    payload
  );
  return {
    item: envelope.data as SurveySubmissionReviewItem,
    message: envelope.message,
  };
}

export async function rejectSurveySubmission(
  surveyId: number,
  submissionId: number,
  payload: { reasonCode: RejectionReasonCode; reason: string; idempotencyKey?: string }
): Promise<{ item: SurveySubmissionReviewItem; message: string }> {
  const envelope = await requestWithCsrf<SurveySubmissionReviewItem>(
    'POST',
    `/api/surveys/${surveyId}/submissions/${submissionId}/reject`,
    payload
  );
  return {
    item: envelope.data as SurveySubmissionReviewItem,
    message: envelope.message,
  };
}

export async function fetchMySubmissions(
  params: { status?: string; page?: number; size?: number } = {}
): Promise<StudentSubmissionHistoryData> {
  const query = new URLSearchParams();
  query.set('page', String(params.page ?? 0));
  query.set('size', String(params.size ?? 20));
  if (params.status) query.set('status', params.status);

  const response = await fetch(`/api/submissions/me?${query.toString()}`, {
    method: 'GET',
    credentials: 'same-origin',
  });
  const envelope = await parseJsonEnvelope<StudentSubmissionHistoryData>(response);
  return envelope.data as StudentSubmissionHistoryData;
}
