import { Component, DestroyRef, OnInit, computed, inject, output, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';

import { AdminApiService } from '../../core/admin/admin-api.service';
import { AuthService } from '../../core/auth/auth.service';
import { MarketDataService, MarketSource, taipeiDate } from '../../core/market/market-data.service';
import {
  StockDirectoryService,
  StockEntry,
  marketLabel,
  searchStocks,
} from '../../core/market/stock-directory';

const RECENT_PREFIX = 'auto-trade.recent-stocks.';
/** 最後看的股票：切換「個股總覽 / 技術分析 / …」分頁時沿用同一檔 */
const LAST_KEY = 'auto-trade.last-stock';
const MAX_RECENT = 8;

interface QuickPick {
  id: string;
  name: string | null;
}

export interface StockSelection {
  id: string;
  source: MarketSource;
}

/**
 * 個股頁共用的選股列：輸入代號、追蹤清單（管理員）或最近查看（會員）、決定資料來源。
 * 管理員優先讀資料庫（追蹤清單內的股票）；資料庫沒有、或會員，改用瀏覽器的 FinMind token 直接查。
 * 選定後網址帶 ?stock=，可以分享、重新整理不會掉。
 */
@Component({
  selector: 'app-stock-picker',
  imports: [FormsModule, RouterLink],
  template: `
    <form class="toolbar" (ngSubmit)="submit()">
      <div class="search">
        <input
          class="stock-input"
          name="stock"
          [ngModel]="draft()"
          (ngModelChange)="onType($event)"
          (focus)="onFocus()"
          (blur)="onBlur()"
          (keydown)="onKey($event)"
          placeholder="代號或名稱，例如 2330、台積電"
          autocomplete="off"
          inputmode="search"
          role="combobox"
          aria-label="搜尋股票（代號或名稱）"
          aria-autocomplete="list"
          aria-controls="stock-suggestions"
          [attr.aria-expanded]="showList()"
          [attr.aria-activedescendant]="showList() ? 'stock-opt-' + active() : null"
        />
        @if (showList()) {
          <ul class="suggest" id="stock-suggestions" role="listbox" aria-label="搜尋結果">
            @for (e of matches(); track e.id; let i = $index) {
              <li
                [id]="'stock-opt-' + i"
                role="option"
                [attr.aria-selected]="i === active()"
                [class.on]="i === active()"
                (mousedown)="$event.preventDefault(); choose(e)"
                (mouseenter)="active.set(i)"
              >
                <span class="num code">{{ e.id }}</span>
                <span class="name">{{ e.name }}</span>
                <small class="meta">{{ meta(e) }}</small>
              </li>
            }
          </ul>
        }
      </div>
      <button type="submit" class="primary">查詢</button>
      @if (stockId()) {
        <span class="source"
          >資料來源：{{
            source() === 'database' ? '資料庫（排程收集）' : 'FinMind（你的 token）'
          }}</span
        >
      }
    </form>

    @if (picks().length) {
      <div class="picks" [attr.aria-label]="isAdmin ? '追蹤清單' : '最近查看'">
        <span class="muted">{{ isAdmin ? '追蹤清單' : '最近查看' }}</span>
        @for (p of picks(); track p.id) {
          <button type="button" class="chip" [class.on]="p.id === stockId()" (click)="pick(p.id)">
            <span class="num">{{ p.id }}</span>
            @if (p.name) {
              {{ p.name }}
            }
          </button>
        }
      </div>
    }

    @if (notice()) {
      <div class="notice">
        {{ notice() }}
        @if (!canUseFinmind) {
          前往 <a routerLink="/settings/finmind">設定 › FinMind Token</a>。
        }
      </div>
    }
  `,
  styleUrl: '../../pages/market/market-page.scss',
  styles: `
    .search {
      position: relative;
      flex: 1 1 260px;
      min-width: 0;
      max-width: 420px;
    }
    .search .stock-input {
      width: 100%;
      box-sizing: border-box;
    }
    .suggest {
      position: absolute;
      left: 0;
      right: 0;
      top: calc(100% + 4px);
      z-index: 15;
      margin: 0;
      padding: 4px;
      list-style: none;
      background: var(--panel);
      border: 1px solid var(--line);
      border-radius: var(--radius);
      box-shadow: 0 12px 28px rgba(0, 0, 0, 0.45);
      max-height: 340px;
      overflow-y: auto;
    }
    .suggest li {
      display: flex;
      align-items: baseline;
      gap: 8px;
      min-height: 40px;
      padding: 8px 10px;
      border-radius: var(--radius);
      cursor: pointer;
    }
    .suggest li.on {
      background: var(--raised);
    }
    .code {
      color: var(--accent);
      font-weight: 600;
    }
    .name {
      flex-shrink: 0;
    }
    .meta {
      overflow: hidden;
      color: var(--text-muted);
      text-overflow: ellipsis;
      white-space: nowrap;
    }
  `,
})
export class StockPicker implements OnInit {
  private readonly market = inject(MarketDataService);
  private readonly auth = inject(AuthService);
  private readonly adminApi = inject(AdminApiService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly destroyRef = inject(DestroyRef);

  /** 選定股票且決定好資料來源後發出 */
  readonly selected = output<StockSelection>();

  private readonly directory = inject(StockDirectoryService);

  protected readonly draft = signal('');
  private readonly list = signal<StockEntry[]>([]);
  private readonly listOpen = signal(false);
  protected readonly active = signal(0);
  /** 邊打邊找：代號或名稱都可以 */
  protected readonly matches = computed(() => searchStocks(this.list(), this.draft()));
  protected readonly showList = computed(() => this.listOpen() && this.matches().length > 0);
  protected readonly stockId = signal<string | null>(null);
  protected readonly source = signal<MarketSource>(this.market.defaultSource());
  protected readonly picks = signal<QuickPick[]>([]);
  protected readonly notice = signal<string | null>(null);

  protected readonly canUseFinmind = this.market.canUseFinmind();
  protected readonly isAdmin = this.auth.isAdmin();

  ngOnInit(): void {
    this.loadPicks();
    this.route.queryParamMap.pipe(takeUntilDestroyed(this.destroyRef)).subscribe((p) => {
      const id = (p.get('stock') ?? '').trim().toUpperCase();
      if (id) {
        if (id !== this.stockId()) this.open(id);
        return;
      }
      // 沒帶代號：沿用其他分頁最後看的那一檔
      const last = readSession(LAST_KEY);
      if (last && /^[0-9A-Z]{4,6}$/.test(last)) {
        void this.router.navigate([], { queryParams: { stock: last }, replaceUrl: true });
      }
    });
  }

  protected submit(): void {
    const typed = this.draft().trim().toUpperCase();
    // 選單打開時按查詢／Enter = 選目前反白的那一檔；打的是代號就直接查
    if (this.showList() && !/^[0-9A-Z]{4,6}$/.test(typed)) {
      this.choose(this.matches()[this.active()]);
      return;
    }
    if (!/^[0-9A-Z]{4,6}$/.test(typed)) {
      const first = this.matches()[0];
      if (first) {
        this.choose(first);
        return;
      }
      this.notice.set(
        this.list().length ? '找不到這檔股票，換個關鍵字試試' : '請輸入 4～6 碼股票代號，例如 2330',
      );
      return;
    }
    this.listOpen.set(false);
    void this.router.navigate([], { queryParams: { stock: typed } });
  }

  protected onType(v: string): void {
    this.draft.set(v);
    this.active.set(0);
    this.listOpen.set(true);
  }

  protected onFocus(): void {
    if (!this.list().length) {
      this.directory
        .list()
        .pipe(takeUntilDestroyed(this.destroyRef))
        .subscribe((l) => this.list.set(l));
    }
    if (this.draft() && this.draft() !== this.stockId()) this.listOpen.set(true);
  }

  protected onBlur(): void {
    this.listOpen.set(false);
  }

  protected onKey(e: KeyboardEvent): void {
    if (!this.showList()) return;
    const n = this.matches().length;
    if (e.key === 'ArrowDown') {
      e.preventDefault();
      this.active.update((i) => (i + 1) % n);
    } else if (e.key === 'ArrowUp') {
      e.preventDefault();
      this.active.update((i) => (i - 1 + n) % n);
    } else if (e.key === 'Escape') {
      this.listOpen.set(false);
    }
  }

  protected choose(e: StockEntry | undefined): void {
    if (!e) return;
    this.listOpen.set(false);
    this.draft.set(e.id);
    void this.router.navigate([], { queryParams: { stock: e.id } });
  }

  protected meta(e: StockEntry): string {
    return [marketLabel(e.market), e.industry].filter(Boolean).join('・');
  }

  protected pick(id: string): void {
    void this.router.navigate([], { queryParams: { stock: id } });
  }

  private open(id: string): void {
    this.stockId.set(id);
    this.draft.set(id);
    this.listOpen.set(false);
    this.notice.set(null);
    writeSession(LAST_KEY, id);
    const source = this.market.defaultSource();
    if (source === 'finmind' && !this.canUseFinmind) {
      this.notice.set('需要先設定 FinMind Token');
      return;
    }
    if (source === 'database') {
      // 管理員：先看資料庫有沒有這檔（追蹤清單內才有）；沒有就改用瀏覽器 token 查 FinMind
      this.market.bars(id, taipeiDate(30), taipeiDate(), 'database').subscribe({
        next: (rows) => {
          if (rows.length) return this.emit(id, 'database');
          if (this.canUseFinmind) {
            this.notice.set(
              '這檔不在追蹤清單，資料庫沒有資料，改用你的瀏覽器 FinMind Token 即時查詢。',
            );
            return this.emit(id, 'finmind');
          }
          this.notice.set(
            '這檔不在追蹤清單，資料庫沒有資料。可以加入追蹤清單，或在設定貼上瀏覽器 FinMind Token 即時查詢。',
          );
        },
        error: () => this.emit(id, 'database'),
      });
      return;
    }
    this.emit(id, 'finmind');
  }

  private emit(id: string, source: MarketSource): void {
    this.source.set(source);
    this.remember(id);
    this.selected.emit({ id, source });
  }

  // ---------------------------------------------------------------- 快速選股

  private loadPicks(): void {
    if (this.isAdmin) {
      this.adminApi.watchlist().subscribe({
        next: (list) => this.picks.set(list.map((w) => ({ id: w.stockId, name: w.stockName }))),
        error: () => this.picks.set([]),
      });
    } else {
      this.picks.set(this.readRecent().map((id) => ({ id, name: null })));
    }
  }

  private recentKey(): string {
    return RECENT_PREFIX + (this.auth.user()?.id ?? 'guest');
  }

  private readRecent(): string[] {
    try {
      const v = JSON.parse(localStorage.getItem(this.recentKey()) ?? '[]');
      return Array.isArray(v) ? v.filter((x) => typeof x === 'string').slice(0, MAX_RECENT) : [];
    } catch {
      return [];
    }
  }

  private remember(id: string): void {
    if (this.isAdmin) return;
    const list = [id, ...this.readRecent().filter((x) => x !== id)].slice(0, MAX_RECENT);
    try {
      localStorage.setItem(this.recentKey(), JSON.stringify(list));
    } catch {
      // 不能存就算了
    }
    this.picks.set(list.map((x) => ({ id: x, name: null })));
  }
}

function readSession(key: string): string | null {
  try {
    return sessionStorage.getItem(key);
  } catch {
    return null;
  }
}

function writeSession(key: string, value: string): void {
  try {
    sessionStorage.setItem(key, value);
  } catch {
    // 不能存就算了
  }
}
