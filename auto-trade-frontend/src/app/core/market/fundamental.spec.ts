import { DailyBar, MonthRevenue, ValuationDay } from './market.model';
import { avgYoy, bandZone, revenueRows, valuationBands } from './fundamental';

function day(i: number): string {
  return new Date(Date.UTC(2023, 0, 1) + i * 86400000).toISOString().slice(0, 10);
}

function bars(closes: number[]): DailyBar[] {
  return closes.map((c, i) => ({
    date: day(i),
    open: c,
    high: c,
    low: c,
    close: c,
    change: null,
    volume: null,
    value: null,
  }));
}

describe('fundamental', () => {
  it('valuationBands multiplies implied EPS by historical multiples', () => {
    // 股價 100、本益比從 10 慢慢到 19.9 → 每股盈餘每天不同，但帶的計算可以驗
    const n = 100;
    const b = bars(Array.from({ length: n }, () => 100));
    const v: ValuationDay[] = b.map((x, i) => ({
      date: x.date,
      per: 10 + i * 0.1,
      pbr: 2,
      dividendYield: null,
    }));
    const r = valuationBands(b, v, 'per')!;
    expect(r.multiples[2]).toBeCloseTo(14.95); // 中位數
    // 最後一天：每股盈餘 = 100 / 19.9；中位數帶 = EPS × 14.95
    expect(r.bands[2][n - 1]).toBeCloseTo((100 / 19.9) * 14.95);
    expect(r.current).toBeCloseTo(19.9);
    expect(r.currentPct).toBeCloseTo(99);
  });

  it('valuationBands skips loss days and refuses tiny history', () => {
    const b = bars(Array.from({ length: 80 }, () => 50));
    const v: ValuationDay[] = b.map((x, i) => ({
      date: x.date,
      per: i < 30 ? null : 12,
      pbr: null,
      dividendYield: null,
    }));
    expect(valuationBands(b, v, 'per')).toBeNull(); // 只有 50 天有本益比
    expect(valuationBands(b, v, 'pbr')).toBeNull();
  });

  it('valuationBands leaves gaps where the multiple is missing', () => {
    const b = bars(Array.from({ length: 70 }, () => 50));
    const v: ValuationDay[] = b.map((x, i) => ({
      date: x.date,
      per: i === 5 ? null : 10,
      pbr: null,
      dividendYield: null,
    }));
    const r = valuationBands(b, v, 'per')!;
    expect(r.bands[0][5]).toBeNull();
    expect(r.bands[0][6]).toBeCloseTo(50);
  });

  it('bandZone names the zone between bands', () => {
    const m = [10, 12, 15, 18, 20];
    expect(bandZone(m, 9)).toBe('很便宜');
    expect(bandZone(m, 13)).toBe('中間偏低');
    expect(bandZone(m, 16)).toBe('中間偏高');
    expect(bandZone(m, 25)).toBe('很貴');
  });

  it('revenueRows computes mom, ytd yoy and 36-month highs', () => {
    const list: MonthRevenue[] = [];
    for (let y = 2023; y <= 2025; y++)
      for (let m = 1; m <= 12; m++)
        list.push({ year: y, month: m, revenue: 100 + (y - 2023) * 12 + m, yoy: null });
    const rows = revenueRows(list);
    const jan25 = rows.find((r) => r.year === 2025 && r.month === 1)!;
    expect(jan25.mom).toBeCloseTo(((125 - 124) / 124) * 100);
    const feb25 = rows.find((r) => r.year === 2025 && r.month === 2)!;
    expect(feb25.ytd).toBe(125 + 126);
    expect(feb25.ytdYoy).toBeCloseTo(((251 - (113 + 114)) / (113 + 114)) * 100);
    // 一路成長：第 13 個月起每個月都是新高；前 12 個月資料不足不判斷
    expect(rows[11].high36).toBe(false);
    expect(rows[12].high36).toBe(true);
    // 2023 年沒有前一年 → 累計年增率 null
    expect(rows[3].ytdYoy).toBeNull();
  });

  it('avgYoy needs every month to have a yoy', () => {
    const rows = revenueRows([
      { year: 2024, month: 1, revenue: 100, yoy: 10 },
      { year: 2024, month: 2, revenue: 100, yoy: 20 },
      { year: 2024, month: 3, revenue: 100, yoy: null },
    ]);
    expect(avgYoy(rows.slice(0, 2), 2)).toBe(15);
    expect(avgYoy(rows, 3)).toBeNull();
  });

  it('valuationBands starts at the first day that has a multiple', () => {
    const b = bars(Array.from({ length: 100 }, () => 50));
    const v: ValuationDay[] = b.slice(20).map((x) => ({
      date: x.date,
      per: 10,
      pbr: null,
      dividendYield: null,
    }));
    const r = valuationBands(b, v, 'per')!;
    expect(r.dates[0]).toBe(b[20].date);
    expect(r.dates.length).toBe(80);
  });
});
