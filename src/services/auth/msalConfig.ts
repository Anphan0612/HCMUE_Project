/**
 * Cấu hình Microsoft Authentication Library (MSAL) cho đăng nhập Outlook / Microsoft 365
 */

import { Configuration, PublicClientApplication } from '@azure/msal-browser';

// Lấy Client ID từ biến môi trường VITE_AZURE_CLIENT_ID (nếu có), hoặc dùng ID cấu hình động
export const getAzureClientId = (): string => {
  return (
    import.meta.env.VITE_AZURE_CLIENT_ID ||
    localStorage.getItem('HCMUE_AZURE_CLIENT_ID') ||
    ''
  );
};

export const saveAzureClientId = (clientId: string) => {
  if (clientId) {
    localStorage.setItem('HCMUE_AZURE_CLIENT_ID', clientId.trim());
  } else {
    localStorage.removeItem('HCMUE_AZURE_CLIENT_ID');
  }
};

export const createMsalConfig = (clientId: string): Configuration => ({
  auth: {
    clientId: clientId || '00000000-0000-0000-0000-000000000000',
    // Sử dụng endpoint /organizations để hỗ trợ tất cả tài khoản trường học và tổ chức
    authority: 'https://login.microsoftonline.com/organizations',
    redirectUri: typeof window !== 'undefined' ? window.location.origin : 'http://localhost:3000',
    postLogoutRedirectUri: typeof window !== 'undefined' ? window.location.origin : 'http://localhost:3000',
    navigateToLoginRequestUrl: false,
  },
  cache: {
    cacheLocation: 'sessionStorage',
    storeAuthStateInCookie: false,
  },
});

export const loginRequest = {
  scopes: ['openid', 'profile', 'email', 'User.Read'],
  prompt: 'select_account',
};

let msalInstance: PublicClientApplication | null = null;

export const getMsalInstance = async (customClientId?: string): Promise<PublicClientApplication> => {
  const activeClientId = customClientId || getAzureClientId();
  
  if (!msalInstance || (customClientId && msalInstance.getConfiguration().auth.clientId !== customClientId)) {
    const config = createMsalConfig(activeClientId);
    msalInstance = new PublicClientApplication(config);
    await msalInstance.initialize();
  }
  return msalInstance;
};
