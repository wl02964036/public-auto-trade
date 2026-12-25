import { NHI_RATE, NHI_THRESHOLD } from '../market/dca';

export type EventKind =
  | 'EX_DIVIDEND'
  | 'EX_RIGHT'
  | 'DIV_PAY'
  | 'CONFERENCE'
  | 'REVENUE'
  | 'FINANCIAL'
  | 'HOLIDAY'
  | 'FOMC'
  | 'US_CPI'
  | 'CBC'
  | 'ELECTION';

export interface MarketEventRow {
  date: string;
  kind: EventKind;
  stockId: string | null;
  name: string | null;
  title: string;
  detail: string | null;
  amount: number | null;
  time: string | null;
  source: string;
  url: string | null;
  held?: boolean;
  shares?: number;
  mine?: boolean;
  watch?: boolean;
}

export interface EventsResponse {
  from: string;
  to: string;
  updatedAt: string | null;
  events: MarketEventRow[];
}

export const EVENT_LABELS: Record<EventKind, string> = {
  EX_DIVIDEND: '除息',
  EX_RIGHT: '除權',
  DIV_PAY: '股利入帳',
  CONFERENCE: '法說會',
  REVENUE: '月營收',
  FINANCIAL: '財報',
  HOLIDAY: '休市',
  FOMC: 'FOMC',
  US_CPI: '美國 CPI',
  CBC: '央行',
  ELECTION: '選舉',
};

/** 標籤顏色分組：股利（綠）、公司（藍）、總經（紫）、法規與休市（灰） */
export function eventGroup(kind: EventKind): 'dividend' | 'company' | 'macro' | 'rule' {
  switch (kind) {
    case 'EX_DIVIDEND':
    case 'EX_RIGHT':
    case 'DIV_PAY':
      return 'dividend';
    case 'CONFERENCE':
      return 'company';
    case 'FOMC':
    case 'US_CPI':
    case 'CBC':
    case 'ELECTION':
      return 'macro';
    default:
      return 'rule';
  }
}

export type EventFilter = 'all' | 'held' | 'mine' | 'watch' | 'macro';

export function matchesFilter(e: MarketEventRow, filter: EventFilter): boolean {
  switch (filter) {
    case 'all':
      return true;
    case 'held':
      return !!e.held;
    case 'mine':
      return !!e.mine || !!e.held;
    case 'watch':
      return !!e.watch;
    case 'macro':
      return !e.stockId;
  }
}

export interface EventDay {
  date: string;
  weekday: string;
  events: MarketEventRow[];
}

const WEEKDAYS = ['日', '一', '二', '三', '四', '五', '六'];

export function groupByDay(events: MarketEventRow[]): EventDay[] {
  const out: EventDay[] = [];
  for (const e of events) {
    const last = out[out.length - 1];
    if (last && last.date === e.date) last.events.push(e);
    else
      out.push({
        date: e.date,
        weekday: WEEKDAYS[new Date(e.date + 'T00:00:00Z').getUTCDay()],
        events: [e],
      });
  }
  return out;
}

export interface DividendCash {
  date: string;
  stockId: string;
  name: string | null;
  shares: number;
  perShare: number;
  /** 預估實拿：股數 × 每股，單次 ≥ 2 萬扣二代健保 2.11%（匯費另計） */
  cash: number;
  /** true = 發放日；false = 只知道除息日（發放日還沒公布） */
  paid: boolean;
}

/**
 * 持股接下來會領到的現金股利：有發放日的用發放日，沒有的用除息日（標示「發放日未定」）。
 * 用現在的股數估，除息前買賣會不一樣。
 */
export function dividendCashFlow(events: MarketEventRow[], today: string): DividendCash[] {
  const pays = events.filter((e) => e.kind === 'DIV_PAY' && e.held && e.stockId && e.amount);
  const paidStocks = new Set(pays.map((e) => e.stockId + '|' + e.amount));
  const ex = events.filter(
    (e) =>
      e.kind === 'EX_DIVIDEND' &&
      e.held &&
      e.stockId &&
      e.amount &&
      e.date >= today &&
      !paidStocks.has(e.stockId + '|' + e.amount),
  );
  return [...pays.filter((e) => e.date >= today), ...ex]
    .map((e) => {
      const shares = e.shares ?? 0;
      const gross = Math.floor(shares * (e.amount ?? 0));
      const cash = gross >= NHI_THRESHOLD ? gross - Math.floor(gross * NHI_RATE) : gross;
      return {
        date: e.date,
        stockId: e.stockId!,
        name: e.name,
        shares,
        perShare: e.amount ?? 0,
        cash,
        paid: e.kind === 'DIV_PAY',
      };
    })
    .sort((a, b) => a.date.localeCompare(b.date));
}
