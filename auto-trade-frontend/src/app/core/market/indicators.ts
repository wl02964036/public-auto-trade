/**
 * 技術指標（只用收盤價等日 K 資料計算，前端算一次，管理員與會員共用）。
 * 資料不足的位置回傳 null，不補值、不猜測。
 */

/** 簡單移動平均 */
export function sma(values: number[], period: number): (number | null)[] {
  const out: (number | null)[] = [];
  let sum = 0;
  for (let i = 0; i < values.length; i++) {
    sum += values[i];
    if (i >= period) sum -= values[i - period];
    out.push(i >= period - 1 ? sum / period : null);
  }
  return out;
}

/** 指數移動平均（以前 period 筆的平均當起點） */
export function ema(values: number[], period: number): (number | null)[] {
  const out: (number | null)[] = [];
  const k = 2 / (period + 1);
  let prev: number | null = null;
  for (let i = 0; i < values.length; i++) {
    if (i < period - 1) {
      out.push(null);
      continue;
    }
    if (prev === null) {
      prev = values.slice(0, period).reduce((a, b) => a + b, 0) / period;
    } else {
      prev = values[i] * k + prev * (1 - k);
    }
    out.push(prev);
  }
  return out;
}

export interface MacdPoint {
  dif: number | null;
  macd: number | null;
  osc: number | null;
}

/** MACD(12,26,9)：DIF = EMA12 − EMA26；MACD = DIF 的 EMA9；OSC = DIF − MACD */
export function macd(closes: number[], fast = 12, slow = 26, signal = 9): MacdPoint[] {
  const f = ema(closes, fast);
  const s = ema(closes, slow);
  const dif = closes.map((_, i) => (f[i] !== null && s[i] !== null ? f[i]! - s[i]! : null));
  const firstDif = dif.findIndex((v) => v !== null);
  const signalLine: (number | null)[] = dif.map(() => null);
  if (firstDif >= 0) {
    const sig = ema(dif.slice(firstDif) as number[], signal);
    sig.forEach((v, i) => (signalLine[firstDif + i] = v));
  }
  return dif.map((d, i) => ({
    dif: d,
    macd: signalLine[i],
    osc: d !== null && signalLine[i] !== null ? d - signalLine[i]! : null,
  }));
}

export interface KdPoint {
  k: number | null;
  d: number | null;
}

/** KD(9,3,3)：RSV = (收 − 9 日最低) / (9 日最高 − 9 日最低) × 100；K、D 起始值 50 */
export function kd(bars: { high: number; low: number; close: number }[], period = 9): KdPoint[] {
  const out: KdPoint[] = [];
  let k = 50;
  let d = 50;
  for (let i = 0; i < bars.length; i++) {
    if (i < period - 1) {
      out.push({ k: null, d: null });
      continue;
    }
    const window = bars.slice(i - period + 1, i + 1);
    const high = Math.max(...window.map((b) => b.high));
    const low = Math.min(...window.map((b) => b.low));
    const rsv = high === low ? 50 : ((bars[i].close - low) / (high - low)) * 100;
    k = (2 / 3) * k + (1 / 3) * rsv;
    d = (2 / 3) * d + (1 / 3) * k;
    out.push({ k, d });
  }
  return out;
}

/** RSI（Wilder 平滑） */
export function rsi(closes: number[], period = 14): (number | null)[] {
  const out: (number | null)[] = closes.map(() => null);
  if (closes.length <= period) return out;
  let gain = 0;
  let loss = 0;
  for (let i = 1; i <= period; i++) {
    const diff = closes[i] - closes[i - 1];
    if (diff >= 0) gain += diff;
    else loss -= diff;
  }
  gain /= period;
  loss /= period;
  out[period] = loss === 0 ? 100 : 100 - 100 / (1 + gain / loss);
  for (let i = period + 1; i < closes.length; i++) {
    const diff = closes[i] - closes[i - 1];
    gain = (gain * (period - 1) + Math.max(diff, 0)) / period;
    loss = (loss * (period - 1) + Math.max(-diff, 0)) / period;
    out[i] = loss === 0 ? 100 : 100 - 100 / (1 + gain / loss);
  }
  return out;
}

/** 目前值在歷史中的百分位（0–100）；例如本益比位在近 5 年的哪裡 */
export function percentile(history: number[], current: number): number | null {
  if (!history.length) return null;
  const below = history.filter((v) => v < current).length;
  return (below / history.length) * 100;
}
