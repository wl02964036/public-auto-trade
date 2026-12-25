import { AnalystCall } from './analyst.model';
import { nextOpenSteps, vsAvg } from './next-open';

function call(p: Partial<AnalystCall>): AnalystCall {
  return {
    id: 1,
    stockId: '0000',
    name: null,
    action: 'HOLD',
    pick: false,
    baseClose: 100,
    entryPrice: null,
    targetPrice: null,
    stopPrice: null,
    shares: null,
    horizonDays: 10,
    confidence: 2,
    rationale: '',
    conditions: null,
    outcome: 'PENDING',
    ret5d: null,
    ret10d: null,
    ret20d: null,
    tradeRet: null,
    active: true,
    ...p,
  };
}

describe('nextOpenSteps', () => {
  it('turns the 10/29 report into a to-do list for the next open', () => {
    const list = nextOpenSteps([
      call({
        stockId: '0050',
        action: 'BUY',
        role: 'CORE',
        baseClose: 107.25,
        entryPrice: 107,
        shares: 40,
        plan: {
          stockId: '0050',
          totalShares: 100,
          stopPrice: 100,
          since: '2026-10-22',
          tranches: [
            { shares: 40, price: 107, condition: null, done: false },
            { shares: 35, price: 104.5, condition: null, done: false },
            { shares: 25, price: null, condition: '站回日均線', done: false },
          ],
        },
      }),
      call({ stockId: '2379', name: '瑞昱', baseClose: 231.5, stopPrice: 212.5, avgCost: 200,
        exit: { targetPrice: 240, targetShares: 20, trailingPct: 8, note: null } }),
      call({ stockId: '5347', name: '世界', baseClose: 156.5, stopPrice: 151, avgCost: 165,
        exit: { targetPrice: 162.5, targetShares: 30, trailingPct: 20, note: null } }),
      call({ stockId: '6488', name: '環球晶', action: 'SELL', baseClose: 184, shares: 400, avgCost: 200 }),
      call({ stockId: '6669', name: '緯穎', action: 'WATCH' }),
      call({ stockId: '2330', action: 'HOLD', active: false }),
    ]);
    expect(list.steps.map((s) => s.stockId)).toEqual(['6488', '0050', '2379', '5347']);
    expect(list.steps[0].lines).toEqual(['開盤附近賣出 400 股（以收盤 184.00 估，比均價 −8.0%）']);
    expect(list.steps[1].lines).toEqual([
      '掛限價買 40 股 @ 107.00（第 1/3 批）',
      '收盤跌破 100.00 → 暫停加碼，已買的照規則不賣',
    ]);
    expect(list.steps[2].lines).toEqual([
      '可預掛限價賣 20 股 @ 240.00（停利）（比均價 +20.0%）',
      '收盤跌破 212.50 → 隔天開盤全部賣出（比均價 +6.3%）',
    ]);
    expect(list.steps[3].lines[0]).toBe('可預掛限價賣 30 股 @ 162.50（反彈減碼）（比均價 −1.5%）');
    expect(list.watching).toEqual(['6669 緯穎']);
  });

  it('a core holding below its pause price pauses buying instead of selling', () => {
    const list = nextOpenSteps([
      call({ stockId: '0050', action: 'HOLD', role: 'CORE', stopPrice: 76.5, avgCost: 98.61 }),
    ]);
    expect(list.steps[0].lines).toEqual(['收盤跌破 76.50 → 暫停加碼，已買的照規則不賣']);
  });

  it('works without an average cost (reports before 2026-10-30)', () => {
    const list = nextOpenSteps([call({ stockId: '2059', action: 'SELL', baseClose: 9880, shares: 1 })]);
    expect(list.steps[0].lines).toEqual(['開盤附近賣出 1 股']);
    expect(vsAvg(100, null)).toBe('');
    expect(vsAvg(100, 100)).toBe('比均價 0.0%');
  });
});
