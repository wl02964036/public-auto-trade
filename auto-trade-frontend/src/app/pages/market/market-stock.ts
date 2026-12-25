import { Component, DestroyRef, computed, inject, signal } from '@angular/core';

import { percentile } from '../../core/market/indicators';
import {
  DailyBar,
  InstitutionalDay,
  MonthRevenue,
  StockInfo,
  StockMarginDay,
  ValuationDay,
} from '../../core/market/market.model';
import {
  MarketDataService,
  MarketSource,
  CHIP_HISTORY_DAYS,
  PRICE_HISTORY_DAYS,
  REVENUE_HISTORY_DAYS,
  VALUATION_HISTORY_DAYS,
  taipeiDate,
} from '../../core/market/market-data.service';
import { BarInterval, aggregateBars } from '../../core/market/aggregate';
import { loadInto, loadable } from '../../core/market/loadable';
import * as f from '../../core/market/format';
import { PriceChart } from '../../shared/charts/price-chart';
import { StockTabs } from '../../shared/stock-picker/stock-tabs';
import { StockPicker, StockSelection } from '../../shared/stock-picker/stock-picker';

/**
 * 個股總覽：K 線與均線、三大法人、融資融券、估值、月營收。
 * 選股與資料來源判斷在 StockPicker。
 */
@Component({
  selector: 'app-market-stock',
  imports: [PriceChart, StockPicker, StockTabs],
  templateUrl: './market-stock.html',
  styleUrl: './market-page.scss',
})
export class MarketStock {
  private readonly market = inject(MarketDataService);
  private readonly destroyRef = inject(DestroyRef);
  protected readonly f = f;

  protected readonly stockId = signal<string | null>(null);
  protected readonly source = signal<MarketSource>(this.market.defaultSource());

  protected readonly info = loadable<StockInfo | null>();
  protected readonly bars = loadable<DailyBar[]>();
  protected readonly institutional = loadable<InstitutionalDay[]>();
  protected readonly margin = loadable<StockMarginDay[]>();
  protected readonly valuation = loadable<ValuationDay[]>();
  protected readonly revenue = loadable<MonthRevenue[]>();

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

  protected readonly instRecent = computed(() =>
    [...(this.institutional().data ?? [])].slice(-10).reverse(),
  );
  /** 近 20 個交易日累計買賣超（股） */
  protected readonly inst20 = computed(() => {
    const list = (this.institutional().data ?? []).slice(-20);
    return list.reduce(
      (acc, d) => ({
        foreign: acc.foreign + d.foreign,
        trust: acc.trust + d.trust,
        dealer: acc.dealer + d.dealer,
        total: acc.total + d.total,
      }),
      { foreign: 0, trust: 0, dealer: 0, total: 0 },
    );
  });

  protected readonly marginRecent = computed(() =>
    [...(this.margin().data ?? [])].slice(-8).reverse(),
  );

  protected readonly valuationNow = computed(() => {
    const list = this.valuation().data ?? [];
    if (!list.length) return null;
    const last = list[list.length - 1];
    const pers = list.map((v) => v.per).filter((v): v is number => v !== null);
    const pbrs = list.map((v) => v.pbr).filter((v): v is number => v !== null);
    return {
      ...last,
      perPct: last.per === null ? null : percentile(pers, last.per),
      pbrPct: last.pbr === null ? null : percentile(pbrs, last.pbr),
      years: Math.max(1, Math.round(list.length / 245)),
    };
  });

  protected readonly revenueRecent = computed(() =>
    [...(this.revenue().data ?? [])].slice(-12).reverse(),
  );

  protected onSelect(sel: StockSelection): void {
    this.stockId.set(sel.id);
    this.loadAll(sel.id, sel.source);
  }

  private loadAll(id: string, source: MarketSource): void {
    this.source.set(source);
    const today = taipeiDate();
    loadInto(this.info, this.market.info(id, source), this.destroyRef);
    loadInto(
      this.bars,
      this.market.bars(id, taipeiDate(PRICE_HISTORY_DAYS), today, source),
      this.destroyRef,
    );
    loadInto(
      this.institutional,
      this.market.stockInstitutional(id, taipeiDate(CHIP_HISTORY_DAYS), today, source),
      this.destroyRef,
    );
    loadInto(
      this.margin,
      this.market.stockMargin(id, taipeiDate(CHIP_HISTORY_DAYS), today, source),
      this.destroyRef,
    );
    loadInto(
      this.valuation,
      this.market.valuation(id, taipeiDate(VALUATION_HISTORY_DAYS), today, source),
      this.destroyRef,
    );
    loadInto(
      this.revenue,
      this.market.revenue(id, taipeiDate(REVENUE_HISTORY_DAYS), today, source),
      this.destroyRef,
    );
  }
}
