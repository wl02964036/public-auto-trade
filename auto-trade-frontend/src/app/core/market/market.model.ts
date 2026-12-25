/**
 * 行情資料（前端統一格式）
 *
 * 管理員讀後端資料庫、會員用自己的 token 讀 FinMind，兩邊回應格式相同（FinMind 欄位），
 * 都經過 market.normalize.ts 轉成這裡的格式，畫面只認這一套。
 */

/** 一根日 K。volume = 成交股數；value = 成交金額（元） */
export interface DailyBar {
  date: string;
  open: number;
  high: number;
  low: number;
  close: number;
  change: number | null;
  volume: number | null;
  value: number | null;
}

/**
 * 三大法人某一天的買賣超（買進 − 賣出）。
 * 個股單位：股；大盤單位：元。
 * 外資 = Foreign_Investor（不含外資自營商，外資自營商已包含在自營商裡，跟證交所的合計一致）
 * 自營商 = Dealer_self + Dealer_Hedging（舊資料為 Dealer）
 */
export interface InstitutionalDay {
  date: string;
  foreign: number;
  trust: number;
  dealer: number;
  total: number;
}

/** 個股融資融券（單位：張） */
export interface StockMarginDay {
  date: string;
  marginBalance: number;
  marginChange: number;
  shortBalance: number;
  shortChange: number;
}

/** 大盤融資融券：融資餘額（張）、融券餘額（張）、融資金額（元） */
export interface MarketMarginDay {
  date: string;
  marginBalance: number | null;
  shortBalance: number | null;
  marginMoney: number | null;
}

export interface ValuationDay {
  date: string;
  per: number | null;
  pbr: number | null;
  dividendYield: number | null;
}

export interface MonthRevenue {
  year: number;
  month: number;
  /** 元 */
  revenue: number;
  /** 年增率 %（去年同月沒有資料時為 null） */
  yoy: number | null;
}

/** 外資持股（TaiwanStockShareholding）。股數單位：股；比例單位：% */
export interface ShareholdingDay {
  date: string;
  foreignShares: number;
  foreignRatio: number;
  /** 外資持股上限（%），沒有資料為 null */
  upperLimitRatio: number | null;
  sharesIssued: number;
}

/** 融券與借券賣出餘額（TaiwanDailyShortSaleBalances）。單位：股 */
export interface ShortBalanceDay {
  date: string;
  /** 融券餘額 */
  marginShortBalance: number;
  /** 借券賣出餘額 */
  sblBalance: number;
  /** 當日借券賣出 */
  sblSales: number;
  /** 當日還券 */
  sblReturns: number;
  /** 次一營業日借券賣出可用額度，沒有資料為 null */
  sblQuota: number | null;
}

export interface StockInfo {
  stockId: string;
  name: string;
  market: string | null;
  industry: string | null;
}

/** FinMind 回應的一列（欄位名稱依 dataset 而不同） */
export type RawRow = Record<string, unknown>;
