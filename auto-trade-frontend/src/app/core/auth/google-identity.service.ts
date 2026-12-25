import { Injectable } from '@angular/core';

import { environment } from '../../../environments/environment';

/** Google Identity Services 用到的最小型別 */
interface GoogleCredentialResponse {
  credential: string;
}

interface GoogleAccountsId {
  initialize(config: {
    client_id: string;
    callback: (response: GoogleCredentialResponse) => void;
    auto_select?: boolean;
    cancel_on_tap_outside?: boolean;
  }): void;
  renderButton(parent: HTMLElement, options: Record<string, unknown>): void;
  disableAutoSelect(): void;
}

declare global {
  interface Window {
    google?: { accounts?: { id?: GoogleAccountsId } };
  }
}

const GIS_SCRIPT_URL = 'https://accounts.google.com/gsi/client';

/**
 * 載入 Google 登入元件（只在需要時載入，不影響其他頁面速度）
 */
@Injectable({ providedIn: 'root' })
export class GoogleIdentityService {
  private loading: Promise<GoogleAccountsId> | null = null;
  private credentialHandler: ((credential: string) => void) | null = null;
  private initialized = false;

  get isConfigured(): boolean {
    return !!environment.googleClientId;
  }

  /** 在指定元素裡畫出「使用 Google 帳戶登入」按鈕 */
  async renderButton(
    parent: HTMLElement,
    onCredential: (credential: string) => void,
    mode: 'login' | 'link' = 'login',
  ): Promise<void> {
    const gis = await this.load();
    this.credentialHandler = onCredential;
    if (!this.initialized) {
      gis.initialize({
        client_id: environment.googleClientId,
        callback: (res) => this.credentialHandler?.(res.credential),
        auto_select: false,
        cancel_on_tap_outside: true,
      });
      this.initialized = true;
    }
    gis.renderButton(parent, {
      type: 'standard',
      theme: 'filled_black',
      size: 'large',
      shape: 'pill',
      text: mode === 'link' ? 'continue_with' : 'signin_with',
      logo_alignment: 'left',
      locale: 'zh-TW',
      width: 280,
    });
  }

  private load(): Promise<GoogleAccountsId> {
    const existing = window.google?.accounts?.id;
    if (existing) return Promise.resolve(existing);
    this.loading ??= new Promise((resolve, reject) => {
      const script = document.createElement('script');
      script.src = GIS_SCRIPT_URL;
      script.async = true;
      script.defer = true;
      script.onload = () => {
        const gis = window.google?.accounts?.id;
        if (gis) resolve(gis);
        else reject(new Error('Google 登入元件載入失敗'));
      };
      script.onerror = () => {
        this.loading = null;
        reject(new Error('無法載入 Google 登入元件，請檢查網路連線'));
      };
      document.head.appendChild(script);
    });
    return this.loading;
  }
}
