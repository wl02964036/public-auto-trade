/**
 * 技術分析的判讀（只用日 K 計算，前端算、不多呼叫 FinMind）。
 * 這裡的東西都是「描述現在的狀態」或「過去的統計」，不是預測。
 */
import { DailyBar } from './market.model';
import { kd, macd, sma } from './indicators';

// ------------------------------------------------------------------ ATR

/**
 * ATR（平均真實波幅，Wilder 平滑）：一天平均會震多少元。
 * 真實波幅 = max(高 − 低, |高 − 昨收|, |低 − 昨收|)，跳空也算進去。
 */
export function atr(bars: { high: number; low: number; close: number }[], period = 14) {
  const out: (number | null)[] = bars.map(() => null);
  if (bars.length <= period) return out;
  const tr = bars.map((b, i) =>
    i === 0
      ? b.high - b.low
      : Math.max(
          b.high - b.low,
          Math.abs(b.high - bars[i - 1].close),
          Math.abs(b.low - bars[i - 1].close),
        ),
  );
  // 第一筆用第 1～period 天的真實波幅平均（第 0 天沒有昨收，不用）
  let prev = tr.slice(1, period + 1).reduce((a, b) => a + b, 0) / period;
  out[period] = prev;
  for (let i = period + 1; i < bars.length; i++) {
    prev = (prev * (period - 1) + tr[i]) / period;
    out[i] = prev;
  }
  return out;
}

// ------------------------------------------------------------------ 交叉

export interface Cross {
  index: number;
  /** golden：快線由下往上穿過慢線；death：由上往下 */
  dir: 'golden' | 'death';
}

/** fast 與 slow 的交叉點（兩邊任一為 null 的位置略過） */
export function crosses(fast: (number | null)[], slow: (number | null)[]): Cross[] {
  const out: Cross[] = [];
  for (let i = 1; i < fast.length; i++) {
    const a0 = fast[i - 1];
    const b0 = slow[i - 1];
    const a1 = fast[i];
    const b1 = slow[i];
    if (a0 === null || b0 === null || a1 === null || b1 === null) continue;
    if (a0 <= b0 && a1 > b1) out.push({ index: i, dir: 'golden' });
    else if (a0 >= b0 && a1 < b1) out.push({ index: i, dir: 'death' });
  }
  return out;
}

// ------------------------------------------------------------------ 趨勢檢核

export interface CheckItem {
  label: string;
  /** null = 資料不足 */
  pass: boolean | null;
  /** 實際數字，讓使用者自己驗證 */
  detail: string;
}

export interface TrendCheck {
  items: CheckItem[];
  passed: number;
  total: number;
  verdict: '偏多' | '盤整' | '偏空' | '資料不足';
}

/** 均線「上揚」的比較距離：今天的均線值跟 5 個交易日前比 */
const SLOPE_LOOKBACK = 5;

/**
 * 8 項趨勢檢核，每一項都是是非題。
 * 通過 6 項以上偏多、2 項以下偏空、中間算盤整。描述目前結構，不代表接下來會漲跌。
 */
export function trendCheck(bars: DailyBar[]): TrendCheck {
  const closes = bars.map((b) => b.close);
  const last = closes.length - 1;
  const ma5 = sma(closes, 5);
  const ma20 = sma(closes, 20);
  const ma60 = sma(closes, 60);
  const m = macd(closes);
  const k = kd(bars);
  const at = <T>(arr: (T | null)[], i: number): T | null =>
    i >= 0 && i < arr.length ? arr[i] : null;
  const close = at(closes, last);
  const n = (v: number | null) => (v === null ? '—' : v.toFixed(2));

  const cmp = (a: number | null, b: number | null) => (a === null || b === null ? null : a > b);

  const ma20Prev = at(ma20, last - SLOPE_LOOKBACK);
  const ma60Prev = at(ma60, last - SLOPE_LOOKBACK);
  const v5 = at(ma5, last);
  const v20 = at(ma20, last);
  const v60 = at(ma60, last);
  const dif = at(m, last)?.dif ?? null;
  const sig = at(m, last)?.macd ?? null;
  const kv = at(k, last)?.k ?? null;
  const dv = at(k, last)?.d ?? null;

  const items: CheckItem[] = [
    { label: '收盤在月線（MA20）之上', pass: cmp(close, v20), detail: `${n(close)} vs ${n(v20)}` },
    { label: '收盤在季線（MA60）之上', pass: cmp(close, v60), detail: `${n(close)} vs ${n(v60)}` },
    {
      label: '月線往上（比 5 天前高）',
      pass: cmp(v20, ma20Prev),
      detail: `${n(v20)} vs ${n(ma20Prev)}`,
    },
    {
      label: '季線往上（比 5 天前高）',
      pass: cmp(v60, ma60Prev),
      detail: `${n(v60)} vs ${n(ma60Prev)}`,
    },
    {
      label: '均線多頭排列（MA5 > MA20 > MA60）',
      pass: v5 === null || v20 === null || v60 === null ? null : v5 > v20 && v20 > v60,
      detail: `${n(v5)} / ${n(v20)} / ${n(v60)}`,
    },
    { label: 'MACD 的 DIF 在 0 軸之上', pass: cmp(dif, 0), detail: `DIF ${n(dif)}` },
    {
      label: 'DIF 在訊號線之上（柱狀為正）',
      pass: cmp(dif, sig),
      detail: `${n(dif)} vs ${n(sig)}`,
    },
    { label: 'KD 的 K 在 D 之上', pass: cmp(kv, dv), detail: `K ${n(kv)} / D ${n(dv)}` },
  ];

  const known = items.filter((i) => i.pass !== null);
  const passed = known.filter((i) => i.pass).length;
  const verdict =
    known.length < items.length ? '資料不足' : passed >= 6 ? '偏多' : passed <= 2 ? '偏空' : '盤整';
  return { items, passed, total: items.length, verdict };
}

// ------------------------------------------------------------------ 關鍵價位

export interface Level {
  label: string;
  price: number;
  /** 相對目前收盤的距離（%），正數在上方 */
  distPct: number;
  kind: 'resistance' | 'support' | 'ma';
}

export interface KeyLevels {
  close: number;
  date: string;
  levels: Level[];
  atr: number | null;
  atrPct: number | null;
}

/** 52 週約 250 個交易日 */
const YEAR_BARS = 250;

export function keyLevels(bars: DailyBar[]): KeyLevels | null {
  if (bars.length < 2) return null;
  const lastBar = bars[bars.length - 1];
  const close = lastBar.close;
  const dist = (p: number) => ((p - close) / close) * 100;
  const levels: Level[] = [];

  const range = (days: number, label: string) => {
    if (bars.length < Math.min(days, 20)) return;
    const w = bars.slice(-days);
    const hi = Math.max(...w.map((b) => b.high));
    const lo = Math.min(...w.map((b) => b.low));
    const span = w.length < days ? `近 ${w.length} 日` : label;
    levels.push({ label: `${span}最高`, price: hi, distPct: dist(hi), kind: 'resistance' });
    levels.push({ label: `${span}最低`, price: lo, distPct: dist(lo), kind: 'support' });
  };
  range(20, '近 20 日');
  range(60, '近 60 日');
  range(YEAR_BARS, '52 週');

  const closes = bars.map((b) => b.close);
  for (const [p, name] of [
    [20, '月線 MA20'],
    [60, '季線 MA60'],
  ] as const) {
    const v = sma(closes, p)[bars.length - 1];
    if (v !== null) levels.push({ label: name, price: v, distPct: dist(v), kind: 'ma' });
  }

  levels.sort((a, b) => b.price - a.price);
  const a = atr(bars)[bars.length - 1];
  return {
    close,
    date: lastBar.date,
    levels,
    atr: a,
    atrPct: a === null ? null : (a / close) * 100,
  };
}

// ------------------------------------------------------------------ N 日歷史區間

export interface ForwardStats {
  horizon: number;
  /** 用了幾個樣本（每個交易日當起點算一次） */
  samples: number;
  /** 過去 N 天後上漲的比例（%） */
  upRate: number;
  /** 報酬率分位數（%）：p10 = 最差的 10% 會跌超過這個數 */
  p10: number;
  p25: number;
  p50: number;
  p75: number;
  p90: number;
}

/**
 * 過去任一天買進、持有 horizon 個交易日後的報酬分布（最近 lookback 個起點）。
 * 這是「這檔股票平常 10 天會動多少」的統計，不是對接下來 10 天的預測。
 */
export function forwardStats(closes: number[], horizon = 10, lookback = 750): ForwardStats | null {
  const returns: number[] = [];
  const start = Math.max(0, closes.length - horizon - lookback);
  for (let i = start; i + horizon < closes.length; i++) {
    if (closes[i] > 0) returns.push((closes[i + horizon] / closes[i] - 1) * 100);
  }
  if (returns.length < 60) return null;
  const sorted = [...returns].sort((a, b) => a - b);
  return {
    horizon,
    samples: returns.length,
    upRate: (returns.filter((r) => r > 0).length / returns.length) * 100,
    p10: quantile(sorted, 0.1),
    p25: quantile(sorted, 0.25),
    p50: quantile(sorted, 0.5),
    p75: quantile(sorted, 0.75),
    p90: quantile(sorted, 0.9),
  };
}

/** 已排序陣列的分位數（線性內插） */
export function quantile(sorted: number[], q: number): number {
  if (!sorted.length) return NaN;
  const pos = (sorted.length - 1) * q;
  const lo = Math.floor(pos);
  const hi = Math.ceil(pos);
  return sorted[lo] + (sorted[hi] - sorted[lo]) * (pos - lo);
}
