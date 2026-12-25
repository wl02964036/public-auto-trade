import { Component, DestroyRef, computed, inject, signal } from '@angular/core';

import {
  ValuationField,
  avgYoy,
  bandZone,
  revenueRows,
  valuationBands,
} from '../../core/market/fundamental';
import { percentile } from '../../core/market/indicators';
import { loadInto, loadable } from '../../core/market/loadable';
import { DailyBar, MonthRevenue, StockInfo, ValuationDay } from '../../core/market/market.model';
import {
  MarketDataService,
  MarketSource,
  PRICE_HISTORY_DAYS,
  REVENUE_HISTORY_DAYS,
  VALUATION_HISTORY_DAYS,
  taipeiDate,
} from '../../core/market/market-data.service';
import * as f from '../../core/market/format';
import { BandChart } from '../../shared/charts/band-chart';
import { RevenueChart } from '../../shared/charts/revenue-chart';
import { StockTabs } from '../../shared/stock-picker/stock-tabs';
import { StockPicker, StockSelection } from '../../shared/stock-picker/stock-picker';

/** 月營收圖顯示幾個月 */
const CHART_MONTHS = 60;
/** 明細表顯示幾個月 */
const TABLE_MONTHS = 12;

/**
 * 基本面：本益比／股價淨值比河流圖、估值摘要、月營收（圖、成長摘要、明細）。
 * 用到日 K、本益比、月營收三個資料集，跟「個股總覽」同一個期間，切換分頁會共用快取。
 */
@Component({
  selector: 'app-market-fundamental',
  imports: [BandChart, RevenueChart, StockPicker, StockTabs],
  templateUrl: './market-fundamental.html',
  styleUrl: './market-page.scss',
})
export class MarketFundamental {
  private readonly market = inject(MarketDataService);
  private readonly destroyRef = inject(DestroyRef);
  protected readonly f = f;

  protected readonly stockId = signal<string | null>(null);
  protected readonly source = signal<MarketSource>(this.market.defaultSource());
  protected readonly info = loadable<StockInfo | null>();
  protected readonly bars = loadable<DailyBar[]>();
  protected readonly valuation = loadable<ValuationDay[]>();
  protected readonly revenue = loadable<MonthRevenue[]>();

  protected readonly fields: { value: ValuationField; label: string }[] = [
    { value: 'per', label: '本益比' },
    { value: 'pbr', label: '股價淨值比' },
  ];
  protected readonly field = signal<ValuationField>('per');
  /** 河流圖高度：寬螢幕要跟右側欄一樣高，手機矮一點 */
  protected readonly riverHeight =
    typeof window !== 'undefined' && window.innerWidth < 720 ? 360 : 520;

  // ---------------------------------------------------------------- 河流圖

  protected readonly river = computed(() =>
    valuationBands(this.bars().data ?? [], this.valuation().data ?? [], this.field()),
  );
  protected readonly riverLabels = computed(
    () => this.river()?.multiples.map((m) => `${m.toFixed(1)} 倍`) ?? [],
  );

  // ---------------------------------------------------------------- 估值摘要

  protected readonly valuationSummary = computed(() => {
    const bars = this.bars().data ?? [];
    const vals = this.valuation().data ?? [];
    if (!vals.length) return null;
    const last = vals[vals.length - 1];
    const one = (field: ValuationField) => {
      const r = valuationBands(bars, vals, field);
      if (!r || r.current === null) return null;
      return {
        value: r.current,
        pct: r.currentPct,
        zone: bandZone(r.multiples, r.current),
        years: r.years,
      };
    };
    const yields = vals.map((v) => v.dividendYield).filter((v): v is number => v !== null && v > 0);
    return {
      date: last.date,
      per: one('per'),
      pbr: one('pbr'),
      dividendYield: last.dividendYield,
      // 殖利率越高越便宜，位置的意義跟本益比相反
      yieldPct:
        last.dividendYield && yields.length >= 60 ? percentile(yields, last.dividendYield) : null,
    };
  });

  // ---------------------------------------------------------------- 月營收

  private readonly revRows = computed(() => revenueRows(this.revenue().data ?? []));
  protected readonly revChart = computed(() => this.revRows().slice(-CHART_MONTHS));
  protected readonly revTable = computed(() => [...this.revRows()].slice(-TABLE_MONTHS).reverse());

  protected readonly revSummary = computed(() => {
    const rows = this.revRows();
    if (!rows.length) return null;
    const last = rows[rows.length - 1];
    const yoy3 = avgYoy(rows, 3);
    const yoy12 = avgYoy(rows, 12);
    let trend: string | null = null;
    if (yoy3 !== null && yoy12 !== null) {
      const diff = yoy3 - yoy12;
      trend =
        Math.abs(diff) < 3 ? '跟過去一年差不多' : diff > 0 ? '比過去一年加速' : '比過去一年放緩';
    }
    return {
      label: `${last.year}-${String(last.month).padStart(2, '0')}`,
      last,
      yoy3,
      yoy12,
      trend,
      highs12: rows.slice(-12).filter((r) => r.high36).length,
    };
  });

  protected onSelect(sel: StockSelection): void {
    this.stockId.set(sel.id);
    this.source.set(sel.source);
    const today = taipeiDate();
    loadInto(this.info, this.market.info(sel.id, sel.source), this.destroyRef);
    loadInto(
      this.bars,
      this.market.bars(sel.id, taipeiDate(PRICE_HISTORY_DAYS), today, sel.source),
      this.destroyRef,
    );
    loadInto(
      this.valuation,
      this.market.valuation(sel.id, taipeiDate(VALUATION_HISTORY_DAYS), today, sel.source),
      this.destroyRef,
    );
    loadInto(
      this.revenue,
      this.market.revenue(sel.id, taipeiDate(REVENUE_HISTORY_DAYS), today, sel.source),
      this.destroyRef,
    );
  }

  protected month(m: number): string {
    return String(m).padStart(2, '0');
  }
}
