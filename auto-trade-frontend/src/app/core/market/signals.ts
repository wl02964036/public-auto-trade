/**
 * 技術訊號偵測與歷史勝率（只用日 K）。
 *
 * 勝率一定要跟「基準」比：這檔股票隨便哪一天買進、持有同樣天數的上漲機率。
 * 例如某訊號 10 日後上漲機率 58%，但這檔股票平常就有 55% 的日子 10 天後是漲的，
 * 那這個訊號只多了 3 個百分點，幾乎沒用。
 */
import { DailyBar } from './market.model';
import { kd, macd, rsi, sma } from './indicators';
import { crosses } from './technical';

export type SignalDir = 'bull' | 'bear';

export interface SignalDef {
  id: string;
  name: string;
  dir: SignalDir;
  /** 一句話說明 */
  explain: string;
}

export const SIGNALS: SignalDef[] = [
  { id: 'kd-low-golden', name: 'KD 低檔黃金交叉', dir: 'bull', explain: 'K < 20 時 K 往上穿過 D' },
  { id: 'kd-high-death', name: 'KD 高檔死亡交叉', dir: 'bear', explain: 'K > 80 時 K 往下穿過 D' },
  { id: 'macd-golden', name: 'MACD 黃金交叉', dir: 'bull', explain: 'DIF 往上穿過訊號線' },
  { id: 'macd-death', name: 'MACD 死亡交叉', dir: 'bear', explain: 'DIF 往下穿過訊號線' },
  { id: 'ma20-up', name: '站上月線', dir: 'bull', explain: '收盤由月線（MA20）下方站到上方' },
  { id: 'ma20-down', name: '跌破月線', dir: 'bear', explain: '收盤由月線上方跌到下方' },
  {
    id: 'ma-aligned',
    name: '均線多頭排列成形',
    dir: 'bull',
    explain: 'MA5 > MA20 > MA60 第一天成立',
  },
  { id: 'high20', name: '突破 20 日高點', dir: 'bull', explain: '收盤高於前 20 個交易日的最高價' },
  { id: 'low20', name: '跌破 20 日低點', dir: 'bear', explain: '收盤低於前 20 個交易日的最低價' },
  {
    id: 'rsi-oversold',
    name: 'RSI 進入超賣',
    dir: 'bull',
    explain: 'RSI(14) 由 30 以上跌到 30 以下（常被視為反彈機會）',
  },
  {
    id: 'rsi-overbought',
    name: 'RSI 進入超買',
    dir: 'bear',
    explain: 'RSI(14) 由 70 以下漲到 70 以上（常被視為過熱）',
  },
  {
    id: 'volume-surge',
    name: '爆量長紅',
    dir: 'bull',
    explain: '成交量 > 20 日均量 2 倍，且收盤漲 3% 以上',
  },
];

/** 每個訊號出現在哪些 K 棒（index，由舊到新） */
export type SignalHits = Record<string, number[]>;

export function detectSignals(bars: DailyBar[]): SignalHits {
  const hits: SignalHits = Object.fromEntries(SIGNALS.map((s) => [s.id, [] as number[]]));
  if (bars.length < 2) return hits;
  const closes = bars.map((b) => b.close);

  const k = kd(bars);
  for (const c of crosses(
    k.map((p) => p.k),
    k.map((p) => p.d),
  )) {
    const kv = k[c.index].k!;
    if (c.dir === 'golden' && kv < 20) hits['kd-low-golden'].push(c.index);
    if (c.dir === 'death' && kv > 80) hits['kd-high-death'].push(c.index);
  }

  const m = macd(closes);
  for (const c of crosses(
    m.map((p) => p.dif),
    m.map((p) => p.macd),
  )) {
    hits[c.dir === 'golden' ? 'macd-golden' : 'macd-death'].push(c.index);
  }

  const ma5 = sma(closes, 5);
  const ma20 = sma(closes, 20);
  const ma60 = sma(closes, 60);
  for (const c of crosses(closes, ma20)) {
    hits[c.dir === 'golden' ? 'ma20-up' : 'ma20-down'].push(c.index);
  }
  const aligned = (i: number) =>
    ma5[i] !== null &&
    ma20[i] !== null &&
    ma60[i] !== null &&
    ma5[i]! > ma20[i]! &&
    ma20[i]! > ma60[i]!;
  for (let i = 1; i < bars.length; i++) {
    if (aligned(i) && !aligned(i - 1) && ma60[i - 1] !== null) hits['ma-aligned'].push(i);
  }

  for (let i = 20; i < bars.length; i++) {
    const prev = bars.slice(i - 20, i);
    if (closes[i] > Math.max(...prev.map((b) => b.high))) hits['high20'].push(i);
    if (closes[i] < Math.min(...prev.map((b) => b.low))) hits['low20'].push(i);
  }

  const r = rsi(closes);
  for (let i = 1; i < bars.length; i++) {
    const a = r[i - 1];
    const b = r[i];
    if (a === null || b === null) continue;
    if (a >= 30 && b < 30) hits['rsi-oversold'].push(i);
    if (a <= 70 && b > 70) hits['rsi-overbought'].push(i);
  }

  const vols = bars.map((b) => b.volume ?? 0);
  const avgVol = sma(vols, 20);
  for (let i = 20; i < bars.length; i++) {
    const base = avgVol[i - 1];
    const pct = (closes[i] / closes[i - 1] - 1) * 100;
    if (base !== null && base > 0 && vols[i] > base * 2 && pct >= 3) hits['volume-surge'].push(i);
  }
  return hits;
}

// ------------------------------------------------------------------ 勝率

export interface ReturnStats {
  /** 有幾次（只算之後還有 horizon 根 K 棒的） */
  n: number;
  /** 上漲機率（%） */
  upRate: number;
  /** 平均報酬（%） */
  avg: number;
  /** 中位數報酬（%） */
  median: number;
}

function stats(returns: number[]): ReturnStats | null {
  if (!returns.length) return null;
  const sorted = [...returns].sort((a, b) => a - b);
  const mid = Math.floor(sorted.length / 2);
  return {
    n: returns.length,
    upRate: (returns.filter((r) => r > 0).length / returns.length) * 100,
    avg: returns.reduce((a, b) => a + b, 0) / returns.length,
    median: sorted.length % 2 ? sorted[mid] : (sorted[mid - 1] + sorted[mid]) / 2,
  };
}

/** 從第 i 天收盤買進、持有 horizon 個交易日的報酬（%） */
function forward(closes: number[], i: number, horizon: number): number | null {
  const j = i + horizon;
  return j < closes.length && closes[i] > 0 ? (closes[j] / closes[i] - 1) * 100 : null;
}

/** 基準：期間內每一天都當作買進點 */
export function baseline(bars: DailyBar[], horizon: number, from = 0): ReturnStats | null {
  const closes = bars.map((b) => b.close);
  const r: number[] = [];
  for (let i = from; i < closes.length; i++) {
    const v = forward(closes, i, horizon);
    if (v !== null) r.push(v);
  }
  return stats(r);
}

/** 訊號出現後 horizon 個交易日的表現 */
export function signalStats(bars: DailyBar[], indices: number[], horizon: number, from = 0) {
  const closes = bars.map((b) => b.close);
  const r = indices
    .filter((i) => i >= from)
    .map((i) => forward(closes, i, horizon))
    .filter((v): v is number => v !== null);
  return stats(r);
}

export interface SignalRow extends SignalDef {
  stats: ReturnStats | null;
  /** 跟基準比的上漲機率差（百分點）；對看空訊號來說，負的才代表訊號有效 */
  edge: number | null;
  /** 最近一次出現在哪天 */
  lastDate: string | null;
  /** 期間內出現幾次（含還看不到結果的最近幾次） */
  count: number;
}

/** 少於這個次數就標示「樣本少」，勝率參考價值低 */
export const MIN_SAMPLES = 10;

/** 每個訊號的歷史表現（最近 lookback 根 K 棒內） */
export function signalTable(
  bars: DailyBar[],
  hits: SignalHits,
  horizon: number,
  lookback = 750,
): { base: ReturnStats | null; rows: SignalRow[] } {
  const from = Math.max(0, bars.length - lookback);
  const base = baseline(bars, horizon, from);
  const rows = SIGNALS.map((def) => {
    const idx = hits[def.id] ?? [];
    const s = signalStats(bars, idx, horizon, from);
    const inRange = idx.filter((i) => i >= from);
    return {
      ...def,
      stats: s,
      edge: s && base ? s.upRate - base.upRate : null,
      lastDate: inRange.length ? bars[inRange[inRange.length - 1]].date : null,
      count: inRange.length,
    };
  });
  return { base, rows };
}

/** 最近 days 個交易日出現過的訊號（新的在前） */
export function recentSignals(bars: DailyBar[], hits: SignalHits, days: number) {
  const from = bars.length - days;
  const out: { def: SignalDef; date: string; index: number; close: number }[] = [];
  for (const def of SIGNALS) {
    for (const i of hits[def.id] ?? []) {
      if (i >= from) out.push({ def, date: bars[i].date, index: i, close: bars[i].close });
    }
  }
  return out.sort((a, b) => b.index - a.index);
}
