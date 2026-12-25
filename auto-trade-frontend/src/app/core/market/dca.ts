import { BrokerSetting } from '../mystock/my-stock.model';
import { fee, tradeAmount } from '../mystock/fees';
import { DailyBar } from './market.model';

/** 二代健保補充保費：單次股利 ≥ 2 萬元扣 2.11% */
export const NHI_RATE = 0.0211;
export const NHI_THRESHOLD = 20000;
/** 前一天收盤 ÷ 參考價大於這個倍數，當作股票分割（例 0050 2025-06 一拆四） */
const SPLIT_FACTOR = 1.5;

export interface DcaInput {
  bars: DailyBar[];
  /** 每月扣款金額（含手續費） */
  amount: number;
  /** 每月幾號扣款（遇假日順延到下一個交易日） */
  day: number;
  /** 第一期從這天以後開始 */
  start: string;
  broker: BrokerSetting;
  /** 股利放回去下個月一起買 */
  reinvest: boolean;
}

export interface DcaBuy {
  date: string;
  price: number;
  shares: number;
  fee: number;
}

export interface DcaDividend {
  date: string;
  /** 每股（參考價推算：前一天收盤 − 參考價） */
  perShare: number;
  shares: number;
  /** 實拿（扣二代健保） */
  cash: number;
}

export interface DcaPoint {
  date: string;
  /** 市值＋還沒買的現金 */
  value: number;
  /** 累計投入本金 */
  invested: number;
}

export interface DcaResult {
  months: number;
  invested: number;
  shares: number;
  value: number;
  /** 還沒買出去的現金（扣款零頭、還沒再投入的股利） */
  cash: number;
  dividends: number;
  fees: number;
  profit: number;
  returnPct: number;
  /** 年化報酬（考慮每筆錢投入的時間，XIRR） */
  annualPct: number | null;
  /** 最慘的時候帳面虧多少（金額與占當時本金的 %） */
  worstLoss: number;
  worstLossPct: number;
  worstDate: string | null;
  buys: DcaBuy[];
  dividendList: DcaDividend[];
  splits: { date: string; factor: number }[];
  points: DcaPoint[];
  last: DailyBar;
}

/**
 * 定期定額回測。
 * - 每月 day 號（假日順延）用收盤價買，股數取整數（零股），剩下的錢留到下個月。
 * - 除權息從日 K 推算：前一天收盤 + 漲跌 ≠ 今天收盤，差額就是參考價調整（股利）。
 *   倍數很大（> 1.5）當作分割，股數乘上倍數；其他當作現金股利（除權當作等值現金），發放日以除息日計。
 * - 股利扣二代健保（單次 ≥ 2 萬元 2.11%）；reinvest 時放回下個月一起買，否則另外累計。
 */
export function dcaBacktest(input: DcaInput): DcaResult | null {
  const bars = input.bars.filter((b) => b.close > 0).sort((a, b) => a.date.localeCompare(b.date));
  if (!bars.length || input.amount <= 0) return null;
  let cash = 0;
  let pendingDiv = 0;
  let shares = 0;
  let invested = 0;
  let dividends = 0;
  let fees = 0;
  let worstLoss = 0;
  let worstLossPct = 0;
  let worstDate: string | null = null;
  const buys: DcaBuy[] = [];
  const dividendList: DcaDividend[] = [];
  const splits: { date: string; factor: number }[] = [];
  const points: DcaPoint[] = [];
  const flows: { date: string; amount: number }[] = [];
  let nextMonth = firstMonth(input.start, input.day);

  for (let i = 0; i < bars.length; i++) {
    const b = bars[i];
    const prev = i > 0 ? bars[i - 1] : null;
    // 除權息、分割
    if (prev && b.change !== null && shares > 0) {
      const ref = round4(b.close - b.change);
      if (ref > 0 && prev.close - ref > Math.max(0.005, prev.close * 0.0005)) {
        const factor = prev.close / ref;
        if (factor > SPLIT_FACTOR) {
          const f = Math.round(factor);
          shares *= f;
          splits.push({ date: b.date, factor: f });
        } else {
          const perShare = round4(prev.close - ref);
          const gross = Math.floor(shares * perShare);
          const net = gross >= NHI_THRESHOLD ? gross - Math.floor(gross * NHI_RATE) : gross;
          dividends += net;
          dividendList.push({ date: b.date, perShare, shares, cash: net });
          if (input.reinvest) pendingDiv += net;
        }
      }
    }
    // 扣款日（含順延）
    if (b.date >= nextMonth.date && b.date >= input.start) {
      cash += input.amount + pendingDiv;
      pendingDiv = 0;
      invested += input.amount;
      flows.push({ date: b.date, amount: -input.amount });
      const n = maxShares(cash, b.close, input.broker);
      if (n > 0) {
        const amt = tradeAmount(n, b.close);
        const f = fee(amt, input.broker);
        cash -= amt + f;
        fees += f;
        shares += n;
        buys.push({ date: b.date, price: b.close, shares: n, fee: f });
      }
      nextMonth = followingMonth(nextMonth, input.day);
    }
    if (invested > 0) {
      const value = Math.round(shares * b.close + cash + pendingDiv);
      points.push({ date: b.date, value, invested });
      const loss = value - invested;
      if (loss < worstLoss) {
        worstLoss = loss;
        worstLossPct = (loss / invested) * 100;
        worstDate = b.date;
      }
    }
  }
  if (invested === 0) return null;
  const last = bars[bars.length - 1];
  const value = Math.round(shares * last.close + cash + pendingDiv);
  const outside = input.reinvest ? 0 : dividends;
  const total = value + outside;
  flows.push({ date: last.date, amount: total });
  return {
    months: buys.length ? flows.length - 1 : 0,
    invested,
    shares,
    value: total,
    cash: Math.round(cash + pendingDiv),
    dividends,
    fees,
    profit: total - invested,
    returnPct: ((total - invested) / invested) * 100,
    annualPct: xirr(flows),
    worstLoss,
    worstLossPct,
    worstDate,
    buys,
    dividendList,
    splits,
    points,
    last,
  };
}

/** 錢夠買幾股（含手續費） */
function maxShares(cash: number, price: number, broker: BrokerSetting): number {
  let n = Math.floor(cash / price);
  while (n > 0 && tradeAmount(n, price) + fee(tradeAmount(n, price), broker) > cash) n--;
  return n;
}

interface MonthSlot {
  y: number;
  m: number;
  date: string;
}

function slot(y: number, m: number, day: number): MonthSlot {
  const last = new Date(Date.UTC(y, m, 0)).getUTCDate();
  const d = Math.min(day, last);
  return { y, m, date: `${y}-${String(m).padStart(2, '0')}-${String(d).padStart(2, '0')}` };
}

function firstMonth(start: string, day: number): MonthSlot {
  const [y, m] = start.split('-').map(Number);
  const s = slot(y, m, day);
  return s.date >= start ? s : followingMonth(s, day);
}

function followingMonth(s: MonthSlot, day: number): MonthSlot {
  return s.m === 12 ? slot(s.y + 1, 1, day) : slot(s.y, s.m + 1, day);
}

const round4 = (v: number) => Math.round(v * 1e4) / 1e4;

/** 年化報酬（XIRR，二分法）；期間不到一個月不算 */
export function xirr(flows: { date: string; amount: number }[]): number | null {
  if (flows.length < 2) return null;
  const t0 = Date.parse(flows[0].date);
  const years = flows.map((f) => (Date.parse(f.date) - t0) / (365.25 * 86400000));
  if (years[years.length - 1] < 30 / 365) return null;
  const npv = (r: number) => flows.reduce((s, f, i) => s + f.amount / Math.pow(1 + r, years[i]), 0);
  let lo = -0.99;
  let hi = 10;
  if (npv(lo) * npv(hi) > 0) return null;
  for (let k = 0; k < 200; k++) {
    const mid = (lo + hi) / 2;
    if (npv(lo) * npv(mid) <= 0) hi = mid;
    else lo = mid;
  }
  return ((lo + hi) / 2) * 100;
}
