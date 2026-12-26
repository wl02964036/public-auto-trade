import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { SimAccount } from '../../core/analyst/analyst.model';
import { AnalystSim } from './analyst-sim';

const account: SimAccount = {
  startDate: '2026-10-16',
  startCash: 300000,
  cash: 249981,
  marketValue: 55000,
  total: 304981,
  returnPct: 1.66,
  benchmark: { stockId: '0050', value: 303000, returnPct: 1.0 },
  broker: { feeDiscount: 0.28, minFee: 1 },
  holdings: [
    { stockId: '2330', name: '台積電', shares: 20, cost: 48014, avgCost: 2400.7, close: 2750, value: 55000, pnl: 6986, pnlPct: 14.55 },
  ],
  openOrders: [
    {
      id: 3, baseDate: '2026-10-19', stockId: '2330', name: '台積電', side: 'SELL', type: 'LIMIT', price: 2800,
      shares: 10, reason: '到賣壓區', status: 'OPEN', tradeDate: null, fillPrice: null, amount: null, fee: null,
      tax: null, note: null, reportId: 9,
    },
  ],
  recentOrders: [
    {
      id: 2, baseDate: '2026-10-16', stockId: '6488', name: null, side: 'BUY', type: 'LIMIT', price: 190,
      shares: 100, reason: null, status: 'EXPIRED', tradeDate: '2026-10-19', fillPrice: null, amount: null, fee: null,
      tax: null, note: '最低價 192 沒碰到買價 190', reportId: 8,
    },
    {
      id: 1, baseDate: '2026-10-16', stockId: '2330', name: '台積電', side: 'BUY', type: 'LIMIT', price: 2400,
      shares: 20, reason: null, status: 'FILLED', tradeDate: '2026-10-19', fillPrice: 2400, amount: 48000, fee: 14,
      tax: 0, note: null, reportId: 8,
    },
  ],
  nav: [
    { date: '2026-10-16', cash: 300000, marketValue: 0, total: 300000, benchmarkValue: 300000 },
    { date: '2026-10-19', cash: 249981, marketValue: 55000, total: 304981, benchmarkValue: 303000 },
  ],
};

describe('AnalystSim', () => {
  it('shows returns against 0050, holdings, open orders and history', () => {
    TestBed.configureTestingModule({
      imports: [AnalystSim],
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    });
    const fixture = TestBed.createComponent(AnalystSim);
    const httpMock = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
    httpMock.expectOne('/api/admin/analyst/sim').flush(account);
    fixture.detectChanges();
    const text = (fixture.nativeElement as HTMLElement).textContent ?? '';
    expect(text).toContain('304,981');
    expect(text).toContain('+1.66%');
    expect(text).toContain('贏 0050');
    expect(text).toContain('0.66 個百分點');
    expect(text).toContain('2330 台積電');
    expect(text).toContain('2,800.00 × 10 股');
    expect(text).toContain('未成交：最低價 192 沒碰到買價 190');
    expect(text).toContain('成交 2,400.00');
    httpMock.verify();
  });

  it('says the account opens with the next post-market report', () => {
    TestBed.configureTestingModule({
      imports: [AnalystSim],
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    });
    const fixture = TestBed.createComponent(AnalystSim);
    const httpMock = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
    httpMock.expectOne('/api/admin/analyst/sim').flush({ opened: false });
    fixture.detectChanges();
    expect((fixture.nativeElement as HTMLElement).textContent).toContain('還沒開戶');
  });

  it('asks before resetting and warns it cannot be undone', () => {
    TestBed.configureTestingModule({
      imports: [AnalystSim],
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    });
    const fixture = TestBed.createComponent(AnalystSim);
    const httpMock = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
    httpMock.expectOne('/api/admin/analyst/sim').flush(account);
    fixture.detectChanges();
    const el = fixture.nativeElement as HTMLElement;
    const open = Array.from(el.querySelectorAll<HTMLButtonElement>('.danger-btn')).find((b) =>
      b.textContent?.includes('重設 AI 帳戶'),
    )!;
    open.click();
    fixture.detectChanges();
    expect(el.querySelector('.modal')?.textContent).toContain('無法復原');
    httpMock.expectNone('/api/admin/analyst/sim/reset');
    el.querySelector<HTMLButtonElement>('.modal .danger-btn')!.click();
    const req = httpMock.expectOne('/api/admin/analyst/sim/reset');
    expect(req.request.method).toBe('POST');
    req.flush({ ...account, holdings: [], cash: 300000, total: 300000 });
    fixture.detectChanges();
    expect(el.querySelector('.modal')).toBeNull();
    expect(el.textContent).toContain('目前全部是現金');
  });

  it('compares the shadow account with the owner', () => {
    TestBed.configureTestingModule({
      imports: [AnalystSim],
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    });
    const fixture = TestBed.createComponent(AnalystSim);
    const httpMock = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
    httpMock.expectOne('/api/admin/analyst/sim').flush({
      ...account,
      mirror: true,
      owner: { date: '2026-10-19', total: 290000, returnPct: -3.34 },
      curve: [
        { date: '2026-10-16', ai: 0, benchmark: 0, owner: 0 },
        { date: '2026-10-19', ai: 1.66, benchmark: 1.0, owner: -3.34 },
      ],
    });
    fixture.detectChanges();
    const text = (fixture.nativeElement as HTMLElement).textContent ?? '';
    expect(text).toContain('你的帳戶');
    expect(text).toContain('-3.34%');
    expect(text).toContain('AI 贏你');
    expect(text).toContain('5.00 個百分點');
    expect(text).toContain('複製你當時的持股');
    httpMock.verify();
  });

  it('switches to the debate account and compares it with the AI account', () => {
    TestBed.configureTestingModule({
      imports: [AnalystSim],
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    });
    const fixture = TestBed.createComponent(AnalystSim);
    const httpMock = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
    const el = fixture.nativeElement as HTMLElement;
    el.querySelectorAll<HTMLButtonElement>('.seg button')[1].click();
    httpMock.expectOne('/api/admin/debates/account').flush({
      ...account,
      mirror: true,
      owner: { date: '2026-10-19', total: 290000, returnPct: -3.34 },
      soloReturnPct: 0.46,
    });
    // 慢回來的 AI 帳戶不能蓋掉辯論帳戶
    httpMock.expectOne('/api/admin/analyst/sim').flush({ opened: false });
    fixture.detectChanges();
    expect(el.textContent).toContain('同期 AI 帳戶');
    expect(el.textContent).toContain('1.20 個百分點');
    expect(el.textContent).not.toContain('你的帳戶');
    expect(el.textContent).not.toContain('重設 AI 帳戶');
    httpMock.verify();
  });
});
