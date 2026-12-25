import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { ScoreRow, Scorecard } from '../../core/analyst/analyst.model';
import { AnalystScorecard } from './analyst-scorecard';

const row = (key: string | number, win: number, loss: number, extra: Partial<ScoreRow> = {}): ScoreRow => ({
  key,
  decided: win + loss,
  win,
  loss,
  flat: 0,
  unfilled: 0,
  pending: 0,
  winRate: win + loss ? Math.round((win / (win + loss)) * 1000) / 10 : null,
  avgTradeRet: null,
  avgRet5d: null,
  avgRet20d: null,
  ...extra,
});

const lt = (key: 'CORE' | 'SATELLITE', win: number, loss: number, pending: number) => ({
  key, decided: win + loss, pending, win, loss, flat: 0,
  winRate: win + loss ? Math.round((win / (win + loss)) * 1000) / 10 : null,
  avgRet: win + loss ? 5.5 : null, relWin: 0, relLoss: 0, relFlat: 0, relWinRate: null, avgExcess: null,
  oldestPending: pending ? '2026-10-16' : null,
});

const data: Scorecard = {
  minSample: 10,
  longTerm: {
    horizons: [
      { days: 60, groups: [lt('CORE', 3, 1, 4), lt('SATELLITE', 0, 0, 20)] },
      { days: 120, groups: [lt('CORE', 0, 0, 8), lt('SATELLITE', 0, 0, 20)] },
    ],
  },
  calls: {
    total: row('all', 14, 8, { pending: 5, avgTradeRet: 1.8 }),
    byAction: [row('BUY', 8, 5), row('HOLD', 6, 3)],
    byConfidence: [row(2, 2, 10), row(4, 10, 2)],
    byKind: [row('POSTMARKET', 10, 6)],
    picks: row('pick', 3, 1),
    monthly: [row('2026-10', 14, 8)],
    recent: [
      {
        stockId: '2330', name: '台積電', action: 'BUY', pick: true, kind: 'POSTMARKET', dataDate: '2026-10-05',
        confidence: 4, horizonDays: 10, outcome: 'WIN', tradeRet: 3.2, ret5d: 1, ret20d: 4,
      },
    ],
  },
  sim: {
    opened: true, startDate: '2026-10-16', startCash: 300000, days: 20, returnPct: 4.2, benchmarkReturnPct: 2.0,
    maxDrawdownPct: -3.5, benchmarkMaxDrawdownPct: -2.1, comparedDays: 20, beatDays: 12,
    orders: { buys: 5, sells: 2, expired: 3, costs: 420 },
  },
};

describe('AnalystScorecard', () => {
  it('shows win rates, whether confidence means anything and the race against 0050', () => {
    TestBed.configureTestingModule({
      imports: [AnalystScorecard],
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    });
    const fixture = TestBed.createComponent(AnalystScorecard);
    const http = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
    http.expectOne('/api/admin/analyst/scorecard').flush(data);
    fixture.detectChanges();
    const text = (fixture.nativeElement as HTMLElement).textContent ?? '';
    expect(text).toContain('64%'); // 14 ÷ 22
    expect(text).toContain('信心高的比較準');
    expect(text).toContain('贏 0050');
    expect(text).toContain('2.20 點');
    expect(text).toContain('60%'); // 每天贏 0050 12/20
    expect(text).toContain('才 20 個交易日');
    expect(text).toContain('2330 台積電');
    expect(text).toContain('長期評分');
    expect(text).toContain('AI 看不到這一欄');
    expect(text).toContain('約 3 個月');
    expect(text).toContain('核心（ETF）');
    expect(text).toContain('75%'); // 核心 3 個月 3 對 1 錯
    http.verify();
  });
});
