import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';

import { WatchStock } from '../../core/admin/admin.model';
import { AdminWatchlist } from './admin-watchlist';

const stock = (
  stockId: string,
  tier: 'FOCUS' | 'WATCH',
  stockName: string | null = null,
): WatchStock => ({
  stockId,
  stockName,
  market: 'twse',
  industry: null,
  tier,
  note: null,
  createdAt: '2026-10-12T00:00:00Z',
});

describe('AdminWatchlist', () => {
  function setup() {
    TestBed.configureTestingModule({
      imports: [AdminWatchlist],
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    const fixture = TestBed.createComponent(AdminWatchlist);
    const httpMock = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
    httpMock
      .expectOne('/api/admin/watchlist')
      .flush([
        stock('2330', 'FOCUS', '台積電'),
        stock('6488', 'FOCUS'),
        stock('2454', 'WATCH', '聯發科'),
      ]);
    fixture.detectChanges();
    return { fixture, httpMock, el: fixture.nativeElement as HTMLElement };
  }

  it('shows focus and watch groups separately', () => {
    const { el } = setup();
    const groups = el.querySelectorAll('.group');
    expect(groups[0].textContent).toContain('重點觀察');
    expect(groups[0].querySelectorAll('.row').length).toBe(2);
    expect(groups[1].textContent).toContain('一般觀察');
    expect(groups[1].textContent).toContain('聯發科');
    expect(el.textContent).toContain('名稱待更新');
  });

  it('moves a stock between tiers', () => {
    const { fixture, httpMock, el } = setup();
    const button = Array.from(el.querySelectorAll<HTMLButtonElement>('button')).find((b) =>
      b.textContent?.includes('改為重點觀察'),
    )!;
    button.click();
    const req = httpMock.expectOne('/api/admin/watchlist/2454');
    expect(req.request.body).toEqual({ tier: 'FOCUS', note: null });
    req.flush(stock('2454', 'FOCUS', '聯發科'));
    fixture.detectChanges();
    expect(el.querySelectorAll('.group')[0].querySelectorAll('.row').length).toBe(3);
  });

  it('asks for confirmation before removing', () => {
    const { fixture, httpMock, el } = setup();
    const removeButton = () =>
      Array.from(
        el.querySelectorAll<HTMLButtonElement>('.row'),
      )[0].querySelector<HTMLButtonElement>('.danger')!;
    removeButton().click();
    fixture.detectChanges();
    httpMock.expectNone('/api/admin/watchlist/2330');
    expect(removeButton().textContent).toContain('確定移除');
    removeButton().click();
    httpMock.expectOne({ method: 'DELETE', url: '/api/admin/watchlist/2330' }).flush(null);
  });
});
