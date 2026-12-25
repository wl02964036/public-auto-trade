import {
  DailyBar,
  InstitutionalDay,
  MarketMarginDay,
  MonthRevenue,
  RawRow,
  ShareholdingDay,
  ShortBalanceDay,
  StockInfo,
  StockMarginDay,
  ValuationDay,
} from './market.model';

const num = (v: unknown): number | null => {
  if (v === null || v === undefined || v === '') return null;
  const n = typeof v === 'number' ? v : Number(v);
  return Number.isFinite(n) ? n : null;
};
const str = (v: unknown): string => (v === null || v === undefined ? '' : String(v));

/** TaiwanStockPrice → 日 K（價格為 0 的列代表當天沒成交，略過） */
export function toBars(rows: RawRow[]): DailyBar[] {
  return rows
    .map((r) => ({
      date: str(r['date']),
      open: num(r['open']) ?? 0,
      high: num(r['max']) ?? 0,
      low: num(r['min']) ?? 0,
      close: num(r['close']) ?? 0,
      change: num(r['spread']),
      volume: num(r['Trading_Volume']),
      value: num(r['Trading_money']),
    }))
    .filter((b) => b.date && b.close > 0 && b.high >= b.low)
    .sort((a, b) => a.date.localeCompare(b.date));
}

/** 法人名稱 → 歸類（未知名稱不計入，避免算錯） */
function groupOf(name: string): 'foreign' | 'trust' | 'dealer' | null {
  switch (name) {
    case 'Foreign_Investor':
      return 'foreign';
    case 'Investment_Trust':
      return 'trust';
    case 'Dealer_self':
    case 'Dealer_Hedging':
    case 'Dealer':
      return 'dealer';
    default:
      // Foreign_Dealer_Self 已包含在自營商裡；total 由三者加總
      return null;
  }
}

/** TaiwanStockInstitutionalInvestorsBuySell / TaiwanStockTotalInstitutionalInvestors → 每日買賣超 */
export function toInstitutional(rows: RawRow[]): InstitutionalDay[] {
  const byDate = new Map<string, InstitutionalDay>();
  for (const r of rows) {
    const date = str(r['date']);
    const group = groupOf(str(r['name']));
    if (!date || !group) continue;
    const net = (num(r['buy']) ?? 0) - (num(r['sell']) ?? 0);
    const day = byDate.get(date) ?? { date, foreign: 0, trust: 0, dealer: 0, total: 0 };
    day[group] += net;
    day.total += net;
    byDate.set(date, day);
  }
  return [...byDate.values()].sort((a, b) => a.date.localeCompare(b.date));
}

/** TaiwanStockMarginPurchaseShortSale → 個股融資融券 */
export function toStockMargin(rows: RawRow[]): StockMarginDay[] {
  return rows
    .map((r) => {
      const m = num(r['MarginPurchaseTodayBalance']) ?? 0;
      const s = num(r['ShortSaleTodayBalance']) ?? 0;
      return {
        date: str(r['date']),
        marginBalance: m,
        marginChange: m - (num(r['MarginPurchaseYesterdayBalance']) ?? m),
        shortBalance: s,
        shortChange: s - (num(r['ShortSaleYesterdayBalance']) ?? s),
      };
    })
    .filter((d) => d.date)
    .sort((a, b) => a.date.localeCompare(b.date));
}

/** TaiwanStockShareholding → 外資持股（股數、比例缺漏的列略過） */
export function toShareholding(rows: RawRow[]): ShareholdingDay[] {
  return rows
    .map((r) => ({
      date: str(r['date']),
      foreignShares: num(r['ForeignInvestmentShares']),
      foreignRatio: num(r['ForeignInvestmentSharesRatio']),
      upperLimitRatio: num(r['ForeignInvestmentUpperLimitRatio']),
      sharesIssued: num(r['NumberOfSharesIssued']),
    }))
    .filter(
      (d): d is ShareholdingDay =>
        !!d.date && d.foreignShares !== null && d.foreignRatio !== null && d.sharesIssued !== null,
    )
    .sort((a, b) => a.date.localeCompare(b.date));
}

/** TaiwanDailyShortSaleBalances → 融券與借券賣出餘額（餘額缺漏的列略過） */
export function toShortBalance(rows: RawRow[]): ShortBalanceDay[] {
  return rows
    .map((r) => ({
      date: str(r['date']),
      marginShortBalance: num(r['MarginShortSalesCurrentDayBalance']),
      sblBalance: num(r['SBLShortSalesCurrentDayBalance']),
      sblSales: num(r['SBLShortSalesShortSales']) ?? 0,
      sblReturns: num(r['SBLShortSalesReturns']) ?? 0,
      sblQuota: num(r['SBLShortSalesQuota']),
    }))
    .filter(
      (d): d is ShortBalanceDay =>
        !!d.date && d.marginShortBalance !== null && d.sblBalance !== null,
    )
    .sort((a, b) => a.date.localeCompare(b.date));
}

/** TaiwanStockTotalMarginPurchaseShortSale → 大盤融資融券（每天 3 列合成一筆） */
export function toMarketMargin(rows: RawRow[]): MarketMarginDay[] {
  const byDate = new Map<string, MarketMarginDay>();
  for (const r of rows) {
    const date = str(r['date']);
    if (!date) continue;
    const day = byDate.get(date) ?? {
      date,
      marginBalance: null,
      shortBalance: null,
      marginMoney: null,
    };
    const balance = num(r['TodayBalance']);
    switch (str(r['name'])) {
      case 'MarginPurchase':
        day.marginBalance = balance;
        break;
      case 'ShortSale':
        day.shortBalance = balance;
        break;
      case 'MarginPurchaseMoney':
        day.marginMoney = balance;
        break;
    }
    byDate.set(date, day);
  }
  return [...byDate.values()].sort((a, b) => a.date.localeCompare(b.date));
}

/** TaiwanStockPER → 估值（0 或負值代表無意義，例如虧損，轉成 null） */
export function toValuation(rows: RawRow[]): ValuationDay[] {
  const positive = (v: unknown) => {
    const n = num(v);
    return n !== null && n > 0 ? n : null;
  };
  return rows
    .map((r) => ({
      date: str(r['date']),
      per: positive(r['PER']),
      pbr: positive(r['PBR']),
      dividendYield: num(r['dividend_yield']),
    }))
    .filter((d) => d.date)
    .sort((a, b) => a.date.localeCompare(b.date));
}

/** TaiwanStockMonthRevenue → 月營收（含年增率） */
export function toRevenue(rows: RawRow[]): MonthRevenue[] {
  const list = rows
    .map((r) => ({
      year: num(r['revenue_year']) ?? 0,
      month: num(r['revenue_month']) ?? 0,
      revenue: num(r['revenue']) ?? 0,
    }))
    .filter((m) => m.year > 0 && m.month >= 1 && m.month <= 12)
    .sort((a, b) => a.year - b.year || a.month - b.month);
  const key = (y: number, m: number) => y * 100 + m;
  const byKey = new Map(list.map((m) => [key(m.year, m.month), m.revenue]));
  return list.map((m) => {
    const lastYear = byKey.get(key(m.year - 1, m.month));
    return {
      ...m,
      yoy: lastYear ? ((m.revenue - lastYear) / lastYear) * 100 : null,
    };
  });
}

/** TaiwanStockInfo → 股票名稱（同一檔可能有多列產業別） */
export function toStockInfo(stockId: string, rows: RawRow[]): StockInfo | null {
  const mine = rows.filter((r) => str(r['stock_id']) === stockId);
  if (!mine.length) return null;
  const industries = [...new Set(mine.map((r) => str(r['industry_category'])).filter(Boolean))];
  return {
    stockId,
    name: str(mine[0]['stock_name']),
    market: str(mine[0]['type']) || null,
    industry: industries.join('、') || null,
  };
}
