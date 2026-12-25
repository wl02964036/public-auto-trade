import { DatePipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { SwPush } from '@angular/service-worker';
import { firstValueFrom } from 'rxjs';

import { AuthService } from '../../core/auth/auth.service';
import { PwaService } from '../../core/pwa/pwa.service';
import {
  PushApiService,
  PushPreferences,
  PushStatus,
  deviceName,
  generateVapidKeys,
} from '../../core/push/push.service';

/**
 * 通知設定：開啟這台裝置的推播、選要收哪些通知、送測試。
 * 伺服器還沒有推播金鑰時，管理員可以在這裡產生（貼到 Render 環境變數）。
 */
@Component({
  selector: 'app-notifications',
  imports: [DatePipe, FormsModule],
  templateUrl: './notifications.html',
  styleUrl: './notifications.scss',
})
export class Notifications implements OnInit {
  private readonly api = inject(PushApiService);
  private readonly swPush = inject(SwPush);
  protected readonly auth = inject(AuthService);
  protected readonly pwa = inject(PwaService);

  protected readonly status = signal<PushStatus | null>(null);
  protected readonly error = signal<string | null>(null);
  protected readonly message = signal<string | null>(null);
  protected readonly busy = signal(false);
  protected readonly keys = signal<{ publicKey: string; privateKey: string } | null>(null);
  protected readonly permission = signal<NotificationPermission | 'unsupported'>(
    typeof Notification === 'undefined' ? 'unsupported' : Notification.permission,
  );
  protected prefs: PushPreferences = {
    jobDone: true,
    jobFailed: true,
    aiReport: true,
    siteUpdate: true,
  };

  /** 瀏覽器支不支援（開發模式沒有 service worker；iPhone 要先加入主畫面） */
  protected readonly supported = this.swPush.isEnabled && 'PushManager' in globalThis;

  ngOnInit(): void {
    void this.load();
  }

  private async load(): Promise<void> {
    try {
      const sub = this.supported ? await firstValueFrom(this.swPush.subscription) : null;
      const s = await firstValueFrom(this.api.status(sub?.endpoint ?? null));
      this.status.set(s);
      this.prefs = { ...s.preferences };
    } catch {
      this.error.set('讀取通知設定失敗，請稍後再試');
    }
  }

  protected async enable(): Promise<void> {
    const s = this.status();
    if (!s?.enabled) return;
    this.clear();
    this.busy.set(true);
    try {
      const sub = await this.swPush.requestSubscription({ serverPublicKey: s.publicKey });
      await firstValueFrom(this.api.subscribe(sub.toJSON(), deviceName()));
      this.permission.set(Notification.permission);
      this.message.set('這台裝置已開啟通知，可以按「送測試通知」試試看');
      await this.load();
    } catch (e) {
      this.permission.set(
        typeof Notification === 'undefined' ? 'unsupported' : Notification.permission,
      );
      this.error.set(
        this.permission() === 'denied'
          ? '通知權限被拒絕了，請到瀏覽器或手機設定裡允許這個網站的通知'
          : e instanceof HttpErrorResponse
            ? (e.error?.message ?? '伺服器拒絕訂閱')
            : '開啟通知失敗',
      );
    } finally {
      this.busy.set(false);
    }
  }

  protected async disable(): Promise<void> {
    this.clear();
    this.busy.set(true);
    try {
      const sub = await firstValueFrom(this.swPush.subscription);
      if (sub) {
        await firstValueFrom(this.api.unsubscribe(sub.endpoint));
        await this.swPush.unsubscribe();
      }
      this.message.set('這台裝置已關閉通知');
      await this.load();
    } catch {
      this.error.set('關閉通知失敗');
    } finally {
      this.busy.set(false);
    }
  }

  protected savePrefs(): void {
    this.clear();
    this.api.savePreferences(this.prefs).subscribe({
      next: (p) => {
        this.prefs = { ...p };
        this.message.set('已儲存');
      },
      error: () => this.error.set('儲存失敗'),
    });
  }

  protected test(): void {
    this.clear();
    this.api.test().subscribe({
      next: () => this.message.set('已排入，約 30 秒內會收到'),
      error: (e: HttpErrorResponse) => this.error.set(e.error?.message ?? '送出失敗'),
    });
  }

  protected async makeKeys(): Promise<void> {
    this.keys.set(await generateVapidKeys());
  }

  protected copy(text: string): void {
    void navigator.clipboard?.writeText(text);
    this.message.set('已複製');
  }

  private clear(): void {
    this.error.set(null);
    this.message.set(null);
  }
}
