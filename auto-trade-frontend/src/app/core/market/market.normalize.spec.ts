import {
  toBars,
  toInstitutional,
  toMarketMargin,
  toRevenue,
  toStockInfo,
  toStockMargin,
  toValuation,
} from './market.normalize';

describe('market normalizers', () => {
  it('maps FinMind price rows and skips days without trades', () => {
    const bars = toBars([
      {
        date: '2026-10-02',
        open: 2505,
        max: 2515,
        min: 2495,
        close: 2500,
        spread: -10,
        Trading_Volume: 15792206,
        Trading_money: 39508159297,
      },
      {
        date: '2026-10-01',
        open: 2490,
        max: 2510,
        min: 2485,
        close: 2510,
        spread: 30,
        Trading_Volume: 1,
        Trading_money: 1,
      },
      { date: '2026-10-03', open: 0, max: 0, min: 0, close: 0, spread: 0 },
    ]);
    expect(bars.map((b) => b.date)).toEqual(['2026-10-01', '2026-10-02']);
    expect(bars[1]).toMatchObject({ high: 2515, low: 2495, change: -10, volume: 15792206 });
  });

  it('groups investors without counting the foreign dealer twice', () => {
    const [day] = toInstitutional([
      { date: '2026-10-07', name: 'Foreign_Investor', buy: 200, sell: 50 },
      { date: '2026-10-07', name: 'Foreign_Dealer_Self', buy: 7, sell: 3 },
      { date: '2026-10-07', name: 'Investment_Trust', buy: 10, sell: 30 },
      { date: '2026-10-07', name: 'Dealer_self', buy: 5, sell: 1 },
      { date: '2026-10-07', name: 'Dealer_Hedging', buy: 2, sell: 4 },
      { date: '2026-10-07', name: 'total', buy: 217, sell: 85 },
    ]);
    expect(day).toEqual({ date: '2026-10-07', foreign: 150, trust: -20, dealer: 2, total: 132 });
    // 與證交所合計一致：217 − 85
    expect(day.total).toBe(217 - 85);
  });

  it('builds margin changes from yesterday balance', () => {
    const [d] = toStockMargin([
      {
        date: '2026-10-07',
        MarginPurchaseTodayBalance: 30278,
        MarginPurchaseYesterdayBalance: 30500,
        ShortSaleTodayBalance: 50,
        ShortSaleYesterdayBalance: 49,
      },
    ]);
    expect(d).toMatchObject({
      marginBalance: 30278,
      marginChange: -222,
      shortBalance: 50,
      shortChange: 1,
    });
  });

  it('merges the three market margin rows of a day', () => {
    const [d] = toMarketMargin([
      { date: '2023-11-08', name: 'MarginPurchase', TodayBalance: 7510997 },
      { date: '2023-11-08', name: 'ShortSale', TodayBalance: 327332 },
      { date: '2023-11-08', name: 'MarginPurchaseMoney', TodayBalance: 226134896000 },
    ]);
    expect(d).toEqual({
      date: '2023-11-08',
      marginBalance: 7510997,
      shortBalance: 327332,
      marginMoney: 226134896000,
    });
  });

  it('treats zero or negative PER as not meaningful', () => {
    const [v] = toValuation([{ date: '2026-10-07', PER: 0, PBR: 2.5, dividend_yield: 1.2 }]);
    expect(v).toEqual({ date: '2026-10-07', per: null, pbr: 2.5, dividendYield: 1.2 });
  });

  it('computes revenue year-over-year only when last year exists', () => {
    const r = toRevenue([
      { revenue_year: 2025, revenue_month: 9, revenue: 100 },
      { revenue_year: 2026, revenue_month: 9, revenue: 125 },
      { revenue_year: 2026, revenue_month: 8, revenue: 90 },
    ]);
    expect(r.map((m) => [m.year, m.month, m.yoy])).toEqual([
      [2025, 9, null],
      [2026, 8, null],
      [2026, 9, 25],
    ]);
  });

  it('joins multiple industries of one stock', () => {
    expect(
      toStockInfo('2317', [
        { stock_id: '2317', stock_name: '鴻海', type: 'twse', industry_category: '其他電子業' },
        { stock_id: '2317', stock_name: '鴻海', type: 'twse', industry_category: '電子工業' },
      ]),
    ).toEqual({ stockId: '2317', name: '鴻海', market: 'twse', industry: '其他電子業、電子工業' });
  });
});
