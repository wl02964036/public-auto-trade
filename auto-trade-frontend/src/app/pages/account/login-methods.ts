import { HttpErrorResponse } from '@angular/common/http';
import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { AuthService } from '../../core/auth/auth.service';
import { GoogleSignInButton } from '../../shared/google-sign-in-button/google-sign-in-button';
import { errorMessage } from '../login/login';

/**
 * 登入方式：帳號密碼與 Google 可以互相綁定，任一種都能登入同一個帳號。
 * 至少要保留一種；管理員身分只認 Google 驗證過的 email，所以解除 Google 會一起取消管理員。
 */
@Component({
  selector: 'app-login-methods',
  imports: [FormsModule, GoogleSignInButton],
  templateUrl: './login-methods.html',
  styleUrl: './login-methods.scss',
})
export class LoginMethods {
  protected readonly auth = inject(AuthService);

  protected readonly editing = signal(false);
  protected readonly busy = signal(false);
  protected readonly error = signal('');
  protected readonly done = signal('');
  protected readonly confirmUnlink = signal<'google' | 'password' | null>(null);

  /** Google 已經有另一個帳號時，等使用者確認合併 */
  protected readonly pendingMerge = signal<{ credential: string; message: string } | null>(null);
  protected readonly mergingPassword = signal(false);
  protected mergeUsername = '';
  protected mergePassword = '';

  protected username = '';
  protected currentPassword = '';
  protected newPassword = '';
  protected confirm = '';

  /** 用密碼登入的這次，變更密碼要輸入目前密碼；用 Google 登入則不用（也是忘記密碼的重設方式） */
  protected readonly needsCurrent = computed(
    () => !!this.auth.user()?.hasPassword && this.auth.loginMethod() !== 'google',
  );

  protected startEdit(): void {
    this.username = this.auth.user()?.username ?? '';
    this.currentPassword = '';
    this.newPassword = '';
    this.confirm = '';
    this.error.set('');
    this.done.set('');
    this.editing.set(true);
  }

  protected savePassword(): void {
    if (this.newPassword !== this.confirm) {
      this.error.set('兩次輸入的密碼不一樣');
      return;
    }
    const hadPassword = !!this.auth.user()?.hasPassword;
    this.run(
      this.auth.setPassword({
        username: this.username.trim() || null,
        currentPassword: this.needsCurrent() ? this.currentPassword : null,
        newPassword: this.newPassword,
      }),
      hadPassword ? '密碼已更新' : '帳號密碼已建立，之後可以用帳號密碼登入',
      () => this.editing.set(false),
    );
  }

  protected unlink(which: 'google' | 'password'): void {
    if (this.confirmUnlink() !== which) {
      this.confirmUnlink.set(which);
      return;
    }
    this.confirmUnlink.set(null);
    this.run(
      which === 'google' ? this.auth.unlinkGoogle() : this.auth.removePassword(),
      which === 'google' ? '已解除 Google 綁定' : '已移除帳號密碼登入',
    );
  }

  protected confirmGoogleMerge(): void {
    const pending = this.pendingMerge();
    if (!pending) return;
    this.pendingMerge.set(null);
    this.run(
      this.auth.linkGoogle(pending.credential, true),
      '已合併：目前的帳號密碼併入了 Google 那個帳號，之後兩種方式都會登入這個帳號',
    );
  }

  protected submitMerge(): void {
    this.run(
      this.auth.mergeAccount(this.mergeUsername.trim(), this.mergePassword),
      '已合併：之後用那組帳號密碼登入，也會進到這個帳號',
      () => {
        this.mergingPassword.set(false);
        this.mergePassword = '';
      },
    );
  }

  protected onGoogleLinked(): void {
    this.error.set('');
    this.done.set('已綁定 Google，之後可以用 Google 登入');
  }

  private run(
    request: ReturnType<AuthService['unlinkGoogle']>,
    success: string,
    after?: () => void,
  ): void {
    this.busy.set(true);
    this.error.set('');
    this.done.set('');
    request.subscribe({
      next: () => {
        this.busy.set(false);
        this.done.set(success);
        after?.();
      },
      error: (e: HttpErrorResponse) => {
        this.busy.set(false);
        this.error.set(errorMessage(e, '操作失敗，請稍後再試'));
      },
    });
  }
}
