import { DailyBar } from './market.model';
import { atr, crosses, forwardStats, keyLevels, quantile, trendCheck } from './technical';

function bar(date: string, close: number, high = close + 1, low = close - 1): DailyBar {
  return { date, open: close, high, low, close, change: null, volume: 1000, value: null };
}

function series(closes: number[]): DailyBar[] {
  return closes.map((c, i) => {
    const d = new Date(Date.UTC(2024, 0, 1) + i * 86400000).toISOString().slice(0, 10);
    return bar(d, c);
  });
}

describe('technical', () => {
  it('atr uses true range including gaps', () => {
    // 每天高低差 2，第 3 天跳空：昨收 10、今天 15~17 → 真實波幅 7
    const bars = [bar('a', 10), bar('b', 10), bar('c', 16, 17, 15)];
    const a = atr(bars, 2);
    expect(a[1]).toBeNull();
    expect(a[2]).toBeCloseTo((2 + 7) / 2);
  });

  it('atr follows wilder smoothing after the first value', () => {
    const bars = Array.from({ length: 6 }, (_, i) => bar(String(i), 10));
    const a = atr(bars, 3);
    expect(a[3]).toBeCloseTo(2);
    expect(a[5]).toBeCloseTo(2);
  });

  it('crosses finds golden and death crosses and skips gaps', () => {
    const fast = [null, 1, 3, 3, 1];
    const slow = [2, 2, 2, 2, 2];
    expect(crosses(fast, slow)).toEqual([
      { index: 2, dir: 'golden' },
      { index: 4, dir: 'death' },
    ]);
  });

  it('trendCheck reads a steady uptrend as bullish', () => {
    const up = series(Array.from({ length: 120 }, (_, i) => 100 + i));
    const t = trendCheck(up);
    expect(t.total).toBe(8);
    // 等速上漲時 K、D 都停在高檔、MACD 柱狀趨近 0，所以不要求 8 項全過
    expect(t.passed).toBeGreaterThanOrEqual(6);
    expect(t.verdict).toBe('偏多');
  });

  it('trendCheck reads a steady downtrend as bearish', () => {
    const down = series(Array.from({ length: 120 }, (_, i) => 300 - i));
    const t = trendCheck(down);
    expect(t.passed).toBeLessThanOrEqual(2);
    expect(t.verdict).toBe('偏空');
  });

  it('trendCheck says not enough data instead of guessing', () => {
    const t = trendCheck(series([1, 2, 3, 4, 5, 6, 7, 8, 9, 10]));
    expect(t.verdict).toBe('資料不足');
    expect(t.items.some((i) => i.pass === null)).toBe(true);
  });

  it('keyLevels lists ranges sorted from high to low with distances', () => {
    const bars = series(Array.from({ length: 300 }, (_, i) => 100 + (i % 50)));
    const k = keyLevels(bars)!;
    expect(k.close).toBe(bars[299].close);
    const prices = k.levels.map((l) => l.price);
    expect(prices).toEqual([...prices].sort((a, b) => b - a));
    const yearHigh = k.levels.find((l) => l.label === '52 週最高')!;
    expect(yearHigh.price).toBe(150); // 最高收盤 149 + 1
    expect(yearHigh.distPct).toBeCloseTo(((150 - k.close) / k.close) * 100);
    expect(k.atr).not.toBeNull();
  });

  it('keyLevels labels a short history by its real length', () => {
    const k = keyLevels(series(Array.from({ length: 30 }, (_, i) => 100 + i)))!;
    expect(k.levels.some((l) => l.label === '近 30 日最高')).toBe(true);
    expect(k.levels.some((l) => l.label.startsWith('52 週'))).toBe(false);
  });

  it('quantile interpolates linearly', () => {
    expect(quantile([1, 2, 3, 4, 5], 0.5)).toBe(3);
    expect(quantile([0, 10], 0.25)).toBe(2.5);
  });

  it('forwardStats measures n-day returns from history', () => {
    // 每天 +1%：任何 10 天報酬都是 1.01^10 − 1
    const closes = Array.from({ length: 200 }, (_, i) => 100 * 1.01 ** i);
    const s = forwardStats(closes, 10)!;
    expect(s.samples).toBe(190);
    expect(s.upRate).toBe(100);
    expect(s.p50).toBeCloseTo((1.01 ** 10 - 1) * 100);
  });

  it('forwardStats refuses tiny samples', () => {
    expect(forwardStats([1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12], 10)).toBeNull();
  });
});
