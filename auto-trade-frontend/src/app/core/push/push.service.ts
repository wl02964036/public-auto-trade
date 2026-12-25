import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';

import { environment } from '../../../environments/environment';

export interface PushPreferences {
  jobDone: boolean;
  jobFailed: boolean;
  aiReport: boolean;
  siteUpdate: boolean;
}

export interface PushStatus {
  /** 伺服器有沒有設定推播金鑰 */
  enabled: boolean;
  publicKey: string;
  preferences: PushPreferences;
  devices: { device: string | null; createdAt: string; lastSuccessAt: string | null }[];
  /** 這台裝置是否已訂閱 */
  subscribed: boolean;
}

/** 推播設定（後端 /api/me/push，只讀寫本人的） */
@Injectable({ providedIn: 'root' })
export class PushApiService {
  private readonly http = inject(HttpClient);
  private readonly base = `${environment.apiBaseUrl}/api/me/push`;

  status(endpoint: string | null): Observable<PushStatus> {
    return this.http.get<PushStatus>(this.base, { params: endpoint ? { endpoint } : {} });
  }

  subscribe(sub: PushSubscriptionJSON, device: string): Observable<void> {
    return this.http.post<void>(`${this.base}/subscriptions`, {
      endpoint: sub.endpoint,
      keys: sub.keys,
      device,
    });
  }

  unsubscribe(endpoint: string): Observable<void> {
    return this.http.delete<void>(`${this.base}/subscriptions`, { params: { endpoint } });
  }

  savePreferences(p: PushPreferences): Observable<PushPreferences> {
    return this.http.put<PushPreferences>(`${this.base}/preferences`, p);
  }

  test(): Observable<void> {
    return this.http.post<void>(`${this.base}/test`, {});
  }
}

/** 管理員第一次設定用：在瀏覽器產生 VAPID 金鑰（不會送到任何地方） */
export async function generateVapidKeys(): Promise<{ publicKey: string; privateKey: string }> {
  const pair = await crypto.subtle.generateKey({ name: 'ECDSA', namedCurve: 'P-256' }, true, [
    'sign',
    'verify',
  ]);
  const raw = new Uint8Array(await crypto.subtle.exportKey('raw', pair.publicKey));
  const jwk = await crypto.subtle.exportKey('jwk', pair.privateKey);
  return { publicKey: base64url(raw), privateKey: jwk.d ?? '' };
}

export function base64url(bytes: Uint8Array): string {
  let s = '';
  bytes.forEach((b) => (s += String.fromCharCode(b)));
  return btoa(s).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

/** 給後端記錄是哪台裝置（只取系統與瀏覽器名稱） */
export function deviceName(ua = navigator.userAgent): string {
  const os = /iPhone|iPad/.test(ua)
    ? 'iPhone／iPad'
    : /Android/.test(ua)
      ? 'Android'
      : /Mac OS X/.test(ua)
        ? 'Mac'
        : /Windows/.test(ua)
          ? 'Windows'
          : '其他';
  const browser = /Edg\//.test(ua)
    ? 'Edge'
    : /Chrome\//.test(ua)
      ? 'Chrome'
      : /Firefox\//.test(ua)
        ? 'Firefox'
        : /Safari\//.test(ua)
          ? 'Safari'
          : '瀏覽器';
  return `${os} ${browser}`;
}
