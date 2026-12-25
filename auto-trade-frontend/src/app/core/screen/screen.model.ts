/** 對應後端 ScreenEngine / ScreenService（/api/admin/screen） */

export type ScreenMethod = 'A' | 'B' | 'D' | 'E' | 'F';

export interface ScreenMetrics {
  stockId: string;
  /** 熱門榜名次（成交金額） */
  rank: number;
  market: 'twse' | 'tpex';
  /** 成交金額（元） */
  tradeValue: number;
  close: number | null;
  changePct: number | null;
  ma20: number | null;
  ma60: number | null;
  /** 距季線 %（還原價） */
  distQ: number | null;
  /** 季線斜率 %（MA60 跟 20 個交易日前比） */
  slopeQ: number | null;
  ret2m: number | null;
  excess2m: number | null;
  position: number | null;
  /** 6M 動能 %：一個月前的收盤跟六個月前比（跳過最近一個月） */
  mom6m?: number | null;
  /** 距一年高點 %（0 = 在高點，負的 = 比高點低多少） */
  fromHigh?: number | null;
}

export interface ScreenToday {
  date: string | null;
  rows: { name: string | null; metrics: ScreenMetrics }[];
  orders: Record<ScreenMethod, string[]>;
  rules: Record<ScreenMethod, string>;
}

export interface ScreenStat {
  n: number;
  avg: number;
  median: number;
  winRate: number;
}

export interface ScreenBacktest {
  horizon: number;
  start: string | null;
  end: string | null;
  days: number;
  entries: number;
  withMetrics: number;
  withForward: number;
  baseline: ScreenStat;
  index: ScreenStat;
  methods: {
    method: ScreenMethod;
    title: string;
    rule: string;
    tops: { k: number; days: number; picks: ScreenStat; beatRate: number }[];
  }[];
  daily: {
    date: string;
    baseline: number | null;
    a3: number | null;
    b3: number | null;
    d3: number | null;
    e3?: number | null;
    f3?: number | null;
    eligible: number;
  }[];
}
