import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { of } from 'rxjs';

import { Job } from '../../core/admin/admin.model';
import { AnalystCall, AnalystOverview, AnalystToday } from '../../core/analyst/analyst.model';
import { StockDirectoryService } from '../../core/market/stock-directory';
import { Today } from './today';

const call = (over: Partial<AnalystCall>): AnalystCall => ({
  id: 1,
  stockId: '2330',
  name: '台積電',
  action: 'HOLD',
  pick: false,
  baseClose: 2450,
  entryPrice: null,
  targetPrice: null,
  stopPrice: null,
  shares: null,
  horizonDays: 10,
  confidence: 2,
  rationale: '理由',
  conditions: null,
  outcome: 'PENDING',
  ret5d: null,
  ret10d: null,
  ret20d: null,
  tradeRet: null,
  active: true,
  ...over,
});

const today: AnalystToday = {
  report: {
    id: 9,
    kind: 'POSTMARKET',
    dataDate: '2026-10-16',
    status: 'PUBLISHED',
    model: null,
    createdAt: '2026-10-16T14:10:00Z',
    content: {
      headline: '台股殺盤，持股續抱',
      market: { warnings: ['外資連賣'] },
      stocks: [{ stockId: '5347', warnings: ['離停損只剩 2%'] }],
    },
    validation: [],
    calls: [
      call({
        id: 1,
        action: 'BUY',
        entryPrice: 2400,
        targetPrice: 2485,
        stopPrice: 2340,
        shares: 7,
        plan: {
          stockId: '2330',
          totalShares: 21,
          stopPrice: 2340,
          since: '2026-10-16',
          tranches: [
            { shares: 7, price: 2400, condition: null, done: false },
            { shares: 14, price: null, condition: '站回日均線', done: false },
          ],
        },
      }),
      call({ id: 2, stockId: '5347', name: '世界', action: 'HOLD' }),
    ],
  } as unknown as AnalystToday['report'],
  watching: [],
  totals: { decided: 0, win: 0, loss: 0, pending: 2, avgTradeRet: null },
  pendingRules: 0,
};

const overview: AnalystOverview = {
  dataDate: '2026-10-16',
  market: {
    taiex: { date: '2026-10-16', close: 21000, change: -741, changePct: -3.41 },
    institutionalYi: { foreign: -612, trust: 38 },
  },
  portfolio: { budget: 100000, holdingCost: 80000, holdingValue: 76000, available: 19097 },
  holdings: [
    { stockId: '5347', name: '世界', close: 160, change: -5, changePct: -3.03, shares: 100, cost: 16500, value: 16000, pnl: -500, pnlPct: -3 },
  ],
  sim: null,
};

const jobs: Job[] = [
  {
    key: 'ai-report-premarket',
    name: 'AI 盤前報告',
    description: '',
    cron: '0 40 7 * * MON-FRI',
    defaultCron: '',
    enabled: true,
    running: false,
    nextRunAt: '2026-10-19T07:40:00+08:00',
    lastRun: null,
    cronEditable: true,
  },
  {
    key: 'daily-price',
    name: '每日股價',
    description: '',
    cron: '',
    defaultCron: '',
    enabled: true,
    running: false,
    nextRunAt: null,
    lastRun: {
      id: 1, jobKey: 'daily-price', jobName: '每日股價', triggerType: 'SCHEDULED', triggeredBy: null,
      status: 'FAILED', startedAt: '', finishedAt: null, message: null, runner: null,
    },
    cronEditable: true,
  },
];

describe('Today', () => {
  function setup() {
    TestBed.configureTestingModule({
      imports: [Today],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: StockDirectoryService, useValue: { list: () => of([]) } },
      ],
    });
    const fixture = TestBed.createComponent(Today);
    const http = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
    return { fixture, http };
  }

  it('puts the market, what to do, holdings and failures on one page', () => {
    const { fixture, http } = setup();
    http.expectOne('/api/admin/analyst/today').flush(today);
    http.expectOne('/api/admin/analyst/overview').flush(overview);
    http.expectOne('/api/admin/jobs').flush(jobs);
    http.expectOne('/api/me/stocks').flush([{ stockId: '0050', dca: { amount: 5000, dayOfMonth: 25 } }]);
    http.expectOne((r) => r.url === '/api/admin/events').flush({
      from: '', to: '', updatedAt: null,
      events: [
        { date: '2026-10-21', kind: 'EX_DIVIDEND', stockId: '0050', name: '元大台灣50', title: '除息', detail: null, amount: 1, time: null, source: '', url: null, held: true, shares: 341 },
        { date: '2026-10-22', kind: 'CONFERENCE', stockId: '2454', name: '聯發科', title: '法說會', detail: null, amount: null, time: '14:00', source: '', url: null, watch: true },
      ],
    });
    fixture.detectChanges();
    const el = fixture.nativeElement as HTMLElement;
    const text = el.textContent ?? '';
    expect(text).toContain('10/16（五）');
    expect(text).toContain('-3.41%');
    expect(text).toContain('台股殺盤，持股續抱');
    // 買進建議 + 持股警訊 = 2 件
    expect(text).toContain('要動作的 2 件');
    expect(el.querySelector('.card.action')?.textContent).toContain('2330 台積電');
    expect(el.querySelector('.card.action')?.textContent).toContain('分批計畫');
    expect(el.querySelector('.card.warning')?.textContent).toContain('離停損只剩 2%');
    expect(text).toContain('今日 -500');
    expect(text).toContain('還沒開戶');
    expect(text).toContain('AI 盤前報告');
    expect(el.querySelector('.alert')?.textContent).toContain('每日股價');
    // 100 萬目標：持股現值 76,000 + 可投入 19,097，每月 5,000
    const goal = el.querySelector('app-goal-card')?.textContent ?? '';
    expect(goal).toContain('95,097');
    expect(goal).toContain('每月投入 5,000');
    // 接下來的每一列都可以點
    const next = Array.from(el.querySelectorAll<HTMLAnchorElement>('a.row-link')).find((a) =>
      a.textContent?.includes('AI 盤前報告'),
    );
    expect(next?.getAttribute('href')).toBe('/analyst/reports');
    // 這週的行事曆：只列持股與總經（追蹤清單的法說會不列）
    const ev = Array.from(el.querySelectorAll<HTMLAnchorElement>('a.row-link')).filter(
      (a) => a.getAttribute('href') === '/market/calendar',
    );
    expect(ev.map((a) => a.textContent?.replace(/\s+/g, ' ').trim())).toEqual(['除息0050 元大台灣50 10/21（三）›']);
    http.verify();
  });

  it('folds calls that are the same as the previous report into one line each', () => {
    const { fixture, http } = setup();
    http.expectOne('/api/admin/analyst/today').flush({
      ...today,
      report: {
        ...today.report!,
        calls: [
          call({ id: 1, action: 'BUY', entryPrice: 93.7, shares: 55, stockId: '0050', name: '元大台灣50' }),
          call({ id: 3, action: 'SELL', shares: 400, stockId: '6488', name: '環球晶', rationale: '判斷不變：整筆出場' }),
        ],
      },
      previous: {
        '0050': { stockId: '0050', action: 'BUY', entryPrice: 96.65, shares: 55 }, // 改價 → 完整卡片
        '6488': { stockId: '6488', action: 'SELL', entryPrice: null, shares: 400 }, // 一樣 → 收成一行
      },
    });
    http.expectOne('/api/admin/analyst/overview').flush(overview);
    http.expectOne('/api/admin/jobs').flush([]);
    http.expectOne('/api/me/stocks').flush([]);
    http.expectOne((r) => r.url === '/api/admin/events').flush({ from: '', to: '', updatedAt: null, events: [] });
    fixture.detectChanges();
    const el = fixture.nativeElement as HTMLElement;
    const cards = Array.from(el.querySelectorAll('.card.action'));
    expect(cards.map((c) => c.textContent)).toEqual([expect.stringContaining('0050 元大台灣50')]);
    const same = el.querySelector('.card.same')!;
    expect(same.textContent).toContain('跟上一份一樣');
    expect(same.textContent).toContain('6488 環球晶');
    expect(same.textContent).not.toContain('判斷不變');
    (same.querySelector('button.same-row') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(same.textContent).toContain('判斷不變：整筆出場');
  });

  it('says there is nothing to do when the AI has no actions', () => {
    const { fixture, http } = setup();
    http.expectOne('/api/admin/analyst/today').flush({
      ...today,
      report: { ...today.report!, calls: [call({ action: 'HOLD' })], content: { headline: '平靜' } },
    });
    http.expectOne('/api/admin/analyst/overview').flush({ ...overview, holdings: [] });
    http.expectOne('/api/admin/jobs').flush([]);
    http.expectOne('/api/me/stocks').flush([]);
    http.expectOne((r) => r.url === '/api/admin/events').flush({ from: '', to: '', updatedAt: null, events: [] });
    fixture.detectChanges();
    const text = (fixture.nativeElement as HTMLElement).textContent ?? '';
    expect(text).toContain('今天不用動');
    expect(text).toContain('排程都正常');
  });
});
