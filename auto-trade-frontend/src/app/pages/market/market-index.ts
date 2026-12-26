import { HttpClient } from '@angular/common/http';
import { Component, DestroyRef, OnInit, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';

import { environment } from '../../../environments/environment';
import { AuthService } from '../../core/auth/auth.service';
import { InstitutionalDay, MarketMarginDay } from '../../core/market/market.model';
import { MarketDataService, taipeiDate } from '../../core/market/market-data.service';
import { BarInterval, aggregateBars } from '../../core/market/aggregate';
import { loadInto, loadable } from '../../core/market/loadable';
import * as f from '../../core/market/format';
import { PriceChart } from '../../shared/charts/price-chart';
import { SeriesChart, SeriesPoint } from '../../shared/charts/series-chart';
import { DailyBar } from '../../core/market/market.model';

type IndexId = 'TAIEX' | 'TPEx';

interface SentimentDay {
  date: string;
  /** 小台散戶多空比 %，正數 = 偏多 */
  retail: number | null;
  pcOi: number | null;
  pcVolume: number | null;
  foreignNetOi: number | null;
}

/**
 * 大盤：加權／櫃買指數 K 線、三大法人整體買賣超、融資融券。
 * 管理員讀資料庫；會員用自己的 FinMind token 直接查（每次開啟約 3 次請求，10 分鐘內重看不再查）。
 */
@Component({
  selector: 'app-market-index',
  imports: [PriceChart, SeriesChart, RouterLink],
  templateUrl: './market-index.html',
  styleUrl: './market-page.scss',
})
export class MarketIndex implements OnInit {
  private readonly market = inject(MarketDataService);
  private readonly destroyRef = inject(DestroyRef);
  private readonly http = inject(HttpClient);
  private readonly auth = inject(AuthService);
  protected readonly f = f;

  protected readonly source = this.market.defaultSource();
  protected readonly needsToken = this.source === 'finmind' && !this.market.canUseFinmind();
  protected readonly indexId = signal<IndexId>('TAIEX');
  protected readonly bars = loadable<DailyBar[]>();
  protected readonly institutional = loadable<InstitutionalDay[]>();
  protected readonly margin = loadable<MarketMarginDay[]>();

  protected readonly intervals: { value: BarInterval; label: string }[] = [
    { value: 'day', label: '日K' },
    { value: 'week', label: '週K' },
    { value: 'month', label: '月K' },
  ];
  protected readonly interval = signal<BarInterval>('day');
  protected readonly chartBars = computed(() =>
    aggregateBars(this.bars().data ?? [], this.interval()),
  );
  /** 預設顯示：日 K 約半年、週 K 約兩年、月 K 全部 */
  protected readonly visibleBars = computed(() =>
    this.interval() === 'day' ? 130 : this.interval() === 'week' ? 104 : 60,
  );

  protected readonly latest = computed(() => {
    const b = this.bars().data;
    if (!b?.length) return null;
    const last = b[b.length - 1];
    const prev = b.length > 1 ? b[b.length - 2].close : null;
    return {
      bar: last,
      change: prev === null ? null : last.close - prev,
      pct: prev ? ((last.close - prev) / prev) * 100 : null,
    };
  });

  protected readonly instTotals = computed<SeriesPoint[]>(() =>
    (this.institutional().data ?? []).map((d) => ({ date: d.date, value: d.total })),
  );
  protected readonly instRecent = computed(() =>
    [...(this.institutional().data ?? [])].slice(-10).reverse(),
  );

  protected readonly marginMoney = computed<SeriesPoint[]>(() =>
    (this.margin().data ?? []).flatMap((d) =>
      d.marginMoney === null ? [] : [{ date: d.date, value: d.marginMoney }],
    ),
  );
  protected readonly marginRecent = computed(() => {
    const list = this.margin().data ?? [];
    return list
      .map((d, i) => ({
        ...d,
        moneyChange:
          i > 0 && d.marginMoney !== null && list[i - 1].marginMoney !== null
            ? d.marginMoney - list[i - 1].marginMoney!
            : null,
        shortChange:
          i > 0 && d.shortBalance !== null && list[i - 1].shortBalance !== null
            ? d.shortBalance - list[i - 1].shortBalance!
            : null,
      }))
      .slice(-10)
      .reverse();
  });

  /** 右側「盤後摘要」：最新一天與近 20 個交易日累計 */
  protected readonly summary = computed(() => {
    const inst = this.institutional().data ?? [];
    const margin = this.margin().data ?? [];
    const lastInst = inst.length ? inst[inst.length - 1] : null;
    const last20 = inst.slice(-20);
    const sum = (k: 'foreign' | 'trust' | 'dealer' | 'total') =>
      last20.reduce((acc, d) => acc + d[k], 0);
    const m = this.marginRecent()[0] ?? null;
    const money = margin.map((d) => d.marginMoney).filter((v): v is number => v !== null);
    return {
      inst: lastInst,
      inst20: last20.length
        ? { days: last20.length, foreign: sum('foreign'), trust: sum('trust'), total: sum('total') }
        : null,
      margin: m,
      money20: money.length > 20 ? money[money.length - 1] - money[money.length - 21] : null,
    };
  });

  /** 市場情緒：只有管理員（後端 /api/admin/sentiment） */
  private readonly sentimentDays = signal<SentimentDay[]>([]);
  protected readonly sentiment = computed(() => {
    const days = this.sentimentDays();
    if (!days.length) return null;
    const points = (k: 'retail' | 'pcOi'): SeriesPoint[] =>
      days.flatMap((d) => (d[k] === null ? [] : [{ date: d.date, value: d[k]! }]));
    return { retail: points('retail'), pcOi: points('pcOi'), recent: days.slice(-10).reverse() };
  });
  protected readonly pctFormat = (v: number) => `${v.toFixed(1)}%`;

  protected readonly yiFormat = (v: number) => f.yi(v);

  ngOnInit(): void {
    if (this.auth.isAdmin()) {
      this.http
        .get<SentimentDay[]>(`${environment.apiBaseUrl}/api/admin/sentiment`)
        .pipe(takeUntilDestroyed(this.destroyRef))
        .subscribe({ next: (d) => this.sentimentDays.set(d), error: () => undefined });
    }
    if (this.needsToken) return;
    this.loadIndex();
    loadInto(
      this.institutional,
      this.market.marketInstitutional(taipeiDate(90), taipeiDate()),
      this.destroyRef,
    );
    loadInto(this.margin, this.market.marketMargin(taipeiDate(370), taipeiDate()), this.destroyRef);
  }

  protected select(id: IndexId): void {
    if (this.indexId() === id) return;
    this.indexId.set(id);
    this.loadIndex();
  }

  private loadIndex(): void {
    // 多抓幾個月，讓 MA60 從畫面第一天就有值
    loadInto(
      this.bars,
      this.market.bars(this.indexId(), taipeiDate(3 * 365 + 60), taipeiDate()),
      this.destroyRef,
    );
  }
}
