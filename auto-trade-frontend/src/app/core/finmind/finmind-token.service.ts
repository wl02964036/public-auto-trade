import { HttpClient, HttpHeaders } from '@angular/common/http';
import { Injectable, computed, inject, signal } from '@angular/core';
import { Observable, map } from 'rxjs';

import { AuthService } from '../auth/auth.service';

/** 舊版（不分帳號）存放位置，啟動時清掉，避免換帳號後還帶著別人的 token */
const LEGACY_KEY = 'auto-trade.finmind-token';
const KEY_PREFIX = 'auto-trade.finmind-token.';

/** FinMind 帳號用量（https://api.web.finmindtrade.com/v2/user_info） */
export interface FinmindUsage {
  used: number;
  limit: number;
}

/**
 * 會員自己的 FinMind token
 *
 * - 每個登入帳號各存一份（以使用者 id 區分），換帳號不會沿用別人的 token
 * - 只存在使用者的瀏覽器（勾「記住在這台裝置」存 localStorage，否則只存到關閉分頁為止）
 * - 只會送到 FinMind，絕對不會送到我們的後端
 * - 行情資料由瀏覽器直接向 FinMind 查詢，我們的伺服器不經手、不儲存
 */
@Injectable({ providedIn: 'root' })
export class FinmindTokenService {
  static readonly DATA_URL = 'https://api.finmindtrade.com/api/v4/data';
  static readonly USER_INFO_URL = 'https://api.web.finmindtrade.com/v2/user_info';

  private readonly http = inject(HttpClient);
  private readonly auth = inject(AuthService);
  /** 每個帳號各自一把 token：存放位置以使用者 id 區分 */
  private readonly storageKey = computed(() => {
    const id = this.auth.user()?.id;
    return id == null ? null : `${KEY_PREFIX}${id}`;
  });
  /** save / clear 後讓 computed 重新讀取 storage */
  private readonly revision = signal(0);

  readonly token = computed<string | null>(() => {
    this.revision();
    const key = this.storageKey();
    return key ? readToken(key) : null;
  });
  readonly hasToken = computed(() => !!this.token());
  readonly remembered = computed(() => {
    this.revision();
    const key = this.storageKey();
    return key ? readRemembered(key) : false;
  });

  constructor() {
    removeKey(LEGACY_KEY);
  }

  save(token: string, remember: boolean): void {
    const key = this.storageKey();
    if (!key) return;
    const value = token.trim();
    removeKey(key);
    try {
      if (value) (remember ? localStorage : sessionStorage).setItem(key, value);
    } catch {
      // 瀏覽器不允許儲存時就不保存
    }
    this.revision.update((v) => v + 1);
  }

  clear(): void {
    const key = this.storageKey();
    if (key) removeKey(key);
    this.revision.update((v) => v + 1);
  }

  /** 用 token 查詢 FinMind 帳號用量，順便確認 token 有效 */
  checkUsage(token = this.token()): Observable<FinmindUsage> {
    const headers = new HttpHeaders({ Authorization: `Bearer ${token ?? ''}` });
    return this.http
      .get<{ user_count: number; api_request_limit: number }>(FinmindTokenService.USER_INFO_URL, {
        headers,
      })
      .pipe(map((res) => ({ used: res.user_count, limit: res.api_request_limit })));
  }
}

function readToken(key: string): string | null {
  try {
    return localStorage.getItem(key) ?? sessionStorage.getItem(key);
  } catch {
    return null;
  }
}

function readRemembered(key: string): boolean {
  try {
    return localStorage.getItem(key) !== null;
  } catch {
    return false;
  }
}

function removeKey(key: string): void {
  try {
    localStorage.removeItem(key);
    sessionStorage.removeItem(key);
  } catch {
    // 忽略
  }
}
