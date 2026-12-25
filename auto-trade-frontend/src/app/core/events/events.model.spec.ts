import { describe, expect, it } from 'vitest';

import { MarketEventRow, dividendCashFlow, groupByDay, matchesFilter } from './events.model';

const ev = (p: Partial<MarketEventRow>): MarketEventRow => ({
  date: '2026-10-20',
  kind: 'REVENUE',
  stockId: null,
  name: null,
  title: 't',
  detail: null,
  amount: null,
  time: null,
  source: 's',
  url: null,
  ...p,
});

describe('events', () => {
  it('groups by day with the weekday', () => {
    const days = groupByDay([ev({ date: '2026-10-19' }), ev({ date: '2026-10-19' }), ev({ date: '2026-10-24' })]);
    expect(days.map((d) => [d.date, d.weekday, d.events.length])).toEqual([
      ['2026-10-19', '一', 2],
      ['2026-10-24', '六', 1],
    ]);
  });

  it('filters by relation', () => {
    const held = ev({ stockId: '2330', held: true, mine: true });
    const watch = ev({ stockId: '2454', watch: true });
    const macro = ev({ kind: 'FOMC' });
    expect([held, watch, macro].filter((e) => matchesFilter(e, 'held'))).toEqual([held]);
    expect([held, watch, macro].filter((e) => matchesFilter(e, 'watch'))).toEqual([watch]);
    expect([held, watch, macro].filter((e) => matchesFilter(e, 'macro'))).toEqual([macro]);
  });

  it('estimates dividend cash from payment dates, falling back to ex-dates', () => {
    const list = dividendCashFlow(
      [
        ev({ kind: 'EX_DIVIDEND', date: '2026-10-22', stockId: '0050', held: true, shares: 1000, amount: 1 }),
        ev({ kind: 'DIV_PAY', date: '2026-11-14', stockId: '0050', held: true, shares: 1000, amount: 1 }),
        ev({ kind: 'EX_DIVIDEND', date: '2026-11-20', stockId: '2330', held: true, shares: 5000, amount: 5 }),
        ev({ kind: 'EX_DIVIDEND', date: '2026-11-20', stockId: '2454', amount: 20 }),
      ],
      '2026-10-17',
    );
    expect(list.map((d) => [d.date, d.stockId, d.cash, d.paid])).toEqual([
      ['2026-11-14', '0050', 1000, true],
      // 25,000 ≥ 2 萬：扣 2.11% = 527
      ['2026-11-20', '2330', 24473, false],
    ]);
  });
});
