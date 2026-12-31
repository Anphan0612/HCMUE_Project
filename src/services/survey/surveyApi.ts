import { parseJsonEnvelope, requestWithCsrf } from '../auth/authApi';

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
  releaseMode: string;
  secretCompletionCode?: string;
  createdAt: string;
  updatedAt: string;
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
  walletId: number;
  userId: number;
  bookCode: string;
  releaseMode: string;
  availableBalance: number;
  pendingBalance: number;
  totalEarned: number;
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
