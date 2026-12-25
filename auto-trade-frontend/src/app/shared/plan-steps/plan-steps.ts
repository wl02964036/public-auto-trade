import { Component, computed, input } from '@angular/core';

import { PositionPlan } from '../../core/analyst/analyst.model';
import * as f from '../../core/market/format';

/**
 * 分批買進計畫：共幾股、已買幾批、每一批的價格或條件。
 * 預留金額用各批價格估（沒有價格的批次用 fallback，通常是收盤價），不含手續費。
 */
@Component({
  selector: 'app-plan-steps',
  template: `
    <div class="plan">
      <div class="head">
        <span class="title">分批計畫</span>
        <span class="num">共 {{ plan().totalShares.toLocaleString('zh-TW') }} 股</span>
        <span class="muted">已買 {{ doneCount() }}/{{ plan().tranches.length }} 批</span>
        @if (reserved() > 0) {
          <span class="muted num">預留約 {{ f.price(reserved(), 0) }} 元</span>
        }
      </div>
      <ol>
        @for (t of plan().tranches; track $index) {
          <li [class.done]="t.done">
            <span class="mark" aria-hidden="true">{{ t.done ? '✓' : $index + 1 }}</span>
            <span class="num">{{ t.shares.toLocaleString('zh-TW') }} 股</span>
            @if (t.price !== null && t.price !== undefined) {
              <span class="num">{{ f.price(t.price) }}</span>
            }
            @if (t.condition) {
              <span class="muted">{{ t.condition }}</span>
            }
            @if (t.done) {
              <span class="sr-only">已買</span>
            }
          </li>
        }
      </ol>
      <small class="muted">停損 {{ f.price(plan().stopPrice) }}（整筆共用，跌破就不再買）・{{ plan().since }} 起 14 天內有效</small>
      @if (plan().review) {
        <p class="review"><b>重新評估{{ plan().reviewedAt ? '（' + plan().reviewedAt + '）' : '' }}：</b>{{ plan().review }}</p>
      }
    </div>
  `,
  styles: `
    .plan {
      margin: 8px 0 0;
      padding: 10px 12px;
      border: 1px dashed var(--line);
      border-radius: var(--radius);
      font-size: 0.8125rem;
    }
    .head {
      display: flex;
      flex-wrap: wrap;
      gap: 4px 10px;
      align-items: baseline;
    }
    .title {
      color: var(--accent);
      font-weight: 600;
    }
    .review {
      margin: 6px 0 0;
      color: var(--text);
    }
    ol {
      list-style: none;
      margin: 6px 0;
      padding: 0;
      display: flex;
      flex-direction: column;
      gap: 4px;
    }
    li {
      display: flex;
      flex-wrap: wrap;
      gap: 4px 10px;
      align-items: baseline;
    }
    li.done {
      color: var(--text-muted);
    }
    .mark {
      display: inline-flex;
      justify-content: center;
      min-width: 20px;
      height: 20px;
      border: 1px solid var(--line);
      border-radius: 50%;
      font-size: 0.75rem;
      line-height: 18px;
    }
    li.done .mark {
      border-color: var(--accent);
      color: var(--accent);
    }
    .muted {
      color: var(--text-muted);
    }
    .num {
      font-variant-numeric: tabular-nums;
    }
    .sr-only {
      position: absolute;
      width: 1px;
      height: 1px;
      overflow: hidden;
      clip: rect(0 0 0 0);
    }
  `,
})
export class PlanSteps {
  readonly plan = input.required<PositionPlan>();
  /** 沒有價格的批次用這個估預留金額 */
  readonly fallbackPrice = input<number | null>(null);
  protected readonly f = f;

  protected readonly doneCount = computed(() => this.plan().tranches.filter((t) => t.done).length);

  protected readonly reserved = computed(() =>
    this.plan()
      .tranches.filter((t) => !t.done)
      .reduce((sum, t) => sum + t.shares * (t.price ?? this.fallbackPrice() ?? 0), 0),
  );
}
