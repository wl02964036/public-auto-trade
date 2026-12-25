import { Trade } from './my-stock.model';

/** FinMind TaiwanStockDividend 的一列（只列用到的欄位） */
export interface DividendPolicyRow {
  stock_id: string;
  CashEarningsDistribution?: number;
  CashStatutorySurplus?: number;
  StockEarningsDistribution?: number;
  StockStatutorySurplus?: number;
  CashExDividendTradingDate?: string;
  StockExDividendTradingDate?: string;
  CashDividendPaymentDate?: string;
}

/** 一次除權息（現金與股票的除權息日不同時拆成兩次） */
export interface DividendEvent {
  exDate: string;
  payDate: string | null;
  cashPerShare: number;
  /** 每股配幾股 = 股票股利（元）÷ 面額 10 元 */
  stockPerShare: number;
}

const round6 = (v: number) => Math.round(v * 1e6) / 1e6;

/**
 * 股利政策 → 除權息事件。現金股利 = 盈餘＋法定公積（例如某檔 2026-01 只配法定公積 1 元）；
 * 股票股利同理，換算成每股配幾股。沒有除權息日（還沒公布）的不算。
 */
export function dividendEvents(rows: DividendPolicyRow[]): DividendEvent[] {
  const out: DividendEvent[] = [];
  for (const r of rows) {
    const cash = round6((r.CashEarningsDistribution ?? 0) + (r.CashStatutorySurplus ?? 0));
    const stock = round6(((r.StockEarningsDistribution ?? 0) + (r.StockStatutorySurplus ?? 0)) / 10);
    const cashDate = r.CashExDividendTradingDate || '';
    const stockDate = r.StockExDividendTradingDate || '';
    const payDate = r.CashDividendPaymentDate || null;
    if (cash > 0 && stock > 0 && cashDate && stockDate && cashDate !== stockDate) {
      out.push({ exDate: cashDate, payDate, cashPerShare: cash, stockPerShare: 0 });
      out.push({ exDate: stockDate, payDate: null, cashPerShare: 0, stockPerShare: stock });
      continue;
    }
    const exDate = cash > 0 ? cashDate || stockDate : stockDate || cashDate;
    if (!exDate || (cash === 0 && stock === 0)) continue;
    out.push({ exDate, payDate: cash > 0 ? payDate : null, cashPerShare: cash, stockPerShare: stock });
  }
  return out.sort((a, b) => a.exDate.localeCompare(b.exDate));
}

/**
 * 除權息前一天持有的股數：現在的股數，扣掉除權息日當天或之後買進的、加回之後賣出的（只算已確認的交易）。
 * 除權息日當天買進的不參加配息。
 */
export function sharesBefore(exDate: string, currentShares: number, trades: Trade[]): number {
  let shares = currentShares;
  for (const t of trades) {
    if (t.status !== 'CONFIRMED' || t.tradeDate < exDate) continue;
    shares += t.side === 'BUY' ? -t.shares : t.shares;
  }
  return Math.max(0, shares);
}
