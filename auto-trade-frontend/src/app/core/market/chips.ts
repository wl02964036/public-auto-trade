/**
 * 籌碼的判讀：法人累計買賣超、連買連賣、法人估算成本、外資持股變化、券資比。
 * 法人買賣超單位是「股」，畫面上換成張（÷1000）。
 */
import {
  DailyBar,
  InstitutionalDay,
  ShareholdingDay,
  ShortBalanceDay,
  StockMarginDay,
} from './market.model';

export type Investor = 'foreign' | 'trust' | 'dealer';

// ------------------------------------------------------------------ 累計買賣超

export interface Cumulative {
  dates: string[];
  /** 從區間第一天開始累加（張） */
  foreign: number[];
  trust: number[];
  dealer: number[];
  total: number[];
}

/** 最近 days 個交易日的累計買賣超（張），看法人這段期間是一路買還是一路賣 */
export function cumulative(list: InstitutionalDay[], days: number): Cumulative {
  const recent = list.slice(-days);
  const acc = { foreign: 0, trust: 0, dealer: 0, total: 0 };
  const out: Cumulative = { dates: [], foreign: [], trust: [], dealer: [], total: [] };
  for (const d of recent) {
    acc.foreign += d.foreign / 1000;
    acc.trust += d.trust / 1000;
    acc.dealer += d.dealer / 1000;
    acc.total += d.total / 1000;
    out.dates.push(d.date);
    out.foreign.push(acc.foreign);
    out.trust.push(acc.trust);
    out.dealer.push(acc.dealer);
    out.total.push(acc.total);
  }
  return out;
}

// ------------------------------------------------------------------ 連買連賣

export interface Streak {
  dir: 'buy' | 'sell' | null;
  days: number;
}

/** 從最近一天往回數，連續買超（或賣超）幾天；買賣超為 0 就中斷 */
export function streak(list: InstitutionalDay[], who: Investor): Streak {
  if (!list.length) return { dir: null, days: 0 };
  const sign = (v: number) => (v > 0 ? 1 : v < 0 ? -1 : 0);
  const first = sign(list[list.length - 1][who]);
  if (first === 0) return { dir: null, days: 0 };
  let days = 0;
  for (let i = list.length - 1; i >= 0 && sign(list[i][who]) === first; i--) days++;
  return { dir: first > 0 ? 'buy' : 'sell', days };
}

// ------------------------------------------------------------------ 法人估算成本

/**
 * 法人估算成本：最近 days 個交易日中「買超的日子」，用當天收盤價、按買超張數加權平均。
 * 只是粗估（實際成交價不一定是收盤價，也不知道之前的部位），用來看股價離法人進場價多遠。
 * 期間內沒有買超就回傳 null。
 */
export function estimatedCost(
  list: InstitutionalDay[],
  bars: DailyBar[],
  who: Investor,
  days: number,
): { cost: number; lots: number; buyDays: number } | null {
  const close = new Map(bars.map((b) => [b.date, b.close]));
  let weighted = 0;
  let shares = 0;
  let buyDays = 0;
  for (const d of list.slice(-days)) {
    const net = d[who];
    const c = close.get(d.date);
    if (net > 0 && c !== undefined) {
      weighted += net * c;
      shares += net;
      buyDays++;
    }
  }
  return shares > 0 ? { cost: weighted / shares, lots: shares / 1000, buyDays } : null;
}

// ------------------------------------------------------------------ 外資持股變化

/** 外資持股比例跟 n 個交易日前比（百分點）；資料不夠為 null */
export function ratioChange(list: ShareholdingDay[], n: number): number | null {
  if (list.length <= n) return null;
  return list[list.length - 1].foreignRatio - list[list.length - 1 - n].foreignRatio;
}

// ------------------------------------------------------------------ 券資比

/** 券資比（%）= 融券餘額 ÷ 融資餘額 × 100；融資為 0 時沒有意義 */
export function shortMarginRatio(d: StockMarginDay): number | null {
  return d.marginBalance > 0 ? (d.shortBalance / d.marginBalance) * 100 : null;
}

// ------------------------------------------------------------------ 借券賣出

/** 借券賣出餘額跟 n 個交易日前比（張）；資料不夠為 null */
export function sblChange(list: ShortBalanceDay[], n: number): number | null {
  if (list.length <= n) return null;
  return (list[list.length - 1].sblBalance - list[list.length - 1 - n].sblBalance) / 1000;
}
