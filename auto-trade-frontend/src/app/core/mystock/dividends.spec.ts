import { DividendPolicyRow, dividendEvents, sharesBefore } from './dividends';
import { Trade } from './my-stock.model';

// FinMind 實際回應（6488 環球晶）
const rows6488: DividendPolicyRow[] = [
  {
    stock_id: '6488',
    CashEarningsDistribution: 2.5,
    CashStatutorySurplus: 0,
    StockEarningsDistribution: 0,
    StockStatutorySurplus: 0,
    CashExDividendTradingDate: '2026-07-23',
    StockExDividendTradingDate: '',
    CashDividendPaymentDate: '2026-08-21',
  },
  {
    stock_id: '6488',
    CashEarningsDistribution: 0,
    CashStatutorySurplus: 1,
    StockEarningsDistribution: 0,
    StockStatutorySurplus: 0,
    CashExDividendTradingDate: '2026-01-08',
    StockExDividendTradingDate: '',
    CashDividendPaymentDate: '2026-02-06',
  },
];

function trade(side: 'BUY' | 'SELL', date: string, shares: number, status = 'CONFIRMED'): Trade {
  return { side, tradeDate: date, shares, status } as Trade;
}

describe('dividendEvents', () => {
  it('counts statutory surplus as cash dividend and sorts by ex-date', () => {
    expect(dividendEvents(rows6488)).toEqual([
      { exDate: '2026-01-08', payDate: '2026-02-06', cashPerShare: 1, stockPerShare: 0 },
      { exDate: '2026-07-23', payDate: '2026-08-21', cashPerShare: 2.5, stockPerShare: 0 },
    ]);
  });

  it('converts stock dividends to shares per share and splits different ex-dates', () => {
    const events = dividendEvents([
      {
        stock_id: '9999',
        CashEarningsDistribution: 1,
        StockEarningsDistribution: 0.5,
        CashExDividendTradingDate: '2026-07-01',
        StockExDividendTradingDate: '2026-08-01',
        CashDividendPaymentDate: '2026-07-20',
      },
    ]);
    expect(events).toEqual([
      { exDate: '2026-07-01', payDate: '2026-07-20', cashPerShare: 1, stockPerShare: 0 },
      { exDate: '2026-08-01', payDate: null, cashPerShare: 0, stockPerShare: 0.05 },
    ]);
  });

  it('skips rows without an ex-date', () => {
    expect(dividendEvents([{ stock_id: '1', CashEarningsDistribution: 1 }])).toEqual([]);
  });
});

describe('sharesBefore', () => {
  it('removes buys on or after the ex-date and adds back later sells', () => {
    const trades = [
      trade('BUY', '2026-07-23', 50),
      trade('BUY', '2026-07-22', 30),
      trade('SELL', '2026-08-01', 20),
      trade('BUY', '2026-07-30', 10, 'PENDING'),
    ];
    expect(sharesBefore('2026-07-23', 400, trades)).toBe(370);
  });
});
