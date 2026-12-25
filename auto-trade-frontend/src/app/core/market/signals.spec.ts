import { DailyBar } from './market.model';
import {
  MIN_SAMPLES,
  SIGNALS,
  baseline,
  detectSignals,
  recentSignals,
  signalStats,
  signalTable,
} from './signals';

function bars(closes: number[], volumes?: number[]): DailyBar[] {
  return closes.map((c, i) => ({
    date: new Date(Date.UTC(2024, 0, 1) + i * 86400000).toISOString().slice(0, 10),
    open: c,
    high: c + 0.5,
    low: c - 0.5,
    close: c,
    change: null,
    volume: volumes ? volumes[i] : 1000,
    value: null,
  }));
}

describe('signals', () => {
  it('every signal has a unique id', () => {
    expect(new Set(SIGNALS.map((s) => s.id)).size).toBe(SIGNALS.length);
  });

  it('detects crossing above and below the 20-day average', () => {
    // 先平盤 30 天，跳上去（站上月線），再跌下來（跌破月線）
    const closes = [...Array(30).fill(100), ...Array(5).fill(110), ...Array(5).fill(90)];
    const h = detectSignals(bars(closes));
    expect(h['ma20-up']).toContain(30);
    expect(h['ma20-down']).toContain(35);
  });

  it('detects 20-day breakouts and breakdowns', () => {
    const closes = [...Array(25).fill(100), 105, 100, 100, 90];
    const h = detectSignals(bars(closes));
    expect(h['high20']).toEqual([25]);
    expect(h['low20']).toEqual([28]);
  });

  it('detects a volume surge only on a big up day', () => {
    const closes = [...Array(25).fill(100), 104, 100];
    const vols = [...Array(25).fill(1000), 3000, 5000]; // 第 26 天量大但下跌，不算
    const h = detectSignals(bars(closes, vols));
    expect(h['volume-surge']).toEqual([25]);
  });

  it('baseline uses every day as an entry', () => {
    const b = bars([100, 110, 99, 120]);
    const s = baseline(b, 1)!;
    expect(s.n).toBe(3);
    expect(s.upRate).toBeCloseTo((2 / 3) * 100);
    expect(s.avg).toBeCloseTo((10 + -10 + (120 / 99 - 1) * 100) / 3);
  });

  it('signalStats skips signals without enough future bars', () => {
    const b = bars([100, 110, 121, 133.1]);
    const s = signalStats(b, [0, 3], 2)!;
    expect(s.n).toBe(1);
    expect(s.avg).toBeCloseTo(21);
    expect(signalStats(b, [3], 2)).toBeNull();
  });

  it('signalTable compares each signal with the baseline', () => {
    const closes = [...Array(30).fill(100), ...Array(5).fill(110), ...Array(30).fill(120)];
    const b = bars(closes);
    const t = signalTable(b, detectSignals(b), 5);
    const up = t.rows.find((r) => r.id === 'ma20-up')!;
    expect(up.stats!.n).toBeGreaterThan(0);
    expect(up.edge).toBeCloseTo(up.stats!.upRate - t.base!.upRate);
    expect(up.count).toBeLessThan(MIN_SAMPLES);
  });

  it('recentSignals lists the newest first', () => {
    const closes = [...Array(30).fill(100), ...Array(5).fill(110), ...Array(5).fill(90)];
    const b = bars(closes);
    const r = recentSignals(b, detectSignals(b), 10);
    expect(r.length).toBeGreaterThan(0);
    for (let i = 1; i < r.length; i++) expect(r[i - 1].index).toBeGreaterThanOrEqual(r[i].index);
  });
});
