import { Component, DestroyRef, computed, inject, signal } from '@angular/core';
import { LogicalRange } from 'lightweight-charts';

import { BarInterval, aggregateBars } from '../../core/market/aggregate';
import { kd, macd } from '../../core/market/indicators';
import { loadInto, loadable } from '../../core/market/loadable';
import { DailyBar, StockInfo } from '../../core/market/market.model';
import {
  MarketDataService,
  MarketSource,
  PRICE_HISTORY_DAYS,
  taipeiDate,
} from '../../core/market/market-data.service';
import { crosses, forwardStats, keyLevels, trendCheck } from '../../core/market/technical';
import * as f from '../../core/market/format';
import { MA_COLORS } from '../../shared/charts/chart-theme';
import { IndicatorChart } from '../../shared/charts/indicator-chart';
import { PriceChart } from '../../shared/charts/price-chart';
import { StockTabs } from '../../shared/stock-picker/stock-tabs';
import { StockPicker, StockSelection } from '../../shared/stock-picker/stock-picker';

/** 近期訊號列表看最近幾個交易日 */
const SIGNAL_DAYS = 60;

interface SignalRow {
  date: string;
  close: number;
  name: string;
  dir: 'golden' | 'death';
  note: string;
}

/**
 * 技術分析：K 線 + KD + MACD（同步捲動）、8 項趨勢檢核、關鍵價位與 ATR、10 日歷史區間、近期交叉訊號。
 * 只用日 K 一個資料集（會員只花 1 次 FinMind 查詢），其他全部在瀏覽器算。
 */
@Component({
  selector: 'app-market-technical',
  imports: [IndicatorChart, PriceChart, StockPicker, StockTabs],
  templateUrl: './market-technical.html',
  styleUrl: './market-page.scss',
})
export class MarketTechnical {
  private readonly market = inject(MarketDataService);
  private readonly destroyRef = inject(DestroyRef);
  protected readonly f = f;

  protected readonly stockId = signal<string | null>(null);
  protected readonly source = signal<MarketSource>(this.market.defaultSource());
  protected readonly info = loadable<StockInfo | null>();
  protected readonly bars = loadable<DailyBar[]>();

  protected readonly intervals: { value: BarInterval; label: string }[] = [
    { value: 'day', label: '日K' },
    { value: 'week', label: '週K' },
    { value: 'month', label: '月K' },
  ];
  protected readonly interval = signal<BarInterval>('day');
  protected readonly visibleBars = computed(() =>
    this.interval() === 'day' ? 130 : this.interval() === 'week' ? 104 : 60,
  );

  /** 主圖可見範圍與滑鼠位置，傳給 KD、MACD 副圖對齊 */
  protected readonly range = signal<LogicalRange | null>(null);
  protected readonly hover = signal<number | null>(null);

  protected readonly daily = computed(() => this.bars().data ?? []);
  protected readonly chartBars = computed(() => aggregateBars(this.daily(), this.interval()));
  protected readonly dates = computed(() => this.chartBars().map((b) => b.date));

  // ---------------------------------------------------------------- 副圖

  protected readonly kdLines = computed(() => {
    const k = kd(this.chartBars());
    return [
      { name: 'K', color: MA_COLORS[0], values: k.map((p) => p.k) },
      { name: 'D', color: MA_COLORS[1], values: k.map((p) => p.d) },
    ];
  });
  /** KD 交叉很頻繁，圖上只標有意義的：低檔（K < 20）黃金交叉、高檔（K > 80）死亡交叉 */
  protected readonly kdMarks = computed(() => {
    const [k, d] = this.kdLines();
    return crosses(k.values, d.values).filter((c) => {
      const v = k.values[c.index]!;
      return c.dir === 'golden' ? v < 20 : v > 80;
    });
  });

  private readonly macdPoints = computed(() => macd(this.chartBars().map((b) => b.close)));
  protected readonly macdLines = computed(() => [
    { name: 'DIF', color: MA_COLORS[0], values: this.macdPoints().map((p) => p.dif) },
    { name: 'MACD', color: MA_COLORS[1], values: this.macdPoints().map((p) => p.macd) },
  ]);
  protected readonly macdHist = computed(() => ({
    name: 'OSC',
    values: this.macdPoints().map((p) => p.osc),
  }));
  protected readonly macdMarks = computed(() => {
    const [dif, sig] = this.macdLines();
    return crosses(dif.values, sig.values);
  });

  // ---------------------------------------------------------------- 判讀（一律用日 K）

  protected readonly latest = computed(() => {
    const b = this.daily();
    if (!b.length) return null;
    const last = b[b.length - 1];
    const prev = b.length > 1 ? b[b.length - 2].close : null;
    return {
      bar: last,
      change: prev === null ? null : last.close - prev,
      pct: prev ? ((last.close - prev) / prev) * 100 : null,
    };
  });

  protected readonly check = computed(() =>
    this.daily().length ? trendCheck(this.daily()) : null,
  );

  protected readonly levels = computed(() => {
    const k = keyLevels(this.daily());
    if (!k) return null;
    // 把「目前收盤」插進價位階梯裡，上面是壓力、下面是支撐
    const above = k.levels.filter((l) => l.price > k.close);
    const below = k.levels.filter((l) => l.price <= k.close);
    return {
      ...k,
      above,
      below,
      stop: k.atr === null ? null : k.close - 2 * k.atr,
    };
  });

  protected readonly forward = computed(() => {
    const closes = this.daily().map((b) => b.close);
    const s = forwardStats(closes, 10);
    const last = closes[closes.length - 1];
    if (!s || !last) return null;
    const price = (pct: number) => last * (1 + pct / 100);
    const rows = [
      { label: '較差的 10%', pct: s.p10 },
      { label: '偏弱的 25%', pct: s.p25 },
      { label: '中位數', pct: s.p50 },
      { label: '偏強的 25%', pct: s.p75 },
      { label: '較好的 10%', pct: s.p90 },
    ].map((r) => ({ ...r, price: price(r.pct) }));
    // 區間條：以 p10～p90 為全寬，0% 的位置標出來
    const lo = Math.min(s.p10, 0);
    const hi = Math.max(s.p90, 0);
    const pos = (v: number) => ((v - lo) / (hi - lo || 1)) * 100;
    return {
      ...s,
      rows,
      years: Math.max(1, Math.round(s.samples / 245)),
      bar: {
        outerLeft: pos(s.p10),
        outerWidth: pos(s.p90) - pos(s.p10),
        innerLeft: pos(s.p25),
        innerWidth: pos(s.p75) - pos(s.p25),
        mid: pos(s.p50),
        zero: pos(0),
      },
    };
  });

  /** 近 60 個交易日的 KD、MACD 交叉（日 K），新的在上面 */
  protected readonly signals = computed<SignalRow[]>(() => {
    const bars = this.daily();
    if (bars.length < 35) return [];
    const k = kd(bars);
    const m = macd(bars.map((b) => b.close));
    const from = bars.length - SIGNAL_DAYS;
    const rows: SignalRow[] = [];
    for (const c of crosses(
      k.map((p) => p.k),
      k.map((p) => p.d),
    )) {
      if (c.index < from) continue;
      const kv = k[c.index].k!;
      rows.push({
        date: bars[c.index].date,
        close: bars[c.index].close,
        name: 'KD',
        dir: c.dir,
        note:
          c.dir === 'golden' && kv < 20
            ? '低檔（K < 20）黃金交叉'
            : c.dir === 'death' && kv > 80
              ? '高檔（K > 80）死亡交叉'
              : `K ${kv.toFixed(0)}`,
      });
    }
    for (const c of crosses(
      m.map((p) => p.dif),
      m.map((p) => p.macd),
    )) {
      if (c.index < from) continue;
      const dif = m[c.index].dif!;
      rows.push({
        date: bars[c.index].date,
        close: bars[c.index].close,
        name: 'MACD',
        dir: c.dir,
        note: dif >= 0 ? '0 軸之上' : '0 軸之下',
      });
    }
    return rows.sort((a, b) => b.date.localeCompare(a.date));
  });

  /** 近期訊號預設只列最近幾筆，避免表格比旁邊的卡片長很多 */
  protected readonly signalLimit = 10;
  protected readonly showAllSignals = signal(false);
  protected readonly signalsShown = computed(() =>
    this.showAllSignals() ? this.signals() : this.signals().slice(0, this.signalLimit),
  );

  protected onSelect(sel: StockSelection): void {
    this.showAllSignals.set(false);
    this.stockId.set(sel.id);
    this.source.set(sel.source);
    this.range.set(null);
    this.hover.set(null);
    loadInto(this.info, this.market.info(sel.id, sel.source), this.destroyRef);
    loadInto(
      this.bars,
      this.market.bars(sel.id, taipeiDate(PRICE_HISTORY_DAYS), taipeiDate(), sel.source),
      this.destroyRef,
    );
  }

  protected setInterval(v: BarInterval): void {
    this.range.set(null);
    this.hover.set(null);
    this.interval.set(v);
  }
}
