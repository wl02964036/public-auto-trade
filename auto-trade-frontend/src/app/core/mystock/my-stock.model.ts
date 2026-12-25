export type LotKind = 'NORMAL' | 'DCA';
export type Side = 'BUY' | 'SELL';
export type TradeStatus = 'PENDING' | 'CONFIRMED';

export const LOT_LABELS: Record<LotKind, string> = { NORMAL: '一般', DCA: '定期定額' };
export const SIDE_LABELS: Record<Side, string> = { BUY: '買進', SELL: '賣出' };

/** 一筆持股：股數與買進實付總成本（成交金額＋手續費），對應券商 App 的「總股數」「成本」 */
export interface Lot {
  kind: LotKind;
  shares: number;
  cost: number;
}

export interface DcaPlan {
  amount: number;
  dayOfMonth: number;
}

/** 一檔自選股（後端 /api/me/stocks，只有本人看得到） */
export interface UserStock {
  stockId: string;
  note: string | null;
  createdAt: string;
  lots: Lot[];
  dca: DcaPlan | null;
}

export interface Trade {
  id: number;
  stockId: string;
  kind: LotKind;
  side: Side;
  tradeDate: string;
  shares: number;
  /** 成交金額（元） */
  amount: number;
  fee: number;
  tax: number;
  status: TradeStatus;
  planPeriod: string | null;
  /** 賣出的已實現損益（平均成本法） */
  realized: number | null;
  createdAt: string;
}

export interface NewTrade {
  stockId: string;
  kind: LotKind;
  side: Side;
  tradeDate: string;
  shares: number;
  amount: number;
  fee: number;
  tax: number;
  status?: TradeStatus;
  planPeriod?: string;
}

export type BrokerId = 'CATHAY' | 'CUSTOM';

export interface BrokerSetting {
  broker: BrokerId;
  /** 手續費折扣，例如 0.28 = 2.8 折 */
  feeDiscount: number;
  /** 最低手續費（元） */
  minFee: number;
}

/** 國泰：2026-09 對帳單載明「一般台股電子交易手續費 2.8 折（日折），最低手續費 1 元起」 */
export const CATHAY: BrokerSetting = { broker: 'CATHAY', feeDiscount: 0.28, minFee: 1 };

/** 除權息紀錄（PENDING = 依股利政策預填的估算，CONFIRMED = 照存摺／集保實際入帳） */
export interface Dividend {
  id: number;
  stockId: string;
  exDate: string;
  payDate: string | null;
  sharesHeld: number;
  cashPerShare: number;
  /** 每股配幾股（股票股利 元 ÷ 10） */
  stockPerShare: number;
  /** 實際入帳的現金（扣匯費、二代健保後） */
  cashAmount: number;
  stockShares: number;
  lotKind: LotKind;
  status: TradeStatus;
  createdAt: string;
}

export interface NewDividend {
  stockId: string;
  exDate: string;
  payDate: string | null;
  sharesHeld: number;
  cashPerShare: number;
  stockPerShare: number;
  cashAmount: number;
  stockShares: number;
  lotKind: LotKind;
  status: TradeStatus;
}
