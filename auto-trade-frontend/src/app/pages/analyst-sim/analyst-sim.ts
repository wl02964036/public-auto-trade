import { Component, OnInit, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';

import { AdminApiService } from '../../core/admin/admin-api.service';
import { SimAccount, SimOrder, SimOrderStatus } from '../../core/analyst/analyst.model';
import * as f from '../../core/market/format';
import { CompareChart, ComparePoint } from '../../shared/charts/compare-chart';
import { PlanSteps } from '../../shared/plan-steps/plan-steps';

const STATUS_LABELS: Record<SimOrderStatus, string> = {
  OPEN: '等待成交',
  FILLED: '成交',
  EXPIRED: '未成交',
  REPLACED: '被取代',
};

/**
 * AI 帳戶（管理員）：AI 分析師自己管的 30 萬模擬帳戶。
 * 總資產與報酬率對照 0050、持股、等待成交的掛單、最近的成交紀錄。
 */
@Component({
  selector: 'app-analyst-sim',
  imports: [CompareChart, RouterLink, PlanSteps],
  templateUrl: './analyst-sim.html',
  styleUrls: ['../market/market-page.scss', './analyst-sim.scss'],
})
export class AnalystSim implements OnInit {
  private readonly api = inject(AdminApiService);
  protected readonly f = f;
  protected readonly Math = Math;
  protected readonly statuses = STATUS_LABELS;

  protected readonly data = signal<SimAccount | null>(null);
  protected readonly error = signal<string | null>(null);

  /** 報酬率走勢（%，時間加權）：AI 帳戶 vs 0050（影子帳戶再加你自己的帳戶） */
  protected readonly curve = computed<ComparePoint[]>(() => {
    const d = this.data();
    if (!d || d.opened === false) return [];
    if (d.curve?.length) {
      return d.curve.map((p) => ({ date: p.date, a: p.ai ?? 0, b: p.benchmark, c: p.owner ?? null }));
    }
    const base = d.startCash;
    return d.nav.map((n) => ({
      date: n.date,
      a: ((n.total - base) / base) * 100,
      b: n.benchmarkValue === null ? null : ((n.benchmarkValue - base) / base) * 100,
    }));
  });

  /** 贏過 0050 幾個百分點 */
  protected readonly excess = computed(() => {
    const d = this.data();
    if (!d || d.opened === false || d.benchmark.returnPct === null) return null;
    return d.returnPct - d.benchmark.returnPct;
  });

  /** 影子帳戶：AI 贏你幾個百分點 */
  protected readonly vsOwner = computed(() => {
    const d = this.data();
    if (!d || d.opened === false || !d.mirror || d.owner?.returnPct == null) return null;
    return d.returnPct - d.owner.returnPct;
  });

  protected readonly pctFormat = (v: number) => `${v.toFixed(2)}%`;

  /** 重設 AI 帳戶：先跳確認視窗（不可逆） */
  protected readonly confirming = signal(false);
  protected readonly resetting = signal(false);
  protected readonly resetError = signal<string | null>(null);

  protected askReset(): void {
    this.resetError.set(null);
    this.confirming.set(true);
  }

  protected doReset(): void {
    this.resetting.set(true);
    this.api.resetSimAccount().subscribe({
      next: (d) => {
        this.data.set(d);
        this.resetting.set(false);
        this.confirming.set(false);
      },
      error: () => {
        this.resetting.set(false);
        this.resetError.set('重設失敗，請稍後再試');
      },
    });
  }

  ngOnInit(): void {
    this.api.simAccount().subscribe({
      next: (d) => this.data.set(d),
      error: () => this.error.set('讀取 AI 帳戶失敗，請稍後再試'),
    });
  }

  protected label(id: string, name: string | null): string {
    return name ? `${id} ${name}` : id;
  }

  protected orderPrice(o: SimOrder): string {
    return o.type === 'OPEN' ? '開盤價' : f.price(o.price);
  }

  /** 持股的收盤價（估沒有價格的批次） */
  protected closeOf(stockId: string): number | null {
    return this.data()?.holdings?.find((h) => h.stockId === stockId)?.close ?? null;
  }

  protected money(v: number | null | undefined): string {
    return v === null || v === undefined ? '—' : f.price(v, 0);
  }
}
