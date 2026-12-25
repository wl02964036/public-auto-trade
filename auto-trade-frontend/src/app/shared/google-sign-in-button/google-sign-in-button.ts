import {
  Component,
  ElementRef,
  OnInit,
  inject,
  input,
  output,
  signal,
  viewChild,
} from '@angular/core';
import { HttpErrorResponse } from '@angular/common/http';

import { AuthService } from '../../core/auth/auth.service';
import { GoogleIdentityService } from '../../core/auth/google-identity.service';

/**
 * Google 按鈕
 * - mode = login：登入（第一次會建立帳號），成功後發出 loggedIn
 * - mode = link：已登入的人綁定 Google，成功後發出 loggedIn
 */
@Component({
  selector: 'app-google-sign-in-button',
  template: `
    @if (!google.isConfigured) {
      <p class="message error">尚未設定 Google Client ID，暫時無法登入。</p>
    } @else {
      <div #buttonHost class="button-host" [class.hidden]="busy()"></div>
      @if (busy()) {
        <p class="message">登入中…</p>
      }
      @if (error()) {
        <p class="message error" role="alert">{{ error() }}</p>
      }
    }
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      align-items: center;
      gap: 12px;
    }
    .button-host {
      min-height: 44px;
    }
    .hidden {
      display: none;
    }
    .message {
      margin: 0;
      color: var(--text-muted);
      text-align: center;
    }
    .error {
      color: var(--danger);
    }
  `,
})
export class GoogleSignInButton implements OnInit {
  protected readonly google = inject(GoogleIdentityService);
  private readonly auth = inject(AuthService);
  private readonly buttonHost = viewChild<ElementRef<HTMLElement>>('buttonHost');

  readonly mode = input<'login' | 'link'>('login');
  readonly loggedIn = output<void>();
  /** link 模式：這個 Google 已經有另一個帳號、可以合併時發出（帶著 Google 憑證與說明） */
  readonly mergeAvailable = output<{ credential: string; message: string }>();
  protected readonly busy = signal(false);
  protected readonly error = signal('');

  ngOnInit(): void {
    if (!this.google.isConfigured) return;
    // 等畫面產生 buttonHost 之後再載入 Google 按鈕
    queueMicrotask(() => {
      const host = this.buttonHost()?.nativeElement;
      if (!host) return;
      this.google
        .renderButton(host, (credential) => this.onCredential(credential), this.mode())
        .catch(() =>
          this.error.set('無法載入 Google 登入（所在網路可能封鎖 Google），請改用帳號密碼登入。'),
        );
    });
  }

  private onCredential(credential: string): void {
    this.busy.set(true);
    this.error.set('');
    const request =
      this.mode() === 'link'
        ? this.auth.linkGoogle(credential)
        : this.auth.loginWithGoogle(credential);
    request.subscribe({
      next: () => {
        this.busy.set(false);
        this.loggedIn.emit();
      },
      error: (e: HttpErrorResponse) => {
        this.busy.set(false);
        const body = e.error as { detail?: string; code?: string } | null;
        if (this.mode() === 'link' && body?.code === 'MERGE_AVAILABLE') {
          this.mergeAvailable.emit({ credential, message: body.detail ?? '' });
          return;
        }
        const detail = body?.detail;
        this.error.set(detail ?? '登入失敗，請稍後再試。如果持續發生，可能是後端正在啟動中。');
      },
    });
  }
}
