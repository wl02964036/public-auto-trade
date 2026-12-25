import { screenCsv } from './screen-csv';

describe('screenCsv', () => {
  it('writes a BOM, a header and one line per row with plain numbers', () => {
    const csv = screenCsv(
      [
        {
          name: '台積電, 晶圓',
          methodRank: 3,
          filter: 'pass',
          metrics: {
            stockId: '2330', rank: 1, market: 'twse', tradeValue: 123_456_000_000, close: 2350, changePct: 1.234,
            ma20: 2300, ma60: 2200, distQ: 6.789, slopeQ: 1.25, ret2m: -4.44, excess2m: 2, position: 45.6,
            mom6m: null, fromHigh: -12.34,
          },
        },
      ],
      'D',
    );
    expect(csv.startsWith('﻿熱門名次,D 名次,代號,名稱')).toBe(true);
    const line = csv.trim().split('\r\n')[1];
    expect(line).toBe('1,3,2330,"台積電, 晶圓",上市,2350,1.23,6.8,1.3,-4.4,2,46,,-12.3,1234.56,通過');
  });
});
