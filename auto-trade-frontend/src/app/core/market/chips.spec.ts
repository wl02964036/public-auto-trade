import { DailyBar, InstitutionalDay, ShareholdingDay } from './market.model';
import {
  cumulative,
  estimatedCost,
  ratioChange,
  sblChange,
  shortMarginRatio,
  streak,
} from './chips';

function inst(date: string, foreign: number, trust = 0, dealer = 0): InstitutionalDay {
  return { date, foreign, trust, dealer, total: foreign + trust + dealer };
}

function bar(date: string, close: number): DailyBar {
  return {
    date,
    open: close,
    high: close,
    low: close,
    close,
    change: null,
    volume: null,
    value: null,
  };
}

describe('chips', () => {
  it('cumulative adds up net buys in lots over the window', () => {
    const list = [
      inst('d1', 5000),
      inst('d2', 1000, 2000),
      inst('d3', -3000),
      inst('d4', 4000, -1000),
    ];
    const c = cumulative(list, 3);
    expect(c.dates).toEqual(['d2', 'd3', 'd4']);
    expect(c.foreign).toEqual([1, -2, 2]);
    expect(c.trust).toEqual([2, 2, 1]);
    expect(c.total).toEqual([3, 0, 3]);
  });

  it('streak counts consecutive days from the latest one', () => {
    const list = [inst('d1', -1), inst('d2', 5), inst('d3', 2), inst('d4', 9)];
    expect(streak(list, 'foreign')).toEqual({ dir: 'buy', days: 3 });
    expect(streak([inst('d1', 3), inst('d2', -1), inst('d3', -1)], 'foreign')).toEqual({
      dir: 'sell',
      days: 2,
    });
    expect(streak([inst('d1', 3), inst('d2', 0)], 'foreign')).toEqual({ dir: null, days: 0 });
    expect(streak([], 'trust')).toEqual({ dir: null, days: 0 });
  });

  it('estimatedCost weights closes by net buys on buy days only', () => {
    const list = [inst('d1', 1000), inst('d2', -5000), inst('d3', 3000)];
    const bars = [bar('d1', 100), bar('d2', 90), bar('d3', 120)];
    const r = estimatedCost(list, bars, 'foreign', 10)!;
    expect(r.cost).toBeCloseTo((1000 * 100 + 3000 * 120) / 4000);
    expect(r.lots).toBe(4);
    expect(r.buyDays).toBe(2);
    expect(estimatedCost([inst('d1', -1)], bars, 'foreign', 10)).toBeNull();
  });

  it('estimatedCost skips days without a price', () => {
    const r = estimatedCost([inst('d1', 1000), inst('x', 9000)], [bar('d1', 50)], 'foreign', 10)!;
    expect(r.cost).toBe(50);
  });

  it('ratioChange compares with n trading days ago', () => {
    const list: ShareholdingDay[] = [70, 71, 72.5].map((r, i) => ({
      date: `d${i}`,
      foreignShares: 0,
      foreignRatio: r,
      upperLimitRatio: 100,
      sharesIssued: 1,
    }));
    expect(ratioChange(list, 2)).toBeCloseTo(2.5);
    expect(ratioChange(list, 3)).toBeNull();
  });

  it('shortMarginRatio is short over margin', () => {
    const d = {
      date: 'd',
      marginBalance: 2000,
      marginChange: 0,
      shortBalance: 300,
      shortChange: 0,
    };
    expect(shortMarginRatio(d)).toBe(15);
    expect(shortMarginRatio({ ...d, marginBalance: 0 })).toBeNull();
  });

  it('sblChange compares balances in lots', () => {
    const list = [12_232_514, 11_985_514, 11_995_514, 12_031_514].map((b, i) => ({
      date: `d${i}`,
      marginShortBalance: 0,
      sblBalance: b,
      sblSales: 0,
      sblReturns: 0,
      sblQuota: null,
    }));
    expect(sblChange(list, 3)).toBeCloseTo(-201);
    expect(sblChange(list, 4)).toBeNull();
  });
});
