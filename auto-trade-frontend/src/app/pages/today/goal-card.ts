import { Component, computed, input, signal } from '@angular/core';

import * as f from '../../core/market/format';

/** 目標金額 */
export const GOAL = 1_000_000;
const RATES = [0, 5, 8, 10];
const RATE_KEY = 'auto-trade.goal-rate';

/**
 * 從現在的資產、每月投入、年報酬，估幾個月後到目標（每月複利、月底投入）。
 * 已經到了是 0；永遠到不了（沒有投入也沒有報酬）是 null。
 */
export function monthsToGoal(now: number, monthly: number, annualPct: number, goal = GOAL): number | null {
  if (now >= goal) return 0;
  const i = Math.pow(1 + annualPct / 100, 1 / 12) - 1;
  if (i === 0) return monthly > 0 ? Math.ceil((goal - now) / monthly) : null;
  const k = monthly / i;
  if (now + k <= 0) return null;
  return Math.ceil(Math.log((goal + k) / (now + k)) / Math.log(1 + i));
}

function readRate(): number {
  try {
    const raw = localStorage.getItem(RATE_KEY);
    const v = raw === null ? NaN : Number(raw);
    return RATES.includes(v) ? v : 8;
  } catch {
    return 8;
  }
}

/**
 * 100 萬目標追蹤（今天頁）：現在多少、照目前的定期定額要多久，以及多投一點或報酬好一點能快多少。
 */
@Component({
  selector: 'app-goal-card',
  template: `
    <div class="goal">
      <div class="row-between">
        <h2>目標 {{ f.price(goal / 10000, 0) }} 萬</h2>
        <span class="muted small num">{{ pct().toFixed(1) }}%</span>
      </div>
      <div class="bar" role="progressbar" [attr.aria-valuenow]="pct()" aria-valuemin="0" aria-valuemax="100">
        <span [style.width.%]="pct()"></span>
      </div>
      <p class="small sub">
        現在 <b class="num">{{ f.price(total(), 0) }}</b> 元・還差
        <b class="num">{{ f.price(Math.max(goal - total(), 0), 0) }}</b> 元・每月投入
        <b class="num">{{ f.price(monthly(), 0) }}</b> 元
      </p>

      <div class="rates" role="group" aria-label="假設年報酬">
        <span class="muted small">假設年報酬</span>
        @for (r of rates; track r) {
          <button type="button" class="chip" [class.on]="rate() === r" (click)="setRate(r)">{{ r }}%</button>
        }
      </div>

      @if (months(); as m) {
        <p class="eta">
          約 <b class="num">{{ duration(m) }}</b> 後
          <span class="muted">（{{ eta(m) }}）</span>
        </p>
        <ul class="levers small">
          @if (fasterByMore() !== null) {
            <li>每月多投 1,000 元 → 提早 <b class="num">{{ duration(fasterByMore()!) }}</b></li>
          }
          @if (fasterByRate() !== null) {
            <li>年報酬多 1% → 提早 <b class="num">{{ duration(fasterByRate()!) }}</b></li>
          }
        </ul>
      } @else if (months() === 0) {
        <p class="eta">已經達標 🎉</p>
      } @else {
        <p class="eta muted">沒有每月投入、報酬又是 0% 的話到不了。</p>
      }
      <p class="hint muted small">
        只算你自己的股票現值加上還沒投入的預算。假設每年報酬都一樣，實際會上下波動，只當方向參考。
      </p>
    </div>
  `,
  styles: `
    :host {
      display: block;
    }
    .goal h2 {
      margin: 0;
    }
    .row-between {
      display: flex;
      align-items: baseline;
      justify-content: space-between;
      gap: 8px;
    }
    .bar {
      height: 10px;
      margin: 10px 0 8px;
      border-radius: 999px;
      background: var(--raised);
      overflow: hidden;

      span {
        display: block;
        height: 100%;
        border-radius: 999px;
        background: var(--accent);
      }
    }
    .sub {
      margin: 0 0 10px;
      color: var(--text-muted);
      b {
        color: var(--text);
      }
    }
    .rates {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 6px;
    }
    .chip {
      padding: 3px 10px;
      border: 1px solid var(--line);
      border-radius: 999px;
      background: transparent;
      color: var(--text-muted);
      font: inherit;
      font-size: 0.8125rem;
      cursor: pointer;

      &.on {
        border-color: var(--accent);
        background: var(--accent-soft);
        color: var(--accent);
      }
    }
    .eta {
      margin: 12px 0 4px;
      font-size: 1.0625rem;
      b {
        color: var(--accent);
        font-size: 1.25rem;
      }
    }
    .levers {
      margin: 4px 0 0;
      padding-left: 1.1rem;
      color: var(--text-muted);
      line-height: 1.7;
      b {
        color: var(--text);
      }
    }
    .hint {
      margin: 10px 0 0;
    }
    .small {
      font-size: 0.8125rem;
    }
    .muted {
      color: var(--text-muted);
    }
    .num {
      font-variant-numeric: tabular-nums;
    }
  `,
})
export class GoalCard {
  readonly total = input.required<number>();
  readonly monthly = input.required<number>();
  protected readonly goal = GOAL;
  protected readonly rates = RATES;
  protected readonly f = f;
  protected readonly Math = Math;
  protected readonly rate = signal(readRate());

  protected readonly pct = computed(() => Math.min(100, Math.max(0, (this.total() / GOAL) * 100)));

  protected readonly months = computed(() => monthsToGoal(this.total(), this.monthly(), this.rate()));

  protected readonly fasterByMore = computed(() => this.saved(monthsToGoal(this.total(), this.monthly() + 1000, this.rate())));

  protected readonly fasterByRate = computed(() => this.saved(monthsToGoal(this.total(), this.monthly(), this.rate() + 1)));

  protected setRate(r: number): void {
    this.rate.set(r);
    try {
      localStorage.setItem(RATE_KEY, String(r));
    } catch {
      /* 無痕模式等存不了，沒關係 */
    }
  }

  /** 比原本快幾個月（原本到不了或沒有更快就不顯示） */
  private saved(other: number | null): number | null {
    const base = this.months();
    if (base === null || base === 0 || other === null) return null;
    return base - other > 0 ? base - other : null;
  }

  /** 92 個月 → 7 年 8 個月 */
  protected duration(m: number): string {
    const y = Math.floor(m / 12);
    const r = m % 12;
    if (!y) return `${r} 個月`;
    return r ? `${y} 年 ${r} 個月` : `${y} 年`;
  }

  /** 預計達標的年月 */
  protected eta(m: number): string {
    const d = new Date();
    d.setMonth(d.getMonth() + m);
    return `${d.getFullYear()} 年 ${d.getMonth() + 1} 月`;
  }
}
