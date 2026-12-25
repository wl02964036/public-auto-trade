import { Component } from '@angular/core';
import { RouterLink, RouterLinkActive } from '@angular/router';

/** 個股頁的頁籤：總覽、技術、籌碼、基本面、定期定額回測，切換時沿用同一檔股票（?stock=） */
@Component({
  selector: 'app-stock-tabs',
  imports: [RouterLink, RouterLinkActive],
  template: `
    <nav class="stock-tabs" aria-label="個股資料">
      @for (t of tabs; track t.path) {
        <a
          [routerLink]="['/market/stock', t.path]"
          queryParamsHandling="preserve"
          routerLinkActive="on"
          ariaCurrentWhenActive="page"
          >{{ t.label }}</a
        >
      }
    </nav>
  `,
  styles: `
    .stock-tabs {
      display: flex;
      gap: 6px;
      margin: 0 0 16px;
      overflow-x: auto;
      scrollbar-width: none;
    }
    .stock-tabs::-webkit-scrollbar {
      display: none;
    }
    a {
      flex-shrink: 0;
      display: inline-flex;
      align-items: center;
      min-height: 40px;
      padding: 0 16px;
      border: 1px solid var(--line);
      border-radius: 999px;
      color: var(--text-muted);
      text-decoration: none;
      white-space: nowrap;
    }
    a:hover {
      color: var(--text);
    }
    a.on {
      border-color: transparent;
      background: var(--accent-soft);
      color: var(--accent);
      font-weight: 600;
    }
  `,
})
export class StockTabs {
  protected readonly tabs = [
    { label: '總覽', path: 'overview' },
    { label: '技術', path: 'technical' },
    { label: '籌碼', path: 'chips' },
    { label: '基本面', path: 'fundamental' },
    { label: '定期定額', path: 'dca' },
  ];
}
