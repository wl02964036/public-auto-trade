import { ema, kd, macd, percentile, rsi, sma } from './indicators';

describe('indicators', () => {
  it('sma leaves the warm-up period empty instead of guessing', () => {
    expect(sma([1, 2, 3, 4, 5], 3)).toEqual([null, null, 2, 3, 4]);
  });

  it('ema starts from the simple average of the first period', () => {
    const e = ema([1, 2, 3, 4], 3);
    expect(e[0]).toBeNull();
    expect(e[2]).toBe(2);
    expect(e[3]).toBeCloseTo(3); // 4×0.5 + 2×0.5
  });

  it('macd osc equals dif minus signal', () => {
    const closes = Array.from({ length: 60 }, (_, i) => 100 + Math.sin(i / 5) * 10 + i * 0.3);
    const m = macd(closes);
    expect(m[24].dif).toBeNull();
    expect(m[25].dif).not.toBeNull();
    const last = m[m.length - 1];
    expect(last.osc).toBeCloseTo(last.dif! - last.macd!);
  });

  it('kd stays between 0 and 100 and is high in a steady uptrend', () => {
    const bars = Array.from({ length: 30 }, (_, i) => ({
      high: 11 + i,
      low: 9 + i,
      close: 10.8 + i,
    }));
    const k = kd(bars);
    expect(k[7].k).toBeNull();
    const last = k[k.length - 1];
    expect(last.k!).toBeGreaterThan(80);
    expect(last.k!).toBeLessThanOrEqual(100);
  });

  it('rsi is 100 when prices only go up', () => {
    const r = rsi(
      Array.from({ length: 20 }, (_, i) => i + 1),
      14,
    );
    expect(r[13]).toBeNull();
    expect(r[14]).toBe(100);
  });

  it('percentile tells where the current value sits in history', () => {
    expect(percentile([10, 12, 14, 16, 18], 15)).toBe(60);
    expect(percentile([], 1)).toBeNull();
  });
});
