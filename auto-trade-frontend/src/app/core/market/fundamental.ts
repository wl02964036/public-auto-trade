/**
 * 基本面的判讀：本益比／股價淨值比河流圖、月營收成長。
 * 都是用 FinMind 的原始數字推算，不補值、不猜測。
 */
import { DailyBar, MonthRevenue, ValuationDay } from './market.model';
import { quantile } from './technical';

// ------------------------------------------------------------------ 河流圖

export type ValuationField = 'per' | 'pbr';

/** 河流圖用的分位數：10%、25%、50%、75%、90% */
export const BAND_QUANTILES = [0.1, 0.25, 0.5, 0.75, 0.9] as const;

export interface ValuationBands {
  field: ValuationField;
  dates: string[];
  close: number[];
  /** 每條帶的倍數（例如本益比 12、15、18…），由低到高 */
  multiples: number[];
  /** bands[k][i] = 第 i 天的「每股盈餘 × 第 k 個倍數」；那天沒有本益比就是 null */
  bands: (number | null)[][];
  /** 目前的倍數與它在歷史中的位置（0–100） */
  current: number | null;
  currentPct: number | null;
  /** 歷史期間（年） */
  years: number;
}

/**
 * 河流圖：股價 ÷ 本益比 = 隱含的每股盈餘（近四季），乘上歷史上常見的幾個本益比，
 * 就是「如果市場給它便宜 / 一般 / 昂貴的本益比，股價會在哪裡」。股價淨值比同理（每股淨值）。
 * 只用同一天同時有股價與倍數的日子；倍數 ≤ 0（虧損）的日子不畫。
 */
export function valuationBands(
  bars: DailyBar[],
  valuations: ValuationDay[],
  field: ValuationField,
): ValuationBands | null {
  const multipleByDate = new Map<string, number>();
  for (const v of valuations) {
    const m = v[field];
    if (m !== null && m > 0) multipleByDate.set(v.date, m);
  }
  // 從第一個有倍數的日子開始畫，前面只有股價、沒有帶的部分不畫
  const valid = bars.filter((b) => b.close > 0);
  const first = valid.findIndex((b) => multipleByDate.has(b.date));
  const joined = first < 0 ? [] : valid.slice(first);
  const history = joined
    .map((b) => multipleByDate.get(b.date))
    .filter((m): m is number => m !== undefined);
  if (history.length < 60) return null;

  const sorted = [...history].sort((a, b) => a - b);
  const multiples = BAND_QUANTILES.map((q) => quantile(sorted, q));
  const bands = multiples.map((mult) =>
    joined.map((b) => {
      const m = multipleByDate.get(b.date);
      return m === undefined ? null : (b.close / m) * mult;
    }),
  );

  // 目前倍數：取最近一個有值的日子
  let current: number | null = null;
  for (let i = joined.length - 1; i >= 0 && current === null; i--) {
    current = multipleByDate.get(joined[i].date) ?? null;
  }
  const currentPct =
    current === null ? null : (sorted.filter((v) => v < current!).length / sorted.length) * 100;

  return {
    field,
    dates: joined.map((b) => b.date),
    close: joined.map((b) => b.close),
    multiples,
    bands,
    current,
    currentPct,
    years: Math.max(1, Math.round(history.length / 245)),
  };
}

/** 目前倍數落在哪兩條帶之間，用白話描述 */
export function bandZone(multiples: number[], current: number): string {
  const names = ['很便宜', '偏便宜', '中間偏低', '中間偏高', '偏貴', '很貴'];
  let i = 0;
  while (i < multiples.length && current >= multiples[i]) i++;
  return names[i];
}

// ------------------------------------------------------------------ 月營收

export interface RevenueRow extends MonthRevenue {
  /** 月增率 %（上個月沒有資料為 null） */
  mom: number | null;
  /** 今年 1 月到這個月的累計營收（元） */
  ytd: number;
  /** 累計營收年增率 %（去年同期不完整為 null） */
  ytdYoy: number | null;
  /** 是否為前 36 個月以來的最高（前面至少要有 12 個月資料才判斷） */
  high36: boolean;
}

export function revenueRows(list: MonthRevenue[]): RevenueRow[] {
  const key = (y: number, m: number) => y * 100 + m;
  const byKey = new Map(list.map((r) => [key(r.year, r.month), r.revenue]));
  const ytdOf = (y: number, m: number): number | null => {
    let sum = 0;
    for (let i = 1; i <= m; i++) {
      const v = byKey.get(key(y, i));
      if (v === undefined) return null;
      sum += v;
    }
    return sum;
  };
  return list.map((r, idx) => {
    const prevKey = r.month === 1 ? key(r.year - 1, 12) : key(r.year, r.month - 1);
    const prev = byKey.get(prevKey);
    const ytd = ytdOf(r.year, r.month);
    const lastYtd = ytdOf(r.year - 1, r.month);
    const before = list.slice(Math.max(0, idx - 36), idx);
    return {
      ...r,
      mom: prev ? ((r.revenue - prev) / prev) * 100 : null,
      ytd: ytd ?? 0,
      ytdYoy: ytd !== null && lastYtd ? ((ytd - lastYtd) / lastYtd) * 100 : null,
      high36: before.length >= 12 && r.revenue > Math.max(...before.map((b) => b.revenue)),
    };
  });
}

/** 近 n 個月年增率的平均：看成長是在加速還是減速 */
export function avgYoy(rows: RevenueRow[], n: number): number | null {
  const vals = rows
    .slice(-n)
    .map((r) => r.yoy)
    .filter((v): v is number => v !== null);
  return vals.length === n ? vals.reduce((a, b) => a + b, 0) / n : null;
}
