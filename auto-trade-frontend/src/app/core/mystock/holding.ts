import { DailyBar } from '../market/market.model';
import { netValue } from './fees';
import { BrokerSetting, Dividend, Lot, Trade } from './my-stock.model';

/** 最新報價：最後一根日 K */
export interface Quote {
  date: string;
  close: number;
  /** 漲跌（元）；用 FinMind 的漲跌，除權息日才會跟「收盤 − 前收」不同 */
  change: number | null;
  changePct: number | null;
}

export function latestQuote(bars: DailyBar[]): Quote | null {
  const valid = bars.filter((b) => b.close > 0);
  if (!valid.length) return null;
  const last = valid[valid.length - 1];
  const prev = valid.length > 1 ? valid[valid.length - 2] : null;
  const change = last.change ?? (prev ? last.close - prev.close : null);
  const base = change === null ? null : last.close - change;
  return {
    date: last.date,
    close: last.close,
    change,
    changePct: change === null || !base ? null : (change / base) * 100,
  };
}

/**
 * 一檔的持股損益（跟券商 App 一樣）：
 * 現值 = 每一筆各自「市值 − 賣出手續費 − 證交稅」再加總；損益 = 現值 − 成本。
 */
export interface Position {
  shares: number;
  cost: number;
  /** 沒有報價為 null */
  gross: number | null;
  sellCost: number | null;
  value: number | null;
  pnl: number | null;
  pnlPct: number | null;
  /** 今日損益 = 股數 × 今日漲跌（市值的變化） */
  todayPnl: number | null;
}

export function position(
  stockId: string,
  lots: Lot[],
  quote: Quote | null,
  broker: BrokerSetting,
): Position | null {
  if (!lots.length) return null;
  const shares = lots.reduce((a, l) => a + l.shares, 0);
  const cost = lots.reduce((a, l) => a + l.cost, 0);
  if (!quote) {
    return {
      shares,
      cost,
      gross: null,
      sellCost: null,
      value: null,
      pnl: null,
      pnlPct: null,
      todayPnl: null,
    };
  }
  let gross = 0;
  let value = 0;
  for (const l of lots) {
    const v = netValue(l.shares, quote.close, stockId, broker);
    gross += v.gross;
    value += v.net;
  }
  const pnl = value - cost;
  return {
    shares,
    cost,
    gross,
    sellCost: gross - value,
    value,
    pnl,
    pnlPct: cost ? (pnl / cost) * 100 : null,
    todayPnl: quote.change === null ? null : shares * quote.change,
  };
}

export interface PortfolioTotal {
  count: number;
  /** 有報價的持股數（沒報價的不算進現值與損益） */
  priced: number;
  cost: number;
  value: number;
  sellCost: number;
  pnl: number;
  pnlPct: number | null;
  todayPnl: number;
}

/** 合計只算有報價的持股，成本也只加那幾檔，報酬率才不會被沒報價的拉低 */
export function portfolioTotal(positions: (Position | null)[]): PortfolioTotal {
  const held = positions.filter((p): p is Position => p !== null);
  const priced = held.filter((p) => p.value !== null);
  const cost = priced.reduce((a, p) => a + p.cost, 0);
  const value = priced.reduce((a, p) => a + (p.value ?? 0), 0);
  const pnl = value - cost;
  return {
    count: held.length,
    priced: priced.length,
    cost,
    value,
    sellCost: priced.reduce((a, p) => a + (p.sellCost ?? 0), 0),
    pnl,
    pnlPct: cost ? (pnl / cost) * 100 : null,
    todayPnl: priced.reduce((a, p) => a + (p.todayPnl ?? 0), 0),
  };
}

/** 定期定額扣款日：該月 day 號（月底不足就用最後一天）之後的第一個交易日要有報價 */
export function dcaTargetDate(period: string, day: number): string {
  const [y, m] = period.split('-').map(Number);
  const last = new Date(Date.UTC(y, m, 0)).getUTCDate();
  return `${period}-${String(Math.min(day, last)).padStart(2, '0')}`;
}

/**
 * 可投入 = 預算 + 已實現損益（一般持股賣出，已扣手續費、證交稅）+ 已入帳現金股利（一般持股）− 一般持股成本。
 * 定期定額另外從薪水扣，不占預算。跟後端 DataPackService 的 available 同一個算法。
 */
export function investable(
  budget: number,
  lots: Lot[],
  trades: Pick<Trade, 'kind' | 'side' | 'status' | 'realized'>[],
  dividends: Pick<Dividend, 'lotKind' | 'status' | 'cashAmount'>[],
): number {
  const normalCost = lots.filter((l) => l.kind === 'NORMAL').reduce((a, l) => a + l.cost, 0);
  const realized = trades
    .filter((t) => t.kind === 'NORMAL' && t.side === 'SELL' && t.status === 'CONFIRMED')
    .reduce((a, t) => a + (t.realized ?? 0), 0);
  const dividend = dividends
    .filter((d) => d.lotKind === 'NORMAL' && d.status === 'CONFIRMED')
    .reduce((a, d) => a + d.cashAmount, 0);
  return budget + Math.round(realized + dividend) - Math.round(normalCost);
}
