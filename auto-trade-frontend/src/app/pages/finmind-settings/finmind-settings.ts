import { DatePipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';

import { ServerFinmindStatus } from '../../core/admin/admin.model';
import { AdminApiService } from '../../core/admin/admin-api.service';
import { AuthService } from '../../core/auth/auth.service';
import { FinmindTokenService, FinmindUsage } from '../../core/finmind/finmind-token.service';

type CheckState = 'idle' | 'checking' | 'ok' | 'error';

@Component({
  selector: 'app-finmind-settings',
  imports: [DatePipe, FormsModule, RouterLink],
  template: `
    @if (auth.isAdmin()) {
      <section class="card">
        <h2>FinMind Token（排程用）</h2>
        <p class="lead">
          排程由 GitHub Actions 執行，token 設定在 GitHub repo 的
          Secrets（<code>APP_FINMIND_TOKEN</code>）。 網站後端（Render）不會呼叫 FinMind。
        </p>
        @if (server(); as f) {
          @if (f.pausedUntil) {
            <p class="status error">● 暫停呼叫中</p>
            <p class="usage">
              {{ f.pauseReason }}，{{ f.pausedUntil | date: 'MM-dd HH:mm' }} 前排程不會呼叫
              FinMind， 避免一直打被判定為濫用。
            </p>
          } @else if (f.used !== null && f.limit !== null) {
            <p class="status ok">● 已設定</p>
            <p class="usage">
              排程最後一次記錄（{{ f.checkedAt | date: 'MM-dd HH:mm' }}）：已用
              <span class="num">{{ f.used }}</span> / <span class="num">{{ f.limit }}</span> 次
            </p>
          } @else {
            <p class="status ok">● 已設定</p>
            <p class="usage">排程執行後會顯示用量。</p>
          }
        } @else if (serverError()) {
          <p class="status error" role="alert">● {{ serverError() }}</p>
        } @else {
          <p class="status">查詢中…</p>
        }
      </section>
    }
    <section class="card">
      <h2>{{ auth.isAdmin() ? 'FinMind Token（瀏覽器，資料檢視用）' : 'FinMind Token' }}</h2>
      <p class="lead">
        市場行情的數據由你的瀏覽器直接向 FinMind 查詢，使用你自己的 token 與額度。 還沒有 token？<a
          routerLink="/guide/finmind"
          >看申請教學</a
        >
      </p>

      <form (ngSubmit)="saveAndCheck()">
        <label for="finmind-token">API Token</label>
        <div class="input-row">
          <input
            id="finmind-token"
            name="token"
            [type]="show() ? 'text' : 'password'"
            autocomplete="off"
            spellcheck="false"
            placeholder="貼上 FinMind 的 API Token"
            [(ngModel)]="draft"
          />
          <button type="button" class="ghost" (click)="show.set(!show())">
            {{ show() ? '隱藏' : '顯示' }}
          </button>
        </div>

        <label class="check">
          <input type="checkbox" name="remember" [(ngModel)]="remember" />
          記住在這台裝置（不勾的話，關閉分頁後就會清除）
        </label>

        <div class="actions">
          <button
            type="submit"
            class="primary"
            [disabled]="!draft.trim() || state() === 'checking'"
          >
            儲存並測試
          </button>
          @if (tokens.hasToken()) {
            <button type="button" class="ghost danger" (click)="clear()">清除</button>
          }
        </div>
      </form>

      @switch (state()) {
        @case ('checking') {
          <p class="status">測試中…</p>
        }
        @case ('ok') {
          @if (usage(); as u) {
            <p class="status ok">
              ● 可以使用。本小時已用 <span class="num">{{ u.used }}</span> /
              <span class="num">{{ u.limit }}</span> 次
            </p>
          }
        }
        @case ('error') {
          <p class="status error" role="alert">● {{ error() }}</p>
        }
      }

      <ul class="notes">
        <li>
          Token 只存在你的瀏覽器，<strong>不會傳到 Auto Trade 的伺服器</strong>，我們也看不到。
        </li>
        <li>
          FinMind 免費會員每小時可查詢 600 次，部分資料（例如股權分散）需要 FinMind 付費方案。
        </li>
        <li>
          資料來源：<a href="https://finmindtrade.com/" target="_blank" rel="noopener">FinMind</a
          >。使用時請遵守 FinMind 的使用條款。
        </li>
      </ul>
    </section>
  `,
  styles: `
    .card + .card {
      margin-top: 16px;
    }
    .card {
      max-width: 620px;
      padding: 24px;
      background: var(--panel);
      border: 1px solid var(--line);
      border-radius: var(--radius-lg);
    }
    h2 {
      margin: 0 0 8px;
      font-size: 1.125rem;
    }
    .lead {
      margin: 0 0 20px;
      color: var(--text-muted);
    }
    a {
      color: var(--accent);
    }
    label {
      display: block;
      margin-bottom: 6px;
      font-weight: 500;
    }
    .input-row {
      display: flex;
      gap: 8px;
    }
    input[type='text'],
    input[type='password'] {
      flex: 1;
      min-width: 0;
      padding: 9px 12px;
      border: 1px solid var(--line);
      border-radius: var(--radius);
      background: var(--ink);
      color: var(--text);
      font: inherit;
      font-family: ui-monospace, monospace;
    }
    .check {
      display: flex;
      align-items: center;
      gap: 8px;
      margin: 14px 0 18px;
      font-weight: 400;
      color: var(--text-muted);
    }
    .actions {
      display: flex;
      gap: 10px;
    }
    button {
      padding: 8px 16px;
      border-radius: var(--radius);
      font: inherit;
      cursor: pointer;
    }
    .primary {
      border: none;
      background: var(--accent);
      color: var(--ink);
      font-weight: 600;
    }
    .primary:disabled {
      opacity: 0.5;
      cursor: not-allowed;
    }
    .ghost {
      border: 1px solid var(--line);
      background: var(--raised);
      color: var(--text);
    }
    .ghost.danger:hover {
      border-color: var(--danger);
      color: var(--danger);
    }
    .status {
      margin: 16px 0 0;
      font-weight: 600;
      color: var(--text-muted);
    }
    .status.ok {
      color: var(--ok);
    }
    .status.error {
      color: var(--danger);
    }
    .usage {
      margin: 6px 0 0;
      color: var(--text-muted);
    }
    code {
      font-family: ui-monospace, monospace;
      font-size: 0.875em;
      color: var(--accent);
    }
    .notes {
      margin: 24px 0 0;
      padding: 16px 0 0 1.25em;
      border-top: 1px solid var(--line);
      color: var(--text-muted);
      font-size: 0.875rem;
      line-height: 1.9;
    }
  `,
})
export class FinmindSettings implements OnInit {
  protected readonly tokens = inject(FinmindTokenService);
  protected readonly auth = inject(AuthService);
  private readonly adminApi = inject(AdminApiService);
  protected readonly server = signal<ServerFinmindStatus | null>(null);
  protected readonly serverError = signal('');

  protected draft = this.tokens.token() ?? '';
  protected remember = this.tokens.remembered();
  protected readonly show = signal(false);
  protected readonly state = signal<CheckState>('idle');
  protected readonly usage = signal<FinmindUsage | null>(null);
  protected readonly error = signal('');

  ngOnInit(): void {
    if (this.auth.isAdmin()) {
      this.adminApi.finmindStatus().subscribe({
        next: (res) => this.server.set(res),
        error: (err: HttpErrorResponse) =>
          this.serverError.set(err.status ? `查詢失敗（HTTP ${err.status}）` : '無法連線到後端'),
      });
    }
    if (this.tokens.hasToken()) {
      this.check();
    }
  }

  saveAndCheck(): void {
    this.tokens.save(this.draft, this.remember);
    this.check();
  }

  clear(): void {
    this.tokens.clear();
    this.draft = '';
    this.state.set('idle');
  }

  private check(): void {
    this.state.set('checking');
    this.tokens.checkUsage().subscribe({
      next: (usage) => {
        this.usage.set(usage);
        this.state.set('ok');
      },
      error: (err: HttpErrorResponse) => {
        this.error.set(
          err.status === 401 || err.status === 403
            ? 'Token 無效，請確認是否複製完整'
            : err.status === 402
              ? '本小時的 FinMind 查詢次數已用完，請稍後再試'
              : err.status === 0
                ? '瀏覽器無法連到 FinMind（可能是網路或跨網域限制），token 已儲存'
                : `FinMind 回應錯誤（HTTP ${err.status}）`,
        );
        this.state.set('error');
      },
    });
  }
}
