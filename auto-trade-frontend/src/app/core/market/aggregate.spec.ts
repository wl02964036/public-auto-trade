import { aggregateBars } from './aggregate';
import { DailyBar } from './market.model';

const bar = (date: string, open: number, high: number, low: number, close: number): DailyBar => ({
  date,
  open,
  high,
  low,
  close,
  change: null,
  volume: 10,
  value: 100,
});

describe('aggregateBars', () => {
  const bars = [
    bar('2026-09-28', 10, 12, 9, 11), // 週一
    bar('2026-09-30', 11, 15, 10, 14),
    bar('2026-10-02', 14, 14, 8, 9), // 週五
    bar('2026-10-05', 9, 10, 7, 8), // 下週一
  ];

  it('keeps daily bars as they are', () => {
    expect(aggregateBars(bars, 'day')).toBe(bars);
  });

  it('merges a week: first open, last close, extreme high and low, summed volume', () => {
    const weeks = aggregateBars(bars, 'week');
    expect(weeks).toHaveLength(2);
    expect(weeks[0]).toMatchObject({
      date: '2026-10-02',
      open: 10,
      high: 15,
      low: 8,
      close: 9,
      volume: 30,
      value: 300,
    });
    expect(weeks[1]).toMatchObject({ date: '2026-10-05', change: -1 });
  });

  it('merges by calendar month', () => {
    const months = aggregateBars(bars, 'month');
    expect(months.map((m) => m.date)).toEqual(['2026-09-30', '2026-10-05']);
    expect(months[1]).toMatchObject({ open: 14, close: 8, high: 14, low: 7 });
  });
});
