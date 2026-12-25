import { Component, DestroyRef, computed, inject, input, model, output, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';

import {
  StockDirectoryService,
  StockEntry,
  marketLabel,
  searchStocks,
} from '../../core/market/stock-directory';

const CODE = /^[0-9A-Z]{4,6}$/;

/**
 * 股票搜尋框（代號或名稱，邊打邊出選單），跟個股頁的搜尋一樣。
 * 選了一檔就把代號填進來並發出 picked；Enter 時選單開著就選反白那一檔。
 */
@Component({
  selector: 'app-stock-search',
  imports: [FormsModule],
  template: `
    <div class="search">
      <input
        class="stock-input"
        [name]="name()"
        [ngModel]="value()"
        (ngModelChange)="onType($event)"
        (focus)="onFocus()"
        (blur)="listOpen.set(false)"
        (keydown)="onKey($event)"
        [placeholder]="placeholder()"
        autocomplete="off"
        inputmode="search"
        role="combobox"
        [attr.aria-label]="label()"
        aria-autocomplete="list"
        [attr.aria-controls]="name() + '-suggestions'"
        [attr.aria-expanded]="showList()"
        [attr.aria-activedescendant]="showList() ? name() + '-opt-' + active() : null"
      />
      @if (showList()) {
        <ul class="suggest" [id]="name() + '-suggestions'" role="listbox" aria-label="搜尋結果">
          @for (e of matches(); track e.id; let i = $index) {
            <li
              [id]="name() + '-opt-' + i"
              role="option"
              [attr.aria-selected]="i === active()"
              [class.on]="i === active()"
              (mousedown)="$event.preventDefault(); choose(e)"
              (mouseenter)="active.set(i)"
            >
              <span class="code">{{ e.id }}</span>
              <span class="name">{{ e.name }}</span>
              <small class="meta">{{ meta(e) }}</small>
            </li>
          }
        </ul>
      }
    </div>
  `,
  styles: `
    :host {
      display: block;
      min-width: 0;
    }
    .search {
      position: relative;
    }
    .stock-input {
      width: 100%;
      box-sizing: border-box;
      padding: 7px 10px;
      border: 1px solid var(--line);
      border-radius: var(--radius);
      background: var(--ink);
      color: var(--text);
      font: inherit;
    }
    .stock-input:focus {
      outline: none;
      border-color: var(--accent);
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
      font-variant-numeric: tabular-nums;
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
export class StockSearch {
  private readonly directory = inject(StockDirectoryService);
  private readonly destroyRef = inject(DestroyRef);

  readonly value = model('');
  readonly name = input('stock');
  readonly placeholder = input('代號或名稱，例如 2330、台積電');
  readonly label = input('搜尋股票（代號或名稱）');
  /** 從選單選了一檔 */
  readonly picked = output<StockEntry>();

  private readonly list = signal<StockEntry[]>([]);
  protected readonly listOpen = signal(false);
  protected readonly active = signal(0);
  protected readonly matches = computed(() => searchStocks(this.list(), this.value()));
  protected readonly showList = computed(() => this.listOpen() && this.matches().length > 0);

  /**
   * 把打的字變成代號：本來就是代號直接用；打名稱就用選單第一檔；找不到回傳 null。
   */
  resolve(): string | null {
    const typed = this.value().trim().toUpperCase();
    if (CODE.test(typed)) return typed;
    return this.matches()[0]?.id ?? null;
  }

  protected onType(v: string): void {
    this.value.set(v);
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
    if (this.value() && !CODE.test(this.value().trim().toUpperCase())) this.listOpen.set(true);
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
    } else if (e.key === 'Enter') {
      // 選單開著：Enter = 選反白那一檔（不送出表單）
      e.preventDefault();
      this.choose(this.matches()[this.active()]);
    } else if (e.key === 'Escape') {
      this.listOpen.set(false);
    }
  }

  protected choose(e: StockEntry | undefined): void {
    if (!e) return;
    this.listOpen.set(false);
    this.value.set(e.id);
    this.picked.emit(e);
  }

  protected meta(e: StockEntry): string {
    return [marketLabel(e.market), e.industry].filter(Boolean).join('・');
  }
}
