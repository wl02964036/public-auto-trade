import { Component, input } from '@angular/core';

export type IconName =
  | 'dashboard'
  | 'today'
  | 'picks'
  | 'portfolio'
  | 'market'
  | 'schedule'
  | 'analyst'
  | 'settings'
  | 'panel';

/**
 * 簡單的 SVG 圖示元件，線條風格，顏色跟隨文字顏色 (currentColor)。
 * 用法：<app-icon name="market" />
 */
@Component({
  selector: 'app-icon',
  host: { class: 'app-icon', 'aria-hidden': 'true' },
  styles: `
    :host {
      display: inline-flex;
      width: 1.375rem;
      height: 1.375rem;
      flex-shrink: 0;
    }
    svg {
      width: 100%;
      height: 100%;
    }
  `,
  template: `
    <svg
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      stroke-width="1.8"
      stroke-linecap="round"
      stroke-linejoin="round"
    >
      @switch (name()) {
        @case ('dashboard') {
          <rect x="3" y="3" width="7" height="9" rx="1.5" />
          <rect x="14" y="3" width="7" height="5" rx="1.5" />
          <rect x="14" y="12" width="7" height="9" rx="1.5" />
          <rect x="3" y="16" width="7" height="5" rx="1.5" />
        }
        @case ('today') {
          <circle cx="12" cy="12" r="4" />
          <path d="M12 2v2M12 20v2M4.9 4.9l1.4 1.4M17.7 17.7l1.4 1.4M2 12h2M20 12h2M4.9 19.1l1.4-1.4M17.7 6.3l1.4-1.4" />
        }
        @case ('picks') {
          <circle cx="12" cy="12" r="9" />
          <circle cx="12" cy="12" r="5" />
          <circle cx="12" cy="12" r="1.2" />
        }
        @case ('portfolio') {
          <rect x="3" y="7" width="18" height="13" rx="2" />
          <path d="M8 7V5a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2" />
          <path d="M3 13h18" />
        }
        @case ('market') {
          <path d="M3 3v18h18" />
          <path d="M9 5v3" />
          <rect x="7" y="8" width="4" height="6" rx="1" />
          <path d="M9 14v3" />
          <path d="M17 3v2" />
          <rect x="15" y="5" width="4" height="8" rx="1" />
          <path d="M17 13v3" />
        }
        @case ('schedule') {
          <circle cx="12" cy="12" r="9" />
          <path d="M12 7v5l3.5 2" />
        }
        @case ('analyst') {
          <path d="M11 3l1.9 5.1L18 10l-5.1 1.9L11 17l-1.9-5.1L4 10l5.1-1.9z" />
          <path d="M18.5 15l.8 2.2 2.2.8-2.2.8-.8 2.2-.8-2.2-2.2-.8 2.2-.8z" />
        }
        @case ('settings') {
          <path d="M4 6h9M17 6h3M4 12h3M11 12h9M4 18h11M19 18h1" />
          <circle cx="15" cy="6" r="2" />
          <circle cx="9" cy="12" r="2" />
          <circle cx="17" cy="18" r="2" />
        }
        @case ('panel') {
          <rect x="3" y="3" width="18" height="18" rx="2.5" />
          <path d="M9 3v18" />
        }
      }
    </svg>
  `,
})
export class Icon {
  readonly name = input.required<IconName>();
}
