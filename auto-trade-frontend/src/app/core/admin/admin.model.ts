/** 對應後端 JobRunView */
export interface JobRun {
  id: number;
  jobKey: string;
  jobName: string;
  triggerType: 'SCHEDULED' | 'MANUAL';
  triggeredBy: string | null;
  /** QUEUED = 已送給 GitHub Actions、還沒開始 */
  status: 'QUEUED' | 'RUNNING' | 'SUCCESS' | 'FAILED';
  startedAt: string;
  finishedAt: string | null;
  message: string | null;
  /** 執行者：github-actions / render / local */
  runner: string | null;
}

/** 對應後端 JobView */
export interface Job {
  key: string;
  name: string;
  description: string;
  cron: string;
  defaultCron: string;
  enabled: boolean;
  running: boolean;
  nextRunAt: string | null;
  lastRun: JobRun | null;
  /** false = 排程時間寫在 GitHub Actions 的 workflow，後台不能改 */
  cronEditable: boolean;
}

export type WatchTier = 'FOCUS' | 'WATCH';

export const TIER_LABELS: Record<WatchTier, string> = {
  FOCUS: '重點觀察',
  WATCH: '一般觀察',
};

/** 對應後端 WatchStock */
export interface WatchStock {
  stockId: string;
  stockName: string | null;
  market: string | null;
  industry: string | null;
  tier: WatchTier;
  note: string | null;
  createdAt: string;
}

/** 對應後端 /api/admin/data-status 的一列 */
export interface DataStatus {
  dataset: string;
  row_count: number;
  first_date: string | null;
  last_date: string | null;
}

export const DATASET_LABELS: Partial<Record<string, string>> = {
  stock_daily: '個股日 K',
  index_daily: '指數日 K',
  stock_institutional: '個股三大法人',
  market_institutional: '大盤三大法人',
  stock_margin: '個股融資融券',
  market_margin: '大盤融資融券',
  stock_valuation: '本益比／淨值比',
  stock_shareholding: '外資持股',
  stock_short_balance: '融券／借券賣出餘額',
  hot_rank: '熱門股排行（前 100 名）',
  stock_dividend_result: '除權息結果',
  stock_revenue: '月營收',
  stock_news: '個股新聞',
  trading_day: '交易日曆',
};

export function marketLabel(market: string | null): string {
  if (market === 'twse') return '上市';
  if (market === 'tpex') return '上櫃';
  return market ?? '—';
}

const DAY_NAMES: Record<string, string> = {
  MON: '一',
  TUE: '二',
  WED: '三',
  THU: '四',
  FRI: '五',
  SAT: '六',
  SUN: '日',
};

/**
 * 把常見的排程設定（Spring cron：秒 分 時 日 月 星期）轉成白話
 * 看不懂的格式就原樣顯示
 */
export function describeCron(cron: string): string {
  if (cron === '-') return '只能手動執行';
  const parts = cron.trim().split(/\s+/);
  if (parts.length !== 6) return cron;
  const [sec, min, hour, dom, mon, dow] = parts;
  if (sec !== '0' || dom !== '*' || mon !== '*' || !/^\d+$/.test(min) || !/^[\d,]+$/.test(hour))
    return cron;
  const times = hour
    .split(',')
    .map((h) => `${h.padStart(2, '0')}:${min.padStart(2, '0')}`)
    .join('、');
  if (dow === '*') return `每天 ${times}`;
  if (dow === 'MON-FRI') return `週一至週五 ${times}`;
  if (DAY_NAMES[dow]) return `每週${DAY_NAMES[dow]} ${times}`;
  return cron;
}

/** 伺服器端（排程用）FinMind 狀態：排程執行時記下的最後用量與保險絲狀態；token 本身永遠不會回傳 */
export interface ServerFinmindStatus {
  used: number | null;
  limit: number | null;
  /** 用量記錄的時間 */
  checkedAt: string | null;
  /** 保險絲暫停呼叫 FinMind 到何時（沒暫停為 null） */
  pausedUntil: string | null;
  pauseReason: string | null;
}
