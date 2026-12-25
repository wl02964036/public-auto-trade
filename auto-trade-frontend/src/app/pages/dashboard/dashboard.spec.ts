import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { seedSession } from '../../../testing/auth-test-helpers';
import { Role } from '../../core/auth/auth.model';
import { Dashboard } from './dashboard';

const HEALTH = {
  status: 'UP',
  application: 'auto-trade-backend',
  version: '0.0.1-SNAPSHOT',
  message: 'ok',
  timestamp: '2026-01-01T00:00:00Z',
};

function setup(role: Role | null) {
  seedSession(role);
  TestBed.configureTestingModule({
    imports: [Dashboard],
    providers: [provideRouter([]), provideHttpClient(), provideHttpClientTesting()],
  });
  const fixture = TestBed.createComponent(Dashboard);
  fixture.detectChanges();
  return { fixture, httpMock: TestBed.inject(HttpTestingController) };
}

const text = (f: { nativeElement: unknown }) => (f.nativeElement as HTMLElement).textContent ?? '';

describe('Dashboard', () => {
  afterEach(() => {
    TestBed.inject(HttpTestingController).verify();
    localStorage.clear();
  });

  it('guest only sees the introduction and makes no API calls', () => {
    const { fixture, httpMock } = setup(null);
    httpMock.expectNone('/api/health');
    httpMock.expectNone('/api/health/db');
    fixture.detectChanges();

    expect(text(fixture)).toContain('歡迎使用 Auto Trade');
    expect(text(fixture)).toContain('如何取得 FinMind Token');
    expect(text(fixture)).not.toContain('後端連線');
  });

  it('member sees FinMind token status but not system status', () => {
    const { fixture, httpMock } = setup('MEMBER');
    httpMock.expectNone('/api/health');
    fixture.detectChanges();

    expect(text(fixture)).toContain('FinMind Token');
    expect(text(fixture)).toContain('尚未設定');
    expect(text(fixture)).not.toContain('資料庫連線');
  });

  it('admin sees the server-side FinMind token instead of a browser token', () => {
    const { fixture, httpMock } = setup('ADMIN');
    httpMock.expectOne('/api/health').flush(HEALTH);
    httpMock.expectOne('/api/health/db').flush({ status: 'UP' });
    httpMock.expectOne('/api/admin/finmind').flush({
      used: 12,
      limit: 600,
      checkedAt: '2026-10-13T13:00:00Z',
      pausedUntil: null,
      pauseReason: null,
    });
    fixture.detectChanges();

    expect(text(fixture)).toContain('已設定（GitHub Actions）');
    expect(text(fixture)).toContain('600');
    expect(text(fixture)).not.toContain('尚未設定');
  });

  it('admin sees when FinMind calls are paused', () => {
    const { fixture, httpMock } = setup('ADMIN');
    httpMock.expectOne('/api/health').flush(HEALTH);
    httpMock.expectOne('/api/health/db').flush({ status: 'UP' });
    httpMock.expectOne('/api/admin/finmind').flush({
      used: null,
      limit: null,
      checkedAt: null,
      pausedUntil: '2026-10-12T15:00:00Z',
      pauseReason: '額度已用完',
    });
    fixture.detectChanges();

    expect(text(fixture)).toContain('暫停呼叫中');
    expect(text(fixture)).toContain('額度已用完');
  });

  it('admin sees backend and database status', () => {
    const { fixture, httpMock } = setup('ADMIN');
    httpMock.expectOne('/api/health').flush(HEALTH);
    httpMock
      .expectOne('/api/admin/finmind')
      .flush({ used: 1, limit: 600, checkedAt: null, pausedUntil: null, pauseReason: null });
    httpMock.expectOne('/api/health/db').flush({
      status: 'UP',
      database: 'PostgreSQL 18.0',
      latencyMs: 12,
      message: '資料庫連線正常',
      timestamp: '2026-01-01T00:00:00Z',
    });
    fixture.detectChanges();

    expect(text(fixture)).toContain('PostgreSQL 18.0');
    expect(text(fixture)).toContain('auto-trade-backend');
  });

  it('shows database error when backend returns 503', () => {
    const { fixture, httpMock } = setup('ADMIN');
    httpMock.expectOne('/api/health').flush(HEALTH);
    httpMock
      .expectOne('/api/health/db')
      .flush(
        { status: 'DOWN', message: '資料庫連線失敗' },
        { status: 503, statusText: 'Service Unavailable' },
      );
    httpMock
      .expectOne('/api/admin/finmind')
      .flush({ used: null, limit: null, checkedAt: null, pausedUntil: null, pauseReason: null });
    fixture.detectChanges();

    expect(text(fixture)).toContain('後端連不到資料庫');
  });

  it('shows an error when backend is down', () => {
    const { fixture, httpMock } = setup('ADMIN');
    httpMock.expectOne('/api/health').error(new ProgressEvent('error'));
    httpMock.expectOne('/api/health/db').error(new ProgressEvent('error'));
    httpMock.expectOne('/api/admin/finmind').error(new ProgressEvent('error'));
    fixture.detectChanges();

    expect(text(fixture)).toContain('無法連線到後端');
  });
});
