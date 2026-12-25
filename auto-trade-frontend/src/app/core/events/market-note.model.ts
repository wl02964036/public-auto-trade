/** 市場大事（管理員記的；AI 查的要確認後才生效） */
export type MarketNoteStatus = 'RESEARCHING' | 'PENDING' | 'ACTIVE' | 'FAILED';

export interface MarketNote {
  id: number;
  /** 管理員請 AI 查時打的那一句話 */
  query: string | null;
  eventDate: string | null;
  title: string | null;
  detail: string | null;
  validUntil: string | null;
  sources: { title: string; url: string }[];
  status: MarketNoteStatus;
  aiComment: string | null;
  createdAt: string;
  confirmedAt: string | null;
}

export interface MarketNoteInput {
  eventDate: string;
  title: string;
  detail: string | null;
  validUntil: string | null;
}

/** 畫面上的狀態：生效中的再分「使用中」與「已過期」 */
export function noteState(n: MarketNote, today: string): 'researching' | 'pending' | 'failed' | 'active' | 'expired' {
  switch (n.status) {
    case 'RESEARCHING':
      return 'researching';
    case 'PENDING':
      return 'pending';
    case 'FAILED':
      return 'failed';
    default:
      return n.validUntil !== null && n.validUntil < today ? 'expired' : 'active';
  }
}

export const NOTE_STATE_LABELS = {
  researching: 'AI 查詢中',
  pending: '待確認',
  failed: '查不到',
  active: 'AI 參考中',
  expired: '已過期',
} as const;

/** yyyy-mm-dd 加幾天 */
export function addDays(date: string, days: number): string {
  const d = new Date(`${date}T12:00:00Z`);
  d.setUTCDate(d.getUTCDate() + days);
  return d.toISOString().slice(0, 10);
}
