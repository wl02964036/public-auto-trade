import { Component, computed, input, signal } from '@angular/core';

/** 使用者頭像：有 Google 頭像就顯示，載入失敗或沒有就顯示名字第一個字 */
@Component({
  selector: 'app-user-avatar',
  template: `
    @if (pictureUrl() && !failed()) {
      <img [src]="pictureUrl()" alt="" referrerpolicy="no-referrer" (error)="failed.set(true)" />
    } @else {
      <span>{{ initial() }}</span>
    }
  `,
  styles: `
    :host {
      display: inline-flex;
      align-items: center;
      justify-content: center;
      width: var(--avatar-size, 32px);
      height: var(--avatar-size, 32px);
      flex-shrink: 0;
      border-radius: 50%;
      overflow: hidden;
      background: var(--raised);
      color: var(--accent);
      font-weight: 600;
      font-size: calc(var(--avatar-size, 32px) * 0.45);
    }
    img {
      width: 100%;
      height: 100%;
      object-fit: cover;
    }
  `,
})
export class UserAvatar {
  readonly name = input<string | null | undefined>('');
  readonly pictureUrl = input<string | null | undefined>(null);
  protected readonly failed = signal(false);
  protected readonly initial = computed(() => (this.name() || '?').trim().charAt(0).toUpperCase());
}
