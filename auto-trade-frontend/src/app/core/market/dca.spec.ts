import { describe, expect, it } from 'vitest';

import { CATHAY } from '../mystock/my-stock.model';
import { dcaBacktest, xirr } from './dca';
import { DailyBar } from './market.model';

function bar(date: string, close: number, change: number | null): DailyBar {
  return { date, open: close, high: close, low: close, close, change, volume: 0, value: 0 };
}

describe('dcaBacktest', () => {
  it('buys on the day (next trading day on holidays), keeps the remainder and counts fees', () => {
    const bars = [
      bar('2026-01-02', 100, 0),
      bar('2026-01-06', 100, 0), // 5 號是週一沒資料 → 6 號買
      bar('2026-02-05', 110, 10),
      bar('2026-03-05', 100, -10),
    ];
    const r = dcaBacktest({ bars, amount: 5000, day: 5, start: '2026-01-01', broker: CATHAY, reinvest: true })!;
    expect(r.buys.map((b) => b.date)).toEqual(['2026-01-06', '2026-02-05', '2026-03-05']);
    // 1 月：49 股 4,900 + 手續費 1；剩 99
    expect(r.buys[0]).toMatchObject({ shares: 49, fee: 1 });
    // 2 月：5,099 → 46 股 × 110 = 5,060 + 2
    expect(r.buys[1].shares).toBe(46);
    expect(r.invested).toBe(15000);
    expect(r.fees).toBe(4); // 2 月 5,060 × 0.1425% × 0.28 = 2.02 → 2
    expect(r.value).toBe(r.shares * 100 + r.cash);
    expect(r.dividends).toBe(0);
  });

  it('turns a reference-price gap into a dividend and a big gap into a split', () => {
    const bars = [
      bar('2026-01-05', 100, 0),
      // 除息 3 元：參考價 97，收 98（漲 1）
      bar('2026-01-06', 98, 1),
      // 一拆四：參考價 24.5，收 24.5
      bar('2026-01-07', 24.5, 0),
    ];
    const r = dcaBacktest({ bars, amount: 10000, day: 5, start: '2026-01-01', broker: CATHAY, reinvest: false })!;
    expect(r.buys[0].shares).toBe(99);
    expect(r.dividendList).toEqual([{ date: '2026-01-06', perShare: 3, shares: 99, cash: 297 }]);
    expect(r.splits).toEqual([{ date: '2026-01-07', factor: 4 }]);
    expect(r.shares).toBe(396);
    // 沒有再投入：股利另外算在總值裡
    expect(r.value).toBe(Math.round(396 * 24.5 + r.cash) + 297);
  });

  it('takes the 2.11% health premium from a single dividend of 20,000 or more', () => {
    const bars = [bar('2026-01-05', 10, 0), bar('2026-01-06', 8, 0)];
    const r = dcaBacktest({ bars, amount: 200000, day: 5, start: '2026-01-01', broker: CATHAY, reinvest: true })!;
    const d = r.dividendList[0];
    expect(d.perShare).toBe(2);
    expect(d.cash).toBe(d.shares * 2 - Math.floor(d.shares * 2 * 0.0211));
  });

  it('tracks the worst paper loss', () => {
    const bars = [bar('2026-01-05', 100, 0), bar('2026-01-20', 80, -20), bar('2026-02-05', 120, 40)];
    const r = dcaBacktest({ bars, amount: 10000, day: 5, start: '2026-01-01', broker: CATHAY, reinvest: true })!;
    expect(r.worstDate).toBe('2026-01-20');
    expect(r.worstLossPct).toBeLessThan(-19);
  });
});

describe('xirr', () => {
  it('is 10% for money that grew 10% in a year', () => {
    const r = xirr([
      { date: '2025-01-01', amount: -1000 },
      { date: '2026-01-01', amount: 1100 },
    ])!;
    expect(r).toBeCloseTo(10, 0);
  });
});
