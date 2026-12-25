import { DailyBar } from './market.model';

export type BarInterval = 'day' | 'week' | 'month';

/**
 * 日 K 合併成週 K／月 K：開盤取第一天、收盤取最後一天、最高最低取區間極值、量與金額加總。
 * 日期用區間內最後一個交易日（圖上就標在那一天）。
 */
export function aggregateBars(bars: DailyBar[], interval: BarInterval): DailyBar[] {
  if (interval === 'day') return bars;
  const groups = new Map<string, DailyBar[]>();
  for (const b of bars) {
    const key = interval === 'month' ? b.date.slice(0, 7) : weekKey(b.date);
    const list = groups.get(key);
    if (list) list.push(b);
    else groups.set(key, [b]);
  }
  const out: DailyBar[] = [];
  for (const list of groups.values()) {
    const first = list[0];
    const last = list[list.length - 1];
    const prevClose = out.length ? out[out.length - 1].close : null;
    out.push({
      date: last.date,
      open: first.open,
      high: Math.max(...list.map((b) => b.high)),
      low: Math.min(...list.map((b) => b.low)),
      close: last.close,
      change: prevClose === null ? null : last.close - prevClose,
      volume: sum(list.map((b) => b.volume)),
      value: sum(list.map((b) => b.value)),
    });
  }
  return out;
}

/** 那一週星期一的日期（YYYY-MM-DD），用 UTC 計算避免時區影響 */
function weekKey(date: string): string {
  const d = new Date(`${date}T00:00:00Z`);
  const day = d.getUTCDay() || 7;
  d.setUTCDate(d.getUTCDate() - day + 1);
  return d.toISOString().slice(0, 10);
}

function sum(values: (number | null)[]): number | null {
  const nums = values.filter((v): v is number => v !== null);
  return nums.length ? nums.reduce((a, b) => a + b, 0) : null;
}
