/**
 * Microsoft 365 / Outlook Direct Authentication Service
 */

import { AuthenticationResult, AccountInfo } from '@azure/msal-browser';
import { getMsalInstance, loginRequest, getAzureClientId } from './msalConfig';
import { evaluateStudentTrust } from './trustEngine';
import { TrustAssessment } from './types';

export interface AuthenticatedUser {
  account: AccountInfo;
  email: string;
  fullName: string;
  tenantId: string;
  oid: string;
  trustAssessment: TrustAssessment;
}

export async function loginWithMicrosoftPopup(customClientId?: string): Promise<{
  success: boolean;
  user?: AuthenticatedUser;
  error?: string;
  errorCode?: string;
}> {
  const activeClientId = customClientId || getAzureClientId();

  if (!activeClientId) {
    return {
      success: false,
      error: 'Chưa cấu hình Azure Application (Client) ID. Bạn cần nhập Client ID để kết nối với Microsoft.',
      errorCode: 'MISSING_CLIENT_ID',
    };
  }

  try {
    const msal = await getMsalInstance(activeClientId);

    // Mở cửa sổ popup chính thức của Microsoft để sinh viên đăng nhập
    const response: AuthenticationResult = await msal.loginPopup(loginRequest);

    const account = response.account;
    if (!account) {
      return {
        success: false,
        error: 'Không tìm thấy thông tin tài khoản sau khi đăng nhập.',
        errorCode: 'NO_ACCOUNT_RETURNED',
      };
    }

    const email = (account.username || '').toLowerCase();
    const fullName = account.name || (account.idTokenClaims as any)?.name || 'Sinh viên HCMUE';
    const tenantId = account.tenantId || '';
    const oid = (account.idTokenClaims as any)?.oid || account.homeAccountId || '';

    // Đánh giá cấp độ tin cậy và bóc tách thông tin sinh viên
    const assessment = evaluateStudentTrust({
      email,
      authMethod: 'sso_microsoft',
      bankInput: {
        profileFullName: fullName,
        bankAccountOwnerName: fullName,
        bankAccountNumber: '',
        bankName: '',
      },
    });

    const authenticatedUser: AuthenticatedUser = {
      account,
      email,
      fullName,
      tenantId,
      oid,
      trustAssessment: assessment,
    };

    // Lưu vào sessionStorage để duy trì phiên
    sessionStorage.setItem('HCMUE_AUTH_USER', JSON.stringify({
      email,
      fullName,
      tenantId,
      oid,
      currentLevel: assessment.currentLevel,
      profile: assessment.profile,
    }));

    return {
      success: true,
      user: authenticatedUser,
    };
  } catch (err: any) {
    console.error('Lỗi khi đăng nhập Microsoft SSO:', err);
    
    let userFriendlyError = err.message || 'Lỗi không xác định khi gọi Microsoft SSO.';
    
    if (err.errorCode === 'user_cancelled') {
      userFriendlyError = 'Người dùng đã đóng cửa sổ đăng nhập Microsoft.';
    } else if (err.errorCode === 'consent_required' || err.message?.includes('admin consent')) {
      userFriendlyError = 'Tài khoản trường yêu cầu Admin Consent (IT trường cần cấp quyền cho ứng dụng). Vui lòng chuyển sang Option B (OTP Outlook) trong lúc chờ IT phê duyệt.';
    } else if (err.errorCode === 'invalid_client') {
      userFriendlyError = 'Client ID không hợp lệ hoặc chưa được đăng ký trên Azure Portal.';
    }

    return {
      success: false,
      error: userFriendlyError,
      errorCode: err.errorCode || 'UNKNOWN_ERROR',
    };
  }
}

export async function logoutMicrosoft(): Promise<void> {
  try {
    sessionStorage.removeItem('HCMUE_AUTH_USER');
    const msal = await getMsalInstance();
    const accounts = msal.getAllAccounts();
    if (accounts.length > 0) {
      await msal.logoutPopup({ account: accounts[0] });
    }
  } catch (err) {
    console.warn('Lỗi khi đăng xuất Microsoft:', err);
  }
}

export function getCurrentSessionUser() {
  try {
    const raw = sessionStorage.getItem('HCMUE_AUTH_USER');
    return raw ? JSON.parse(raw) : null;
  } catch {
    return null;
  }
}
