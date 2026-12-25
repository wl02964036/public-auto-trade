import { Component, DestroyRef, computed, inject, signal } from '@angular/core';

import {
  Investor,
  cumulative,
  estimatedCost,
  ratioChange,
  sblChange,
  shortMarginRatio,
  streak,
} from '../../core/market/chips';
import { loadInto, loadable } from '../../core/market/loadable';
import {
  DailyBar,
  InstitutionalDay,
  ShareholdingDay,
  ShortBalanceDay,
  StockInfo,
  StockMarginDay,
} from '../../core/market/market.model';
import {
  CHIP_HISTORY_DAYS,
  MarketDataService,
  MarketSource,
  PRICE_HISTORY_DAYS,
  SHAREHOLDING_HISTORY_DAYS,
  taipeiDate,
} from '../../core/market/market-data.service';
import * as f from '../../core/market/format';
import { MA_COLORS } from '../../shared/charts/chart-theme';
import { ComboChart, ComboSeries } from '../../shared/charts/combo-chart';
import { StockTabs } from '../../shared/stock-picker/stock-tabs';
import { StockPicker, StockSelection } from '../../shared/stock-picker/stock-picker';

/** 股價參考線的顏色（灰色虛線，不搶主角） */
const PRICE_COLOR = '#8c97ab';
const INVESTORS: { key: Investor; label: string; color: string }[] = [
  { key: 'foreign', label: '外資', color: MA_COLORS[0] },
  { key: 'trust', label: '投信', color: MA_COLORS[1] },
  { key: 'dealer', label: '自營商', color: MA_COLORS[2] },
];

const lotsFmt = (v: number) => `${Math.round(v).toLocaleString('zh-TW')} 張`;
const priceFmt = (v: number) => v.toLocaleString('zh-TW', { maximumFractionDigits: 2 });
const pctFmt = (v: number) => `${v.toFixed(2)}%`;

/**
 * 籌碼：法人累計買賣超（20／60／120 日）、連買連賣、法人估算成本、外資持股比例、融資融券與券資比、借券賣出餘額。
 * 法人與融資融券的期間跟「個股總覽」相同，切換分頁會共用快取。
 */
@Component({
  selector: 'app-market-chips',
  imports: [ComboChart, StockPicker, StockTabs],
  templateUrl: './market-chips.html',
  styleUrl: './market-page.scss',
})
export class MarketChips {
  private readonly market = inject(MarketDataService);
  private readonly destroyRef = inject(DestroyRef);
  protected readonly f = f;
  protected readonly investors = INVESTORS;

  protected readonly stockId = signal<string | null>(null);
  protected readonly source = signal<MarketSource>(this.market.defaultSource());
  protected readonly info = loadable<StockInfo | null>();
  protected readonly bars = loadable<DailyBar[]>();
  protected readonly institutional = loadable<InstitutionalDay[]>();
  protected readonly margin = loadable<StockMarginDay[]>();
  protected readonly shareholding = loadable<ShareholdingDay[]>();
  protected readonly shortBalance = loadable<ShortBalanceDay[]>();

  protected readonly windows = [20, 60, 120];
  protected readonly window = signal(20);

  private readonly closeByDate = computed(
    () => new Map((this.bars().data ?? []).map((b) => [b.date, b.close])),
  );
  private closeOn(dates: string[]): (number | null)[] {
    const m = this.closeByDate();
    return dates.map((d) => m.get(d) ?? null);
  }

  // ---------------------------------------------------------------- 法人

  private readonly instList = computed(() => this.institutional().data ?? []);
  protected readonly cum = computed(() => cumulative(this.instList(), this.window()));
  /** 實際有幾天（資料不足 120 天時顯示真實天數） */
  protected readonly cumDays = computed(() => this.cum().dates.length);

  protected readonly cumSeries = computed<ComboSeries[]>(() => {
    const c = this.cum();
    return [
      ...INVESTORS.map((i) => ({
        name: i.label,
        color: i.color,
        values: c[i.key],
        scale: 'left' as const,
        format: lotsFmt,
      })),
      {
        name: '股價',
        color: PRICE_COLOR,
        values: this.closeOn(c.dates),
        scale: 'right' as const,
        dashed: true,
        format: priceFmt,
      },
    ];
  });

  protected readonly flow = computed(() => {
    const list = this.instList();
    const c = this.cum();
    const last = c.dates.length - 1;
    const lastClose = (this.bars().data ?? []).at(-1)?.close ?? null;
    return INVESTORS.map((i) => {
      const cost = estimatedCost(list, this.bars().data ?? [], i.key, this.window());
      return {
        ...i,
        sum: last >= 0 ? c[i.key][last] : null,
        streak: streak(list, i.key),
        cost,
        costDist: cost && lastClose ? ((lastClose - cost.cost) / cost.cost) * 100 : null,
      };
    });
  });

  // ---------------------------------------------------------------- 外資持股

  private readonly holdList = computed(() => this.shareholding().data ?? []);
  protected readonly holdSeries = computed<ComboSeries[]>(() => {
    const list = this.holdList();
    const dates = list.map((d) => d.date);
    return [
      {
        name: '外資持股比例',
        color: MA_COLORS[0],
        values: list.map((d) => d.foreignRatio),
        scale: 'left',
        format: pctFmt,
      },
      {
        name: '股價',
        color: PRICE_COLOR,
        values: this.closeOn(dates),
        scale: 'right',
        dashed: true,
        format: priceFmt,
      },
    ];
  });
  protected readonly holdDates = computed(() => this.holdList().map((d) => d.date));
  protected readonly holdSummary = computed(() => {
    const list = this.holdList();
    const last = list.at(-1);
    if (!last) return null;
    return {
      last,
      d5: ratioChange(list, 5),
      d20: ratioChange(list, 20),
      d60: ratioChange(list, 60),
      room:
        last.upperLimitRatio === null
          ? null
          : Math.max(0, last.upperLimitRatio - last.foreignRatio),
    };
  });

  // ---------------------------------------------------------------- 融資融券

  private readonly marginList = computed(() => this.margin().data ?? []);
  protected readonly marginDates = computed(() => this.marginList().map((d) => d.date));
  protected readonly marginSeries = computed<ComboSeries[]>(() => {
    const list = this.marginList();
    return [
      {
        name: '融資餘額',
        color: MA_COLORS[0],
        values: list.map((d) => d.marginBalance),
        scale: 'left',
        format: (v) => `${Math.round(v).toLocaleString('zh-TW')} 張`,
      },
      {
        name: '融券餘額',
        color: MA_COLORS[1],
        values: list.map((d) => d.shortBalance),
        scale: 'right',
        format: (v) => `${Math.round(v).toLocaleString('zh-TW')} 張`,
      },
    ];
  });
  protected readonly marginSummary = computed(() => {
    const list = this.marginList();
    const last = list.at(-1);
    if (!last) return null;
    const back = (n: number) => (list.length > n ? list[list.length - 1 - n] : null);
    const b20 = back(20);
    return {
      last,
      ratio: shortMarginRatio(last),
      margin20: b20 ? last.marginBalance - b20.marginBalance : null,
      short20: b20 ? last.shortBalance - b20.shortBalance : null,
    };
  });

  // ---------------------------------------------------------------- 借券賣出

  /** 借券賣出餘額圖只畫最近一年，跟外資持股同期間 */
  private readonly sblList = computed(() => this.shortBalance().data ?? []);
  protected readonly sblDates = computed(() => this.sblList().map((d) => d.date));
  protected readonly sblSeries = computed<ComboSeries[]>(() => {
    const list = this.sblList();
    return [
      {
        name: '借券賣出餘額',
        color: MA_COLORS[2],
        values: list.map((d) => d.sblBalance / 1000),
        scale: 'left',
        format: lotsFmt,
      },
      {
        name: '股價',
        color: PRICE_COLOR,
        values: this.closeOn(list.map((d) => d.date)),
        scale: 'right',
        dashed: true,
        format: priceFmt,
      },
    ];
  });
  protected readonly sblSummary = computed(() => {
    const list = this.sblList();
    const last = list.at(-1);
    if (!last) return null;
    const issued = this.holdList().at(-1)?.sharesIssued ?? null;
    const shortTotal = last.sblBalance + last.marginShortBalance;
    return {
      last,
      d5: sblChange(list, 5),
      d20: sblChange(list, 20),
      d60: sblChange(list, 60),
      /** 借券賣出占發行股數（%） */
      ofIssued: issued ? (last.sblBalance / issued) * 100 : null,
      /** 空方部位裡借券賣出占幾 %（其餘是融券） */
      sblShare: shortTotal > 0 ? (last.sblBalance / shortTotal) * 100 : null,
      shortTotal,
    };
  });

  protected onSelect(sel: StockSelection): void {
    this.stockId.set(sel.id);
    this.source.set(sel.source);
    const today = taipeiDate();
    const src: MarketSource = sel.source;
    loadInto(this.info, this.market.info(sel.id, src), this.destroyRef);
    loadInto(
      this.bars,
      this.market.bars(sel.id, taipeiDate(PRICE_HISTORY_DAYS), today, src),
      this.destroyRef,
    );
    loadInto(
      this.institutional,
      this.market.stockInstitutional(sel.id, taipeiDate(CHIP_HISTORY_DAYS), today, src),
      this.destroyRef,
    );
    loadInto(
      this.margin,
      this.market.stockMargin(sel.id, taipeiDate(CHIP_HISTORY_DAYS), today, src),
      this.destroyRef,
    );
    loadInto(
      this.shareholding,
      this.market.shareholding(sel.id, taipeiDate(SHAREHOLDING_HISTORY_DAYS), today, src),
      this.destroyRef,
    );
    loadInto(
      this.shortBalance,
      this.market.shortBalance(sel.id, taipeiDate(SHAREHOLDING_HISTORY_DAYS), today, src),
      this.destroyRef,
    );
  }
}
