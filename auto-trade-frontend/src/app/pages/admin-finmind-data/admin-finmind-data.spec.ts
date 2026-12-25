import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';

import { seedSession } from '../../../testing/auth-test-helpers';
import { authInterceptor } from '../../core/auth/auth.interceptor';
import { FinmindTokenService } from '../../core/finmind/finmind-token.service';
import { AdminFinmindData } from './admin-finmind-data';

const URL = '/probe?dataset=TaiwanStockTotalMarginPurchaseShortSale&start_date=2023-11-08';

async function setup() {
  TestBed.configureTestingModule({
    providers: [
      provideRouter([{ path: 'probe', component: AdminFinmindData }]),
      provideHttpClient(withInterceptors([authInterceptor])),
      provideHttpClientTesting(),
    ],
  });
  const harness = await RouterTestingHarness.create();
  await harness.navigateByUrl(URL);
  return { harness, httpMock: TestBed.inject(HttpTestingController) };
}

describe('AdminFinmindData', () => {
  afterEach(() => {
    localStorage.clear();
    sessionStorage.clear();
  });

  it('queries FinMind directly from the browser with the admin browser token', async () => {
    const admin = seedSession('ADMIN')!;
    localStorage.setItem(`auto-trade.finmind-token.${admin.id}`, 'browser-token');
    const { harness, httpMock } = await setup();

    const req = httpMock.expectOne((r) => r.url === FinmindTokenService.DATA_URL);
    // token 放在網址參數，不加 Authorization header（避免 CORS 預檢被擋）
    expect(req.request.params.get('token')).toBe('browser-token');
    expect(req.request.headers.has('Authorization')).toBe(false);
    expect(req.request.params.get('dataset')).toBe('TaiwanStockTotalMarginPurchaseShortSale');
    expect(req.request.params.get('start_date')).toBe('2023-11-08');
    expect(req.request.params.has('data_id')).toBe(false);
    req.flush({
      msg: 'success',
      status: 200,
      data: [{ date: '2023-11-08', name: 'MarginPurchaseMoney', TodayBalance: 123456 }],
    });
    harness.detectChanges();

    const text = harness.routeNativeElement?.textContent ?? '';
    expect(text).toContain('MarginPurchaseMoney');
    expect(text).toContain('123456');
    httpMock.verify();
  });

  it('asks for a browser token instead of calling anything when none is set', async () => {
    seedSession('ADMIN');
    const { harness, httpMock } = await setup();
    httpMock.expectNone(() => true);
    harness.detectChanges();
    expect(harness.routeNativeElement?.textContent ?? '').toContain('尚未設定瀏覽器 token');
  });
});
