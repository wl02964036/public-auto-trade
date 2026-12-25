import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { seedSession } from '../../../testing/auth-test-helpers';
import { authInterceptor } from '../auth/auth.interceptor';
import { FinmindTokenService } from '../finmind/finmind-token.service';
import { MarketDataError, MarketDataService } from './market-data.service';

function setup() {
  TestBed.configureTestingModule({
    providers: [
      provideRouter([]),
      provideHttpClient(withInterceptors([authInterceptor])),
      provideHttpClientTesting(),
    ],
  });
  return {
    service: TestBed.inject(MarketDataService),
    httpMock: TestBed.inject(HttpTestingController),
  };
}

describe('MarketDataService', () => {
  afterEach(() => {
    localStorage.clear();
    sessionStorage.clear();
  });

  it('admin reads the database through our API with our login token', () => {
    seedSession('ADMIN');
    const { service, httpMock } = setup();
    service.bars('2330', '2026-10-01', '2026-10-08').subscribe((b) => expect(b.length).toBe(1));
    const req = httpMock.expectOne((r) => r.url === '/api/admin/market/data');
    expect(req.request.params.get('dataset')).toBe('TaiwanStockPrice');
    expect(req.request.headers.get('Authorization')).toBe('Bearer token-ADMIN');
    expect(req.request.params.has('token')).toBe(false);
    req.flush({
      msg: 'success',
      status: 200,
      data: [{ date: '2026-10-08', open: 1, max: 2, min: 1, close: 2 }],
    });
  });

  it('member reads FinMind directly with their own browser token, never our API', () => {
    const member = seedSession('MEMBER')!;
    localStorage.setItem(`auto-trade.finmind-token.${member.id}`, 'member-token');
    const { service, httpMock } = setup();
    service.marketInstitutional('2026-10-01', '2026-10-08').subscribe();
    const req = httpMock.expectOne((r) => r.url === FinmindTokenService.DATA_URL);
    expect(req.request.params.get('token')).toBe('member-token');
    expect(req.request.headers.has('Authorization')).toBe(false);
    req.flush({ msg: 'success', status: 200, data: [] });
    httpMock.expectNone((r) => r.url.includes('/api/'));
  });

  it('member without a token gets a clear error and no request is sent', () => {
    seedSession('MEMBER');
    const { service, httpMock } = setup();
    let error: MarketDataError | undefined;
    service.bars('2330', '2026-10-01', '2026-10-08').subscribe({ error: (e) => (error = e) });
    expect(error?.kind).toBe('no-token');
    httpMock.expectNone(() => true);
  });

  it('stops calling FinMind for a while after it says the quota is used up', () => {
    const member = seedSession('MEMBER')!;
    localStorage.setItem(`auto-trade.finmind-token.${member.id}`, 't');
    const { service, httpMock } = setup();
    service.bars('2330', '2026-10-01', '2026-10-08').subscribe({ error: () => undefined });
    httpMock
      .expectOne((r) => r.url === FinmindTokenService.DATA_URL)
      .flush({ msg: 'limit' }, { status: 402, statusText: 'Payment Required' });

    let error: MarketDataError | undefined;
    service.bars('2317', '2026-10-01', '2026-10-08').subscribe({ error: (e) => (error = e) });
    expect(error?.kind).toBe('blocked');
    httpMock.expectNone(() => true);
  });

  it('reuses the same query within the cache window', () => {
    seedSession('ADMIN');
    const { service, httpMock } = setup();
    service.marketMargin('2026-10-01', '2026-10-08').subscribe();
    service.marketMargin('2026-10-01', '2026-10-08').subscribe();
    httpMock
      .expectOne((r) => r.url === '/api/admin/market/data')
      .flush({ msg: 'success', status: 200, data: [] });
  });
});
