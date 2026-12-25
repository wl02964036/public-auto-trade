import { Component, DestroyRef, OnInit, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';

import { AdminApiService } from '../../core/admin/admin-api.service';
import {
  ScreenBacktest,
  ScreenMethod,
  ScreenMetrics,
  ScreenToday,
} from '../../core/screen/screen.model';
import * as f from '../../core/market/format';
import { screenCsv } from '../../core/screen/screen-csv';
import { MA_COLORS } from '../../shared/charts/chart-theme';
import { ComboChart, ComboSeries } from '../../shared/charts/combo-chart';

type View = 'today' | 'backtest';
type SortKey =
  | 'method'
  | 'rank'
  | 'changePct'
  | 'distQ'
  | 'slopeQ'
  | 'ret2m'
  | 'excess2m'
  | 'position'
  | 'mom6m'
  | 'fromHigh'
  | 'tradeValue';

/** 回測圖的平滑天數 */
const ROLLING = 20;

/**
 * 選股清單（管理員）：每天成交金額前 100 名普通股，用 FinMind 日 K（除權息還原）算指標。
 * 預設依成交金額名次排；回測（2025-09～2026-10）顯示 A／B／D 都沒有穩定贏過「100 檔隨便挑」，
 * 所以不定固定排序，三種方法留著當參考，之後交給 AI 綜合判斷。
 */
@Component({
  selector: 'app-market-screen',
  imports: [ComboChart, RouterLink],
  templateUrl: './market-screen.html',
  styleUrls: ['./market-page.scss', './market-screen.scss'],
})
export class MarketScreen implements OnInit {
  private readonly api = inject(AdminApiService);
  private readonly destroyRef = inject(DestroyRef);
  protected readonly f = f;

  protected readonly view = signal<View>('today');
  protected readonly methods: ScreenMethod[] = ['A', 'B', 'D', 'E', 'F'];

  // ---------------------------------------------------------------- 今日清單

  protected readonly today = signal<ScreenToday | null>(null);
  protected readonly todayError = signal<string | null>(null);
  protected readonly method = signal<ScreenMethod>('A');
  /** 預設依熱門名次（成交金額）排：回測顯示 A／B／D 都沒有穩定贏過隨便挑，先不定排序 */
  protected readonly sortKey = signal<SortKey>('rank');
  protected readonly sortDesc = signal(false);

  protected readonly missing = computed(
    () => this.today()?.rows.filter((r) => r.metrics.close === null).length ?? 0,
  );

  protected readonly rows = computed(() => {
    const t = this.today();
    if (!t) return [];
    const order = t.orders[this.method()] ?? [];
    const pos = new Map(order.map((id, i) => [id, i + 1]));
    const rows = t.rows.map((r) => ({ ...r, methodRank: pos.get(r.metrics.stockId) ?? null }));
    const key = this.sortKey();
    const dir = this.sortDesc() ? -1 : 1;
    const value = (r: (typeof rows)[number]): number | null =>
      key === 'method' ? r.methodRank : ((r.metrics[key] as number | null | undefined) ?? null);
    return [...rows].sort((a, b) => {
      const va = value(a);
      const vb = value(b);
      // 空值永遠排最後
      if (va === null && vb === null) return a.metrics.rank - b.metrics.rank;
      if (va === null) return 1;
      if (vb === null) return -1;
      return (va - vb) * dir;
    });
  });

  /** 搜尋（代號或名稱）、市場、只看 D 通過 */
  protected readonly query = signal('');
  protected readonly market = signal<'all' | 'twse' | 'tpex'>('all');
  protected readonly onlyPass = signal(false);

  /** 畫面上顯示的列：先排序（rows）再篩選 */
  protected readonly shown = computed(() => {
    const q = this.query().trim().toLowerCase();
    const mk = this.market();
    const pass = this.onlyPass();
    return this.rows().filter(
      (r) =>
        (!q || r.metrics.stockId.toLowerCase().includes(q) || (r.name ?? '').toLowerCase().includes(q)) &&
        (mk === 'all' || r.metrics.market === mk) &&
        (!pass || this.filterState(r.metrics) === 'pass'),
    );
  });

  protected clearFilters(): void {
    this.query.set('');
    this.market.set('all');
    this.onlyPass.set(false);
  }

  /** 匯出 CSV：照畫面上的篩選與排序 */
  protected exportCsv(): void {
    const t = this.today();
    if (!t?.date) return;
    const csv = screenCsv(
      this.shown().map((r) => ({ ...r, filter: this.filterState(r.metrics) })),
      this.method(),
    );
    const url = URL.createObjectURL(new Blob([csv], { type: 'text/csv;charset=utf-8' }));
    const a = document.createElement('a');
    a.href = url;
    a.download = `選股清單-${t.date}.csv`;
    a.click();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
  }

  protected setSort(key: SortKey): void {
    if (this.sortKey() === key) {
      this.sortDesc.set(!this.sortDesc());
    } else {
      this.sortKey.set(key);
      // 數字欄預設由大到小；名次類由小到大
      this.sortDesc.set(!['method', 'rank', 'distQ', 'position'].includes(key));
    }
  }

  protected setMethod(m: ScreenMethod): void {
    this.method.set(m);
    this.sortKey.set('method');
    this.sortDesc.set(false);
  }

  protected sortByRank(): void {
    this.sortKey.set('rank');
    this.sortDesc.set(false);
  }

  protected arrow(key: SortKey): string {
    return this.sortKey() === key ? (this.sortDesc() ? ' ▼' : ' ▲') : '';
  }

  /** D 篩選：通過、沒通過，或指標算不出來（不判斷） */
  protected filterState(m: ScreenMetrics): 'pass' | 'fail' | 'unknown' {
    if (m.ret2m === null || m.position === null || m.ma20 === null || m.slopeQ === null) return 'unknown';
    return this.passes(m) ? 'pass' : 'fail';
  }

  protected passes(m: ScreenMetrics): boolean {
    return (
      m.ret2m !== null &&
      m.ret2m <= 30 &&
      m.position !== null &&
      m.position < 50 &&
      m.close !== null &&
      m.ma20 !== null &&
      m.close >= m.ma20 &&
      m.slopeQ !== null &&
      m.slopeQ > 0
    );
  }

  // ---------------------------------------------------------------- 回測

  protected readonly horizons = [5, 10, 20];
  protected readonly horizon = signal(10);
  protected readonly backtest = signal<ScreenBacktest | null>(null);
  protected readonly backtestLoading = signal(false);
  protected readonly backtestError = signal<string | null>(null);

  /** 前 3 名平均比當天全部平均多賺多少（%），20 日移動平均 */
  protected readonly excessSeries = computed<{ dates: string[]; series: ComboSeries[] }>(() => {
    const b = this.backtest();
    if (!b) return { dates: [], series: [] };
    const rolling = (pick: (d: ScreenBacktest['daily'][number]) => number | null) =>
      b.daily.map((_, i) => {
        if (i < ROLLING - 1) return null;
        const win = b.daily.slice(i - ROLLING + 1, i + 1);
        const vals = win
          .map((d) => {
            const p = pick(d);
            return p === null || d.baseline === null ? null : p - d.baseline;
          })
          .filter((v): v is number => v !== null);
        return vals.length ? vals.reduce((a, c) => a + c, 0) / vals.length : null;
      });
    const pct = (v: number) => `${v > 0 ? '+' : ''}${v.toFixed(2)}%`;
    return {
      dates: b.daily.map((d) => d.date),
      series: [
        {
          name: 'A 前 3 名',
          color: MA_COLORS[0],
          values: rolling((d) => d.a3),
          scale: 'left',
          format: pct,
        },
        {
          name: 'B 前 3 名',
          color: MA_COLORS[1],
          values: rolling((d) => d.b3),
          scale: 'left',
          format: pct,
        },
        {
          name: 'D 前 3 名',
          color: MA_COLORS[2],
          values: rolling((d) => d.d3),
          scale: 'left',
          format: pct,
        },
        {
          name: 'E 前 3 名',
          color: '#4fc3c9',
          values: rolling((d) => d.e3 ?? null),
          scale: 'left',
          format: pct,
        },
        {
          name: 'F 前 3 名',
          color: '#e07ab8',
          values: rolling((d) => d.f3 ?? null),
          scale: 'left',
          format: pct,
        },
      ],
    };
  });

  protected setHorizon(h: number): void {
    this.horizon.set(h);
    this.loadBacktest();
  }

  protected setView(v: View): void {
    this.view.set(v);
    if (v === 'backtest' && !this.backtest() && !this.backtestLoading()) this.loadBacktest();
  }

  ngOnInit(): void {
    this.api
      .screenToday()
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (t) => this.today.set(t),
        error: () => this.todayError.set('讀取失敗，請稍後再試'),
      });
  }

  private loadBacktest(): void {
    this.backtestLoading.set(true);
    this.backtestError.set(null);
    this.api
      .screenBacktest(this.horizon())
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (b) => {
          this.backtest.set(b);
          this.backtestLoading.set(false);
        },
        error: () => {
          this.backtestError.set('回測失敗，請稍後再試');
          this.backtestLoading.set(false);
        },
      });
  }
}
