import { CATHAY } from './my-stock.model';
import { estimateDca, estimateDividend, fee, netValue, tax, taxRate, tradeAmount } from './fees';

describe('fees', () => {
  it('estimates a DCA purchase', () => {
    expect(tradeAmount(44, 111.68)).toBe(4913);
    expect(fee(4913, CATHAY)).toBe(1);
    expect(estimateDca(5000, 111.68, CATHAY)).toEqual({ shares: 44, amount: 4913, fee: 1 });
  });

  it('uses 0.1% tax for ETFs, 0.3% for stocks and none for bond ETFs', () => {
    expect(taxRate('0050')).toBe(0.001);
    expect(taxRate('6488')).toBe(0.003);
    expect(taxRate('00679B')).toBe(0);
    expect(tax(15933, '0050')).toBe(15);
    expect(tax(83400, '6488')).toBe(250);
  });

  it('computes the net value after fee and tax', () => {
    const cases: [string, number, number, number][] = [
      ['0050', 120, 113, 13542],
      ['0050', 300, 113, 33854],
      ['2330', 5, 2300, 11462],
      ['6488', 100, 460, 45844],
    ];
    for (const [id, shares, price, expected] of cases) {
      expect(netValue(shares, price, id, CATHAY).net).toBe(expected);
    }
  });

  it('applies the minimum fee', () => {
    expect(fee(100, CATHAY)).toBe(1);
    expect(fee(100, { broker: 'CUSTOM', feeDiscount: 0.6, minFee: 20 })).toBe(20);
    expect(fee(0, CATHAY)).toBe(0);
  });
});

describe('estimateDividend', () => {
  it('deducts the remittance fee', () => {
    // 6488：400 股 × 3.5 元 = 1,400，扣匯費 10
    expect(estimateDividend(400, 3.5, 0)).toEqual({ gross: 1400, nhi: 0, cash: 1390, stockShares: 0 });
  });

  it('adds stock dividends and charges NHI from 20,000', () => {
    // 10,000 股 × 2 元 = 20,000 ≥ 2 萬，二代健保 2.11% = 422
    expect(estimateDividend(10000, 2, 0).nhi).toBe(422);
    // 配股 0.05 股／股 → 400 股配 20 股；面額 200 元也算進二代健保門檻
    expect(estimateDividend(400, 3.5, 0.05).stockShares).toBe(20);
    expect(estimateDividend(19900, 1, 0.01).nhi).toBe(Math.floor((19900 + 1990) * 0.0211));
  });
});
