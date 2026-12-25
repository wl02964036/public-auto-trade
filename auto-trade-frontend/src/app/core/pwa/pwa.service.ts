import { Injectable, inject, signal } from '@angular/core';
import { SwUpdate, VersionReadyEvent } from '@angular/service-worker';
import { filter } from 'rxjs';

/** Chrome / Edge / Android 的安裝事件（標準還沒定案，所以自己定義型別） */
interface BeforeInstallPromptEvent extends Event {
  prompt(): Promise<void>;
  userChoice: Promise<{ outcome: 'accepted' | 'dismissed' }>;
}

/**
 * 安裝到手機／電腦（PWA）與新版本提示
 * - Android、電腦版 Chrome / Edge：瀏覽器允許時顯示「安裝 App」按鈕
 * - iPhone：Safari 沒有安裝 API，只能提示「分享 › 加入主畫面」
 * - 網站更新後，提示重新整理以套用新版本
 */
@Injectable({ providedIn: 'root' })
export class PwaService {
  private readonly updates = inject(SwUpdate, { optional: true });
  private deferred: BeforeInstallPromptEvent | null = null;

  readonly canInstall = signal(false);
  readonly updateReady = signal(false);
  readonly installed = signal(isStandalone());
  readonly isIos = /iphone|ipad|ipod/i.test(globalThis.navigator?.userAgent ?? '');

  constructor() {
    if (typeof window === 'undefined') return;
    window.addEventListener('beforeinstallprompt', (e) => {
      e.preventDefault();
      this.deferred = e as BeforeInstallPromptEvent;
      this.canInstall.set(true);
    });
    window.addEventListener('appinstalled', () => {
      this.deferred = null;
      this.canInstall.set(false);
      this.installed.set(true);
    });
    if (this.updates?.isEnabled) {
      this.updates.versionUpdates
        .pipe(filter((e): e is VersionReadyEvent => e.type === 'VERSION_READY'))
        .subscribe(() => this.updateReady.set(true));
    }
  }

  async install(): Promise<void> {
    if (!this.deferred) return;
    await this.deferred.prompt();
    await this.deferred.userChoice;
    this.deferred = null;
    this.canInstall.set(false);
  }

  reload(): void {
    document.location.reload();
  }
}

function isStandalone(): boolean {
  if (typeof window === 'undefined') return false;
  return (
    window.matchMedia?.('(display-mode: standalone)').matches ||
    (navigator as Navigator & { standalone?: boolean }).standalone === true
  );
}
