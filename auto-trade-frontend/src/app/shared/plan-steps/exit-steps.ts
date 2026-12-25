import { Component, input } from '@angular/core';

import { ExitPlan } from '../../core/analyst/analyst.model';
import { vsAvg } from '../../core/analyst/next-open';
import * as f from '../../core/market/format';

/**
 * 分批賣出計畫：① 到目標價先賣一部分（鎖住獲利）② 其餘從最高收盤回落 N% 就出場（移動停損）。
 */
@Component({
  selector: 'app-exit-steps',
  template: `
    <div class="exit">
      <span class="title">分批賣出</span>
      <ol>
        @if (exit().targetPrice !== null && exit().targetShares !== null) {
          <li>
            <span class="mark" aria-hidden="true">1</span>
            到 <b class="num">{{ f.price(exit().targetPrice) }}</b> 先賣
            <b class="num">{{ exit().targetShares!.toLocaleString('zh-TW') }}</b> 股
            @if (avgCost() !== null) {
              <span class="muted"
                >（{{ exit().targetPrice! < avgCost()! ? '反彈減碼' : '停利' }}，{{
                  vsAvg(exit().targetPrice, avgCost())
                }}）</span
              >
            }
          </li>
        }
        <li>
          <span class="mark" aria-hidden="true">{{ exit().targetPrice !== null ? 2 : 1 }}</span>
          {{ exit().targetPrice !== null ? '其餘' : '全部' }}從最高收盤回落
          <b class="num">{{ exit().trailingPct }}%</b> 就出場
          @if (trailingStop() !== null) {
            <span class="muted">（目前約 {{ f.price(trailingStop()) }}）</span>
          }
        </li>
      </ol>
      @if (exit().note) {
        <small class="muted">{{ exit().note }}</small>
      }
    </div>
  `,
  styles: `
    .exit {
      margin: 8px 0 0;
      padding: 10px 12px;
      border: 1px dashed var(--line);
      border-radius: var(--radius);
      font-size: 0.8125rem;
    }
    .title {
      color: var(--price-down);
      font-weight: 600;
    }
    ol {
      list-style: none;
      margin: 6px 0 2px;
      padding: 0;
      display: flex;
      flex-direction: column;
      gap: 4px;
    }
    li {
      display: flex;
      flex-wrap: wrap;
      gap: 4px 6px;
      align-items: baseline;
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
    .muted {
      color: var(--text-muted);
    }
    .num {
      font-variant-numeric: tabular-nums;
    }
  `,
})
export class ExitSteps {
  readonly exit = input.required<ExitPlan>();
  /** 資料包算好的移動停損價（有的話顯示） */
  readonly trailingStop = input<number | null>(null);
  /** 寫報告時的持股均價（有的話標出停利還是反彈減碼、比均價幾 %） */
  readonly avgCost = input<number | null>(null);
  protected readonly f = f;
  protected readonly vsAvg = vsAvg;
}
