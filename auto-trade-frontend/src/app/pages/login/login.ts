import { HttpErrorResponse } from '@angular/common/http';
import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router } from '@angular/router';

import { AuthService } from '../../core/auth/auth.service';
import { GoogleSignInButton } from '../../shared/google-sign-in-button/google-sign-in-button';

type Mode = 'login' | 'register';

/** 從錯誤回應取出給使用者看的訊息 */
export function errorMessage(e: HttpErrorResponse, fallback: string): string {
  const detail = (e.error as { detail?: string } | null)?.detail;
  if (detail) return detail;
  if (e.status === 0) return '無法連線到伺服器，伺服器可能正在啟動，請約 1 分鐘後再試';
  return fallback;
}

@Component({
  selector: 'app-login',
  imports: [FormsModule, GoogleSignInButton],
  templateUrl: './login.html',
  styleUrl: './login.scss',
})
export class Login {
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);

  protected readonly mode = signal<Mode>('login');
  protected readonly busy = signal(false);
  protected readonly error = signal('');
  protected username = '';
  protected password = '';
  protected confirm = '';
  protected displayName = '';

  protected switchMode(mode: Mode): void {
    this.mode.set(mode);
    this.error.set('');
    this.password = '';
    this.confirm = '';
  }

  protected submit(): void {
    if (this.busy()) return;
    this.error.set('');
    if (this.mode() === 'register') {
      if (this.password !== this.confirm) {
        this.error.set('兩次輸入的密碼不一樣');
        return;
      }
      this.run(
        this.auth.register(this.username, this.password, this.displayName.trim() || null),
        '註冊失敗',
      );
    } else {
      this.run(this.auth.loginWithPassword(this.username, this.password), '登入失敗');
    }
  }

  private run(request: ReturnType<AuthService['loginWithPassword']>, fallback: string): void {
    this.busy.set(true);
    request.subscribe({
      next: () => {
        this.busy.set(false);
        this.onLoggedIn();
      },
      error: (e: HttpErrorResponse) => {
        this.busy.set(false);
        this.password = '';
        this.confirm = '';
        this.error.set(errorMessage(e, fallback));
      },
    });
  }

  onLoggedIn(): void {
    const returnUrl = this.route.snapshot.queryParamMap.get('returnUrl');
    // 只接受站內路徑，避免被導到外部網站
    const target =
      returnUrl && returnUrl.startsWith('/') && !returnUrl.startsWith('//')
        ? returnUrl
        : '/dashboard';
    void this.router.navigateByUrl(target);
  }
}
