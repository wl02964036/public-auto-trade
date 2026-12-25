import { Component, DestroyRef, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';

import { loadInto, loadable } from '../../core/market/loadable';
import { DailyBar, StockInfo } from '../../core/market/market.model';
import {
  MarketDataService,
  PRICE_HISTORY_DAYS,
  taipeiDate,
} from '../../core/market/market-data.service';
import {
  MIN_SAMPLES,
  SIGNALS,
  SignalRow,
  detectSignals,
  recentSignals,
  signalTable,
} from '../../core/market/signals';
import { keyLevels, trendCheck } from '../../core/market/technical';
import * as f from '../../core/market/format';
import { StockPicker, StockSelection } from '../../shared/stock-picker/stock-picker';

/** 「目前警示」看最近幾個交易日 */
const RECENT_DAYS = 5;
/** 時間軸看最近幾個交易日 */
const TIMELINE_DAYS = 60;
/** 勝率統計用最近幾個交易日（約 3 年） */
const LOOKBACK = 750;
/** 上漲機率比基準高（或低）幾個百分點以上，才算「有差別」 */
const EDGE_THRESHOLD = 5;

type Verdict = { text: string; kind: 'good' | 'bad' | 'flat' | 'few' };

/**
 * 警示：最近出現的訊號、每個訊號近 3 年的歷史勝率（跟「隨便哪天買」的基準比）、近 60 日訊號時間軸。
 * 只用日 K（跟技術分析頁同一份快取），全部在瀏覽器計算。
 */
@Component({
  selector: 'app-market-alerts',
  imports: [RouterLink, StockPicker],
  templateUrl: './market-alerts.html',
  styleUrl: './market-page.scss',
})
export class MarketAlerts {
  private readonly market = inject(MarketDataService);
  private readonly destroyRef = inject(DestroyRef);
  protected readonly f = f;
  protected readonly minSamples = MIN_SAMPLES;
  protected readonly recentDays = RECENT_DAYS;
  protected readonly edgeThreshold = EDGE_THRESHOLD;

  protected readonly stockId = signal<string | null>(null);
  protected readonly info = loadable<StockInfo | null>();
  protected readonly bars = loadable<DailyBar[]>();

  protected readonly horizons = [5, 10, 20];
  protected readonly horizon = signal(10);

  private readonly daily = computed(() => this.bars().data ?? []);
  private readonly hits = computed(() => detectSignals(this.daily()));

  // ---------------------------------------------------------------- 勝率表

  protected readonly table = computed(() => {
    const t = signalTable(this.daily(), this.hits(), this.horizon(), LOOKBACK);
    return {
      base: t.base,
      years: Math.max(1, Math.round(Math.min(this.daily().length, LOOKBACK) / 245)),
      rows: t.rows.map((r) => ({ ...r, verdict: verdict(r) })),
    };
  });

  // ---------------------------------------------------------------- 目前警示

  protected readonly recent = computed(() => recentSignals(this.daily(), this.hits(), RECENT_DAYS));

  /** 價格面的提醒：不是訊號，是「現在要注意的狀態」 */
  protected readonly notes = computed(() => {
    const bars = this.daily();
    if (bars.length < 60) return [];
    const out: { kind: 'bull' | 'bear' | 'info'; text: string }[] = [];
    const t = trendCheck(bars);
    out.push({
      kind: t.verdict === '偏多' ? 'bull' : t.verdict === '偏空' ? 'bear' : 'info',
      text: `趨勢檢核 ${t.passed} / ${t.total}（${t.verdict}）`,
    });
    const k = keyLevels(bars);
    const yearHigh = k?.levels.find((l) => l.label === '52 週最高');
    const yearLow = k?.levels.find((l) => l.label === '52 週最低');
    if (yearHigh && yearHigh.distPct <= 3) {
      out.push({ kind: 'info', text: `接近 52 週高點（差 ${yearHigh.distPct.toFixed(1)}%）` });
    }
    if (yearLow && yearLow.distPct >= -3) {
      out.push({
        kind: 'bear',
        text: `接近 52 週低點（差 ${Math.abs(yearLow.distPct).toFixed(1)}%）`,
      });
    }
    if (k?.atrPct && k.atrPct >= 4) {
      out.push({ kind: 'info', text: `波動大：一天平均震 ${k.atrPct.toFixed(1)}%（ATR）` });
    }
    let down = 0;
    for (let i = bars.length - 1; i > 0 && bars[i].close < bars[i - 1].close; i--) down++;
    let up = 0;
    for (let i = bars.length - 1; i > 0 && bars[i].close > bars[i - 1].close; i--) up++;
    if (down >= 4) out.push({ kind: 'bear', text: `連續下跌 ${down} 天` });
    if (up >= 4) out.push({ kind: 'bull', text: `連續上漲 ${up} 天` });
    return out;
  });

  // ---------------------------------------------------------------- 時間軸

  protected readonly timeline = computed(() => {
    const bars = this.daily();
    const from = Math.max(0, bars.length - TIMELINE_DAYS);
    const days = bars.slice(from);
    const hits = this.hits();
    return {
      days: days.map((b, i) => ({
        date: b.date,
        // 每 10 天標一次日期，最後一天也標
        label: i % 10 === 0 || i === days.length - 1 ? b.date.slice(5) : '',
      })),
      rows: SIGNALS.map((s) => {
        const set = new Set((hits[s.id] ?? []).filter((i) => i >= from).map((i) => i - from));
        return {
          ...s,
          cells: days.map((b, i) => (set.has(i) ? { date: b.date, close: b.close } : null)),
          count: set.size,
        };
      }),
    };
  });

  protected onSelect(sel: StockSelection): void {
    this.stockId.set(sel.id);
    loadInto(this.info, this.market.info(sel.id, sel.source), this.destroyRef);
    loadInto(
      this.bars,
      this.market.bars(sel.id, taipeiDate(PRICE_HISTORY_DAYS), taipeiDate(), sel.source),
      this.destroyRef,
    );
  }
}

/** 訊號跟基準比的白話判讀；看空訊號的「有效」是上漲機率比基準低 */
function verdict(r: SignalRow): Verdict {
  if (!r.stats || r.stats.n < MIN_SAMPLES) return { text: '樣本少', kind: 'few' };
  const e = r.edge ?? 0;
  const aligned = r.dir === 'bull' ? e : -e;
  if (aligned >= EDGE_THRESHOLD)
    return { text: r.dir === 'bull' ? '偏多有效' : '偏空有效', kind: 'good' };
  if (aligned <= -EDGE_THRESHOLD) return { text: '跟預期相反', kind: 'bad' };
  return { text: '跟基準差不多', kind: 'flat' };
}
