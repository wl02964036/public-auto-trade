import { HttpClient } from '@angular/common/http';
import { Injectable, computed, inject, signal } from '@angular/core';
import { Router } from '@angular/router';
import { Observable, map, tap } from 'rxjs';

import { environment } from '../../../environments/environment';
import { AppUser, AuthSession, LoginResponse, Role, roleSatisfies } from './auth.model';

const STORAGE_KEY = 'auto-trade.session';

/**
 * 登入狀態管理
 * - 用 Google 登入後，後端回傳我們自己的登入憑證（token），存在 localStorage
 * - 憑證過期會自動登出（最長一天，每天台灣時間 04:00 一律到期，由後端決定到期時間）
 */
@Injectable({ providedIn: 'root' })
export class AuthService {
  private readonly http = inject(HttpClient);
  private readonly router = inject(Router);

  private readonly session = signal<AuthSession | null>(readSession());
  private expiryTimer: ReturnType<typeof setTimeout> | undefined;

  readonly user = computed<AppUser | null>(() => this.session()?.user ?? null);
  readonly role = computed<Role | null>(() => this.user()?.role ?? null);
  readonly isLoggedIn = computed(() => this.session() !== null);
  readonly isAdmin = computed(() => this.role() === 'ADMIN');
  /** 這次是用什麼方式登入的（從登入憑證讀出；用 Google 登入時變更密碼不需要輸入目前密碼） */
  readonly loginMethod = computed<'google' | 'password' | null>(() => {
    const token = this.session()?.token;
    if (!token) return null;
    try {
      const payload = JSON.parse(atob(token.split('.')[1].replace(/-/g, '+').replace(/_/g, '/')));
      return payload.login_method === 'password' ? 'password' : 'google';
    } catch {
      return null;
    }
  });

  constructor() {
    this.scheduleExpiry();
  }

  get token(): string | null {
    return this.session()?.token ?? null;
  }

  hasRole(required: Role | undefined): boolean {
    return roleSatisfies(this.role(), required);
  }

  /** 把 Google 給的 credential 交給後端換成我們的登入憑證 */
  loginWithGoogle(credential: string): Observable<AppUser> {
    return this.apply(
      this.http.post<LoginResponse>(`${environment.apiBaseUrl}/api/auth/google`, { credential }),
    );
  }

  /** 帳號密碼登入 */
  loginWithPassword(username: string, password: string): Observable<AppUser> {
    return this.apply(
      this.http.post<LoginResponse>(`${environment.apiBaseUrl}/api/auth/login`, {
        username,
        password,
      }),
    );
  }

  /** 註冊一般帳號，成功後直接登入 */
  register(username: string, password: string, displayName: string | null): Observable<AppUser> {
    return this.apply(
      this.http.post<LoginResponse>(`${environment.apiBaseUrl}/api/auth/register`, {
        username,
        password,
        displayName,
      }),
    );
  }

  // ---- 登入方式管理（已登入）：每次都會拿到新的登入憑證，因為角色可能改變

  setPassword(change: {
    username?: string | null;
    currentPassword?: string | null;
    newPassword: string;
  }): Observable<AppUser> {
    return this.apply(
      this.http.put<LoginResponse>(`${environment.apiBaseUrl}/api/me/password`, change),
    );
  }

  removePassword(): Observable<AppUser> {
    return this.apply(this.http.delete<LoginResponse>(`${environment.apiBaseUrl}/api/me/password`));
  }

  /** 綁定 Google；merge = true 代表同意把目前的帳號密碼併入那個 Google 已經有的帳號 */
  linkGoogle(credential: string, merge = false): Observable<AppUser> {
    return this.apply(
      this.http.post<LoginResponse>(`${environment.apiBaseUrl}/api/me/google`, {
        credential,
        merge,
      }),
    );
  }

  /** 把另一個只有帳號密碼的帳號併入目前帳號 */
  mergeAccount(username: string, password: string): Observable<AppUser> {
    return this.apply(
      this.http.post<LoginResponse>(`${environment.apiBaseUrl}/api/me/merge`, {
        username,
        password,
      }),
    );
  }

  unlinkGoogle(): Observable<AppUser> {
    return this.apply(this.http.delete<LoginResponse>(`${environment.apiBaseUrl}/api/me/google`));
  }

  private apply(request: Observable<LoginResponse>): Observable<AppUser> {
    return request.pipe(
      tap((res) => this.setSession({ token: res.token, expiresAt: res.expiresAt, user: res.user })),
      map((res) => res.user),
    );
  }

  /** 重新向後端取得目前使用者（例如角色被管理員調整後） */
  refreshUser(): Observable<AppUser> {
    return this.http.get<AppUser>(`${environment.apiBaseUrl}/api/me`).pipe(
      tap((user) => {
        const current = this.session();
        if (current) this.setSession({ ...current, user });
      }),
    );
  }

  logout(redirect = true): void {
    this.setSession(null);
    window.google?.accounts?.id?.disableAutoSelect();
    if (redirect) {
      void this.router.navigateByUrl('/dashboard');
    }
  }

  private setSession(session: AuthSession | null): void {
    this.session.set(session);
    try {
      if (session) {
        localStorage.setItem(STORAGE_KEY, JSON.stringify(session));
      } else {
        localStorage.removeItem(STORAGE_KEY);
      }
    } catch {
      // 無痕模式等情況下 localStorage 可能不能用，登入狀態只會保留到關閉分頁
    }
    this.scheduleExpiry();
  }

  private scheduleExpiry(): void {
    clearTimeout(this.expiryTimer);
    const session = this.session();
    if (!session) return;
    const ms = new Date(session.expiresAt).getTime() - Date.now();
    this.expiryTimer = setTimeout(() => this.logout(), Math.max(ms, 0));
  }
}

function readSession(): AuthSession | null {
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    if (!raw) return null;
    const session = JSON.parse(raw) as AuthSession;
    if (!session.token || new Date(session.expiresAt).getTime() <= Date.now()) {
      localStorage.removeItem(STORAGE_KEY);
      return null;
    }
    return session;
  } catch {
    return null;
  }
}
