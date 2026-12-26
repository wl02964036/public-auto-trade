/** AI 分析師的資料包（後端 /api/admin/analyst/pack）；數字都由後端算好，AI 只讀不算 */
export interface AnalystPack {
  dataDate: string | null;
  generatedAt: string;
  error?: string;
  market?: {
    taiex?: IndexDay;
    tpex?: IndexDay;
    institutionalYi: Record<string, number> | null;
    institutionalDate: string | null;
  };
  portfolio?: {
    budget: number | null;
    holdingCost: number;
    holdingValue: number;
    available: number | null;
    broker: { name: string; feeDiscount: number; minFee: number };
  };
  stocks?: PackStock[];
  global?: Record<string, GlobalSeries>;
  usNews?: { note: string; market: UsNewsItem[]; company: Record<string, UsNewsItem[]> };
}

/** 海外行情：rows 由新到舊；settled=false 是 Yahoo 暫定值 */
export interface GlobalSeries {
  name: string;
  note?: string;
  rows: GlobalRow[];
}

export interface GlobalRow {
  date: string;
  close: number;
  changePct: number | null;
  source: 'yahoo' | 'fred' | 'ecos';
  settled: boolean;
}

export interface IndexDay {
  date: string;
  close: number;
  change: number | null;
  changePct: number | null;
  turnoverYi: number | null;
}

export interface Zone {
  low: number;
  high: number;
  share: number;
}

export interface PackStock {
  stockId: string;
  name?: string;
  market?: string;
  industry?: string;
  etf: boolean;
  note?: string | null;
  date?: string;
  close?: number;
  change?: number | null;
  changePct?: number | null;
  nextLimitUp?: number;
  nextLimitDown?: number;
  adjustedDays?: number;
  ma20?: number | null;
  ma60?: number | null;
  weeklyMa20?: number | null;
  distMa20Pct?: number | null;
  distWeeklyMa20Pct?: number | null;
  ma20OrderPrice?: number | null;
  weeklyMa20OrderPrice?: number | null;
  volumeRatio?: number | null;
  high60?: number;
  low60?: number;
  volumeZones?: { above: Zone[]; below: Zone[] };
  institutional?: {
    today: Record<string, number> | null;
    sum5: Record<string, number> | null;
    sum20: Record<string, number> | null;
    foreignStreak: number;
  };
  margin?: {
    marginBalance: number | null;
    shortBalance: number | null;
    marginChange1?: number | null;
    marginChange5?: number | null;
  };
  valuation?: { per: number | null; pbr: number | null; dividendYield: number | null };
  revenue?: { month: string; revenueYi: number; momPct?: number; yoyPct?: number };
  /** 近 5 季（新到舊），單季數字 */
  financials?: FinancialQuarter[];
  news: { time: string; title: string; source: string | null; link: string }[];
  completeness: Record<string, string | null>;
  missing: string[];
  canSuggestBuy: boolean;
  dca?: { amount: number; dayOfMonth: number };
  holding?: {
    shares: number;
    cost: number;
    value: number | null;
    pnl: number | null;
    pnlPct: number | null;
    lots: { kind: string; shares: number; cost: number; value?: number }[];
  };
}

export interface FinancialQuarter {
  quarter: string;
  revenueYi: number | null;
  eps: number | null;
  grossMarginPct: number | null;
  operatingMarginPct: number | null;
  netMarginPct: number | null;
  revenueYoYPct?: number | null;
  epsYoYPct?: number | null;
  /** 第 4 季原本是全年累計，已扣掉前三季 */
  q4Derived?: boolean;
}

/** 報告列表的一列 */
export type ReportKind = 'POSTMARKET' | 'PREMARKET' | 'WEEKLY';

export interface ReportSummary {
  id: number;
  kind: ReportKind;
  /** 資料的基準日（盤前報告是前一個交易日的收盤） */
  dataDate: string;
  /** 盤前報告要用的交易日（基準日的下一個交易日）；其他報告是 null */
  forDate?: string | null;
  status: 'PUBLISHED' | 'REJECTED' | 'SUPERSEDED';
  model: string | null;
  headline: string | null;
  createdAt: string;
  calls: number;
  rejected: number;
}

export type CallAction = 'BUY' | 'ADD' | 'HOLD' | 'REDUCE' | 'SELL' | 'WATCH' | 'AVOID';
export type CallOutcome = 'PENDING' | 'WIN' | 'LOSS' | 'FLAT' | 'UNFILLED' | 'NA';

export const ACTION_LABELS: Record<CallAction, string> = {
  BUY: '買進',
  ADD: '加碼',
  HOLD: '續抱',
  REDUCE: '減碼',
  SELL: '賣出',
  WATCH: '觀察',
  AVOID: '避開',
};

export const OUTCOME_LABELS: Record<CallOutcome, string> = {
  PENDING: '期間內',
  WIN: '對',
  LOSS: '錯',
  FLAT: '平',
  UNFILLED: '未成交',
  NA: '不計分',
};

export interface AnalystCall {
  id: number;
  stockId: string;
  name?: string | null;
  action: CallAction;
  pick: boolean;
  baseClose: number;
  entryPrice: number | null;
  targetPrice: number | null;
  stopPrice: number | null;
  shares: number | null;
  horizonDays: number;
  confidence: number | null;
  rationale: string;
  conditions: string | null;
  outcome: CallOutcome;
  ret5d: number | null;
  ret10d: number | null;
  ret20d: number | null;
  tradeRet: number | null;
  active: boolean;
  plan?: PositionPlan | null;
  /** 持股角色：核心（長期、定期定額）／衛星（分批進出） */
  role?: CallRole | null;
  /** 分批賣出：到目標價先賣一部分，其餘用移動停損 */
  exit?: ExitPlan | null;
  /** 寫報告時管理員這檔的持股股數與每股均價（含定期定額；2026-10-30 起才有） */
  heldShares?: number | null;
  avgCost?: number | null;
}

export type CallRole = 'CORE' | 'SATELLITE';

export const ROLE_LABELS: Record<CallRole, string> = { CORE: '核心', SATELLITE: '衛星' };

export interface ExitPlan {
  targetPrice: number | null;
  targetShares: number | null;
  trailingPct: number;
  note: string | null;
}

/** 分批買進計畫（程式驗證過的） */
export interface PositionPlan {
  stockId: string;
  totalShares: number;
  stopPrice: number;
  since: string;
  tranches: { shares: number; price: number | null; condition: string | null; done: boolean }[];
  /** 上次重新評估的基準日（第一批 3 個交易日沒買到就要重新評估） */
  reviewedAt?: string | null;
  review?: string | null;
}

/** AI 寫的報告內容（只列頁面會顯示的欄位） */
export interface ReportContent {
  headline?: string;
  market?: { review?: string; outlook?: string; warnings?: string[] };
  stocks?: { stockId: string; review?: string; warnings?: string[] }[];
  allocation?: { summary?: string };
  reflection?: string;
  usNewsImpact?: { changed?: boolean; detail?: string };
  sources?: { title?: string; url?: string }[];
  simOrders?: ReportSimOrder[] | null;
  simPlan?: string;
  /** 每週反省（kind = WEEKLY） */
  weekly?: {
    summary?: string;
    scorecard?: string;
    good?: string[];
    bad?: string[];
    simReview?: string;
    followUp?: string;
    adjustments?: string[];
    watchNextWeek?: string[];
  };
}

export interface ReportDetail extends Omit<ReportSummary, 'headline' | 'calls' | 'rejected'> {
  content: ReportContent;
  validation: string[];
  calls: AnalystCall[];
}

export interface Lesson {
  id: number;
  reportId: number | null;
  kind: 'NOTE' | 'RULE';
  text: string;
  evidence: string | null;
  sampleSize: number | null;
  status: 'ACTIVE' | 'PROPOSED' | 'APPROVED' | 'REJECTED' | 'RETIRED';
  createdAt: string;
  decidedAt: string | null;
}

/** 還在期間內的觀察（AI 關注中） */
export interface WatchingCall {
  stockId: string;
  name: string | null;
  dataDate: string;
  baseClose: number;
  horizonDays: number;
  conditions: string | null;
  rationale: string;
}

/** 今日推薦（後端 /api/admin/analyst/today） */
/** 上一份報告某檔的判斷（今天頁標「跟上一份一樣」用） */
export interface PreviousCall {
  stockId: string;
  action: CallAction;
  entryPrice: number | null;
  shares: number | null;
}

export interface AnalystToday {
  report: ReportDetail | null;
  /** 上一份報告每檔的判斷（key = 股票代號） */
  previous?: Record<string, PreviousCall>;
  watching: WatchingCall[];
  totals: { decided: number; win: number; loss: number; pending: number; avgTradeRet: number | null };
  pendingRules: number;
}

/** 美股新聞（finnhub 原文，時間是台北時間） */
export interface UsNewsItem {
  time: string;
  source: string | null;
  title: string;
  summary: string | null;
  url: string;
}

/** AI 對話的一則問答 */
export interface ChatMessage {
  id: number;
  question: string;
  answer: string | null;
  status: 'QUEUED' | 'DONE' | 'FAILED';
  error: string | null;
  createdAt: string;
  answeredAt: string | null;
}

/** AI 帳戶（AI 自己管的 30 萬模擬帳戶） */
export interface SimHolding {
  stockId: string;
  name: string | null;
  shares: number;
  cost: number;
  avgCost: number;
  close: number | null;
  value?: number;
  pnl?: number;
  pnlPct?: number | null;
}

export type SimOrderStatus = 'OPEN' | 'FILLED' | 'EXPIRED' | 'REPLACED';

export interface SimOrder {
  id: number;
  baseDate: string;
  stockId: string;
  name: string | null;
  side: 'BUY' | 'SELL';
  type: 'LIMIT' | 'OPEN';
  price: number | null;
  shares: number;
  reason: string | null;
  status: SimOrderStatus;
  tradeDate: string | null;
  fillPrice: number | null;
  amount: number | null;
  fee: number | null;
  tax: number | null;
  note: string | null;
  reportId: number | null;
}

export interface SimNav {
  date: string;
  cash: number;
  marketValue: number;
  total: number;
  benchmarkValue: number | null;
}

export interface SimAccount {
  /** 還沒開戶時後端只回 { opened: false } */
  opened?: false;
  startDate: string;
  startCash: number;
  cash: number;
  marketValue: number;
  total: number;
  returnPct: number;
  benchmark: { stockId: string; value: number | null; returnPct: number | null };
  broker: { feeDiscount: number; minFee: number };
  holdings: SimHolding[];
  openOrders: SimOrder[];
  recentOrders: SimOrder[];
  nav: SimNav[];
  plans?: PositionPlan[];
  /** 影子帳戶：開戶時複製管理員的一般持股與可投入 */
  mirror?: boolean;
  /** 影子帳戶：管理員自己的帳戶（一般持股＋可投入）同期報酬 */
  owner?: { date: string | null; total: number | null; returnPct: number | null } | null;
  /** 累積報酬率走勢（%，時間加權） */
  curve?: { date: string; ai: number | null; benchmark: number | null; owner?: number | null; solo?: number | null }[];
  /** 辯論帳戶才有：原本 AI 帳戶從辯論帳戶開戶日起算的報酬 */
  soloReturnPct?: number | null;
}

/** 多空辯論：列表 */
export interface DebateSummary {
  id: number;
  dataDate: string;
  headline: string;
  items: number;
  orders: number;
}

export interface DebateItem {
  stockId: string;
  name: string | null;
  /** 辯論帳戶持股與 0050／管理員持股（只給意見）／候選 */
  group: 'SIM' | 'MINE' | 'CANDIDATE';
  close: number | null;
  changePct: number | null;
  bull: string[];
  bear: string[];
  bullReply: string;
  bearReply: string;
  side: 'BULL' | 'BEAR';
  stance: 'BUY' | 'HOLD' | 'SELL' | 'WAIT';
  confidence: number | null;
  key: string;
  wrongIf: string;
  /** 理由沒變、沿用上一篇 */
  carried: boolean;
}

export interface DebateDetail {
  id: number;
  dataDate: string;
  createdAt: string;
  content: {
    headline: string;
    market: { bull?: string; bear?: string; verdict?: string; sentiment?: string };
    items: DebateItem[];
    simNote: string;
    orders: (ReportSimOrder & { name: string | null })[];
  };
  simPlans: PositionPlan[];
  /** 程式把關拿掉的東西與原因 */
  problems: string[];
}

/** 報告裡 AI 帳戶的掛單（AI 寫的原文） */
export interface ReportSimOrder {
  stockId: string;
  side: 'BUY' | 'SELL';
  type?: 'LIMIT' | 'OPEN';
  price?: number | null;
  shares: number;
  reason?: string;
}

/** 「今天」首頁摘要（後端 /api/admin/analyst/overview） */
export interface OverviewIndex {
  date: string;
  close: number;
  change: number | null;
  changePct: number | null;
}

export interface OverviewHolding {
  stockId: string;
  name: string | null;
  close: number | null;
  change: number | null;
  changePct: number | null;
  shares: number;
  cost: number;
  value: number | null;
  pnl: number | null;
  pnlPct: number | null;
}

export interface AnalystOverview {
  dataDate: string | null;
  market?: {
    taiex?: OverviewIndex;
    tpex?: OverviewIndex;
    institutionalYi?: { foreign?: number; trust?: number; dealer?: number } | null;
  };
  portfolio?: {
    budget: number | null;
    holdingCost: number;
    holdingValue: number;
    available: number | null;
    plans?: PositionPlan[];
  };
  holdings: OverviewHolding[];
  sim: {
    total: number;
    returnPct: number;
    benchmark: { stockId: string; value: number | null; returnPct: number | null };
    openOrders: number;
    holdings: number;
  } | null;
}

/** AI 成績單（/api/admin/analyst/scorecard） */
export interface ScoreRow {
  key?: string | number;
  decided: number;
  win: number;
  loss: number;
  flat: number;
  unfilled: number;
  pending: number;
  winRate: number | null;
  avgTradeRet: number | null;
  avgRet5d: number | null;
  avgRet20d: number | null;
  /** 跟同期 0050 比（扣掉大盤漲跌） */
  relWin?: number;
  relLoss?: number;
  relFlat?: number;
  relWinRate?: number | null;
  avgExcess5d?: number | null;
}

/** 長期評分的一組（核心／衛星）：約 3 個月、6 個月後的漲跌（還原除權息） */
export interface LongTermGroup {
  key: 'CORE' | 'SATELLITE';
  decided: number;
  pending: number;
  win: number;
  loss: number;
  flat: number;
  winRate: number | null;
  avgRet: number | null;
  relWin: number;
  relLoss: number;
  relFlat: number;
  relWinRate: number | null;
  avgExcess: number | null;
  /** 還在等的判斷裡最早的一筆（基準日） */
  oldestPending: string | null;
}

export interface Scorecard {
  minSample: number;
  /** 長期評分：只有成績單頁有，AI 看不到 */
  longTerm?: { horizons: { days: number; groups: LongTermGroup[] }[] };
  calls: {
    total: ScoreRow;
    byAction: ScoreRow[];
    byConfidence: ScoreRow[];
    byKind: ScoreRow[];
    picks: ScoreRow;
    monthly: ScoreRow[];
    recent: {
      stockId: string;
      name: string | null;
      action: CallAction;
      pick: boolean;
      kind: 'POSTMARKET' | 'PREMARKET';
      dataDate: string;
      confidence: number | null;
      horizonDays: number;
      outcome: CallOutcome;
      tradeRet: number | null;
      ret5d: number | null;
      ret20d: number | null;
      relOutcome?: CallOutcome | 'NA' | null;
      benchRet5d?: number | null;
    }[];
  };
  sim: {
    opened: boolean;
    startDate?: string;
    startCash?: number;
    days?: number;
    returnPct?: number | null;
    benchmarkReturnPct?: number | null;
    maxDrawdownPct?: number | null;
    benchmarkMaxDrawdownPct?: number | null;
    comparedDays?: number;
    beatDays?: number;
    orders?: { buys: number; sells: number; expired: number; costs: number };
  };
}

/** 報告顯示的日期：盤前報告用它要用的那天（例：週五收盤寫的盤前報告顯示週一） */
export function reportDate(r: { dataDate: string; forDate?: string | null }): string {
  return r.forDate ?? r.dataDate;
}
