import { BrokerSetting } from './my-stock.model';

/** 法定手續費上限：成交金額的 0.1425%（買賣各收一次，券商再打折） */
export const FEE_RATE = 0.001425;
/** 浮點數誤差保護：例如 4913 × 0.001425 × 0.28 應為 1.96，不能因為誤差捨去錯 */
const EPS = 1e-9;

/**
 * 證交稅率（只在賣出時收）：個股 0.3%、ETF（00 開頭）0.1%、債券 ETF（00 開頭 B 結尾）免稅。
 * 對帳單註記「*表示交易稅為千分之一」的就是 ETF。
 */
export function taxRate(stockId: string): number {
  if (/^00\d+B$/.test(stockId)) return 0;
  return stockId.startsWith('00') ? 0.001 : 0.003;
}

/**
 * 手續費 = 成交金額 × 0.1425% × 折扣，無條件捨去，最低 minFee 元。
 * 2026-09-29 國泰對帳單驗證：成交金額 4,913 → 1.96 → 1 元。
 */
export function fee(amount: number, broker: BrokerSetting): number {
  if (amount <= 0) return 0;
  return Math.max(broker.minFee, Math.floor(amount * FEE_RATE * broker.feeDiscount + EPS));
}

/** 證交稅：無條件捨去 */
export function tax(amount: number, stockId: string): number {
  if (amount <= 0) return 0;
  return Math.floor(amount * taxRate(stockId) + EPS);
}

/** 成交金額 = 股數 × 價格，無條件捨去（例 44 × 111.68 = 4,913.92 → 4,913） */
export function tradeAmount(shares: number, price: number): number {
  return Math.floor(shares * price + EPS);
}

/**
 * 現值 = 現在賣掉實際拿到的錢 = 市值 − 賣出手續費 − 證交稅（跟券商 App 的「現值」一樣）。
 * 券商每一筆（一般、定期定額）分開算、各自捨去，再加總。
 */
export function netValue(
  shares: number,
  price: number,
  stockId: string,
  broker: BrokerSetting,
): { gross: number; fee: number; tax: number; net: number } {
  const gross = tradeAmount(shares, price);
  const f = fee(gross, broker);
  const t = tax(gross, stockId);
  return { gross, fee: f, tax: t, net: gross - f - t };
}

/**
 * 定期定額估算：扣款金額內買得到的最多整數股（成交金額＋手續費不超過扣款金額）。
 * 2026-09 實例：5,000 元、集買均價 111.68 → 44 股、成交金額 4,913、手續費 1，實付 4,914。
 * 券商集買均價跟收盤價不同，所以只是估算，要照對帳單確認。
 */
export function estimateDca(
  budget: number,
  price: number,
  broker: BrokerSetting,
): { shares: number; amount: number; fee: number } | null {
  if (price <= 0 || budget <= 0) return null;
  let shares = Math.floor(budget / price + EPS);
  while (shares > 0) {
    const amount = tradeAmount(shares, price);
    const f = fee(amount, broker);
    if (amount + f <= budget) return { shares, amount, fee: f };
    shares--;
  }
  return null;
}

/** 股利匯費（多數公司從現金股利扣 10 元） */
export const DIVIDEND_REMIT_FEE = 10;
/** 二代健保補充保費：單次股利（現金＋股票股利面額）達 2 萬元時扣 2.11% */
export const NHI_RATE = 0.0211;
export const NHI_THRESHOLD = 20000;

/**
 * 估算一次除權息會拿到多少（實際以存摺／集保為準）：
 * 現金 = 股數 × 每股現金（捨去）− 匯費 − 二代健保；股票 = 股數 × 每股配股（不足一股的零股公司會折現，這裡不算）。
 */
export function estimateDividend(
  sharesHeld: number,
  cashPerShare: number,
  stockPerShare: number,
): { gross: number; nhi: number; cash: number; stockShares: number } {
  const gross = Math.floor(sharesHeld * cashPerShare + 1e-9);
  const stockShares = Math.floor(sharesHeld * stockPerShare + 1e-9);
  const parValue = Math.floor(sharesHeld * stockPerShare * 10 + 1e-9);
  const nhi = gross + parValue >= NHI_THRESHOLD ? Math.floor((gross + parValue) * NHI_RATE) : 0;
  const cash = gross > 0 ? Math.max(0, gross - DIVIDEND_REMIT_FEE - nhi) : 0;
  return { gross, nhi, cash, stockShares };
}
