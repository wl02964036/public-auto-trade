import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { DebateDetail, DebateItem } from '../../core/analyst/analyst.model';
import { AnalystDebate } from './analyst-debate';

const item = (stockId: string, group: DebateItem['group'], more: Partial<DebateItem> = {}): DebateItem => ({
  stockId, name: `公司${stockId}`, group, close: 100, changePct: 1.5, bull: ['營收成長'], bear: ['還在月線下'],
  bullReply: '', bearReply: '', side: 'BULL', stance: 'BUY', confidence: 3, key: '成長最硬', wrongIf: '跌破 90',
  carried: false, ...more,
});

const debate = (id: number, dataDate: string): DebateDetail => ({
  id, dataDate, createdAt: `${dataDate} 22:31`,
  content: {
    headline: `第 ${id} 場裁決`,
    market: { verdict: '不追價', bull: '外資買超', bear: '夜盤回跌' },
    items: [item('0050', 'SIM'), item('1111', 'MINE', { side: 'BEAR', stance: 'HOLD' }), item('2222', 'CANDIDATE')],
    simNote: '',
    orders: [{ stockId: '0050', name: '元大台灣50', side: 'BUY', type: 'LIMIT', price: 90.1, shares: 11, reason: '第一批' }],
  },
  simPlans: [],
  problems: ['2222 BUY：單檔會超過總資產 15%'],
});

function setup() {
  TestBed.configureTestingModule({
    imports: [AnalystDebate],
    providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
  });
  const fixture = TestBed.createComponent(AnalystDebate);
  fixture.detectChanges();
  return { fixture, http: TestBed.inject(HttpTestingController), el: fixture.nativeElement as HTMLElement };
}

describe('AnalystDebate', () => {
  it('opens the newest debate with verdicts, orders and groups', () => {
    const { fixture, http, el } = setup();
    http.expectOne('/api/admin/debates').flush([
      { id: 2, dataDate: '2026-12-29', headline: 'b', items: 3, orders: 1 },
      { id: 1, dataDate: '2026-12-28', headline: 'a', items: 3, orders: 1 },
    ]);
    http.expectOne('/api/admin/debates/2').flush(debate(2, '2026-12-29'));
    fixture.detectChanges();
    expect(el.querySelector('.verdict-card')?.textContent).toContain('第 2 場裁決');
    expect(Array.from(el.querySelectorAll('.group')).map((g) => g.textContent)).toEqual([
      '0050 與辯論帳戶的持股', '你的持股', '候選',
    ]);
    expect(el.querySelector('#debate-1111')?.textContent).toContain('反方有理');
    expect(el.querySelector('#debate-1111')?.textContent).toContain('跌破 90');
    expect(el.querySelector('.orders')?.textContent).toContain('90.10 × 11 股');
    expect(el.textContent).toContain('單檔會超過總資產 15%');

    const select = el.querySelector('select')!;
    select.value = '1';
    select.dispatchEvent(new Event('change'));
    http.expectOne('/api/admin/debates/1').flush(debate(1, '2026-12-28'));
    fixture.detectChanges();
    expect(el.querySelector('.verdict-card')?.textContent).toContain('第 1 場裁決');
    http.verify();
  });

  it('explains when there is no debate yet', () => {
    const { fixture, http, el } = setup();
    http.expectOne('/api/admin/debates').flush([]);
    fixture.detectChanges();
    expect(el.textContent).toContain('還沒有辯論');
  });
});
