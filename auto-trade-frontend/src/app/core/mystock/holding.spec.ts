import { DailyBar } from '../market/market.model';
import { dcaTargetDate, investable, latestQuote, portfolioTotal, position } from './holding';
import { CATHAY } from './my-stock.model';

function bar(date: string, close: number, change: number | null): DailyBar {
  return { date, open: close, high: close, low: close, close, change, volume: 1, value: 1 };
}

function q(close: number, change = 0) {
  return { date: '2026-10-14', close, change, changePct: 0 };
}

/** 虛構的庫存 */
const PORTFOLIO = [
  position(
    '0050',
    [
      { kind: 'NORMAL' as const, shares: 300, cost: 30000 },
      { kind: 'DCA' as const, shares: 120, cost: 12600 },
    ],
    q(113, 0.6),
    CATHAY,
  ),
  position('2330', [{ kind: 'NORMAL', shares: 5, cost: 11500 }], q(2300, -55), CATHAY),
  position('6488', [{ kind: 'NORMAL', shares: 100, cost: 45000 }], q(460, 1.5), CATHAY),
];

describe('holding', () => {
  it('uses the latest bar and FinMind change for the quote', () => {
    const quote = latestQuote([bar('2026-10-13', 1000, 5), bar('2026-10-14', 1010, 10)]);
    expect(quote).toEqual({ date: '2026-10-14', close: 1010, change: 10, changePct: 1 });
    expect(latestQuote([])).toBeNull();
  });

  it('computes value and gain stock by stock', () => {
    expect(PORTFOLIO.map((p) => [p?.value, p?.pnl])).toEqual([
      [47396, 4796],
      [11462, -38],
      [45844, 844],
    ]);
  });

  it('adds up the totals', () => {
    const t = portfolioTotal(PORTFOLIO);
    expect(t.value).toBe(104702);
    expect(t.cost).toBe(99100);
    expect(t.pnl).toBe(5602);
    expect(t.pnlPct?.toFixed(2)).toBe('5.65');
  });

  it('leaves unpriced holdings out of the totals', () => {
    const t = portfolioTotal([
      position('2330', [{ kind: 'NORMAL', shares: 1, cost: 100 }], null, CATHAY),
      null,
    ]);
    expect(t).toMatchObject({ count: 1, priced: 0, cost: 0, value: 0 });
  });

  it('clamps the DCA day to the end of the month', () => {
    expect(dcaTargetDate('2026-02', 31)).toBe('2026-02-28');
    expect(dcaTargetDate('2026-10', 25)).toBe('2026-10-25');
  });
});

describe('investable', () => {
  it('adds realized gains and normal-lot dividends, and leaves DCA out of the budget', () => {
    const lots = [
      { kind: 'NORMAL' as const, shares: 300, cost: 30000 },
      { kind: 'DCA' as const, shares: 150, cost: 15900 },
    ];
    const trades = [
      { kind: 'NORMAL' as const, side: 'SELL' as const, status: 'CONFIRMED' as const, realized: 1822.5 },
      { kind: 'NORMAL' as const, side: 'SELL' as const, status: 'PENDING' as const, realized: null },
      { kind: 'DCA' as const, side: 'SELL' as const, status: 'CONFIRMED' as const, realized: 50 },
      { kind: 'NORMAL' as const, side: 'BUY' as const, status: 'CONFIRMED' as const, realized: null },
    ];
    const dividends = [
      { lotKind: 'NORMAL' as const, status: 'CONFIRMED' as const, cashAmount: 500 },
      { lotKind: 'NORMAL' as const, status: 'PENDING' as const, cashAmount: 300 },
      { lotKind: 'DCA' as const, status: 'CONFIRMED' as const, cashAmount: 200 },
    ];
    // 100,000 + 1,822.5 + 500 → 四捨五入 2,323；− 一般持股成本 30,000
    expect(investable(100000, lots, trades, dividends)).toBe(72323);
    expect(investable(100000, lots, [], [])).toBe(70000);
  });
});
