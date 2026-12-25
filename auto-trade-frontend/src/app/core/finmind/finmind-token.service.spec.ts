import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { seedSession } from '../../../testing/auth-test-helpers';
import { AuthService } from '../auth/auth.service';
import { authInterceptor } from '../auth/auth.interceptor';
import { FinmindTokenService } from './finmind-token.service';

function setup() {
  TestBed.configureTestingModule({
    providers: [
      provideRouter([]),
      provideHttpClient(withInterceptors([authInterceptor])),
      provideHttpClientTesting(),
    ],
  });
  return {
    service: TestBed.inject(FinmindTokenService),
    auth: TestBed.inject(AuthService),
    http: TestBed.inject(HttpClient),
    httpMock: TestBed.inject(HttpTestingController),
  };
}

describe('FinmindTokenService', () => {
  beforeEach(() => {
    localStorage.clear();
    sessionStorage.clear();
  });

  it('remembers the token on this device only when asked', () => {
    seedSession('MEMBER');
    const { service } = setup();
    service.save(' abc ', true);
    expect(localStorage.getItem('auto-trade.finmind-token.2')).toBe('abc');
    expect(service.token()).toBe('abc');
    expect(service.remembered()).toBe(true);

    service.save('xyz', false);
    expect(localStorage.getItem('auto-trade.finmind-token.2')).toBeNull();
    expect(sessionStorage.getItem('auto-trade.finmind-token.2')).toBe('xyz');
    expect(service.remembered()).toBe(false);
  });

  it('clears the token everywhere', () => {
    seedSession('MEMBER');
    const { service } = setup();
    service.save('abc', true);
    service.clear();
    expect(service.hasToken()).toBe(false);
    expect(localStorage.getItem('auto-trade.finmind-token.2')).toBeNull();
  });

  it('keeps one token per account and never shows it to another account', () => {
    seedSession('MEMBER');
    const { service, auth, httpMock } = setup();
    service.save('member-token', true);

    auth.logout(false);
    expect(service.token()).toBeNull();

    auth.loginWithGoogle('google-credential').subscribe();
    httpMock.expectOne('/api/auth/google').flush({
      token: 'other',
      expiresAt: new Date(Date.now() + 60_000).toISOString(),
      user: {
        id: 99,
        email: 'other@example.com',
        displayName: 'Other',
        pictureUrl: null,
        role: 'MEMBER',
        createdAt: '',
        lastLoginAt: '',
      },
    });
    expect(service.hasToken()).toBe(false);
    service.save('other-token', false);
    expect(service.token()).toBe('other-token');
    expect(localStorage.getItem('auto-trade.finmind-token.2')).toBe('member-token');
  });

  it('removes the old shared token left by earlier versions', () => {
    seedSession('MEMBER');
    localStorage.setItem('auto-trade.finmind-token', 'shared');
    const { service } = setup();
    expect(service.hasToken()).toBe(false);
    expect(localStorage.getItem('auto-trade.finmind-token')).toBeNull();
  });

  it('does not store a token when nobody is logged in', () => {
    seedSession(null);
    const { service } = setup();
    service.save('abc', true);
    expect(service.hasToken()).toBe(false);
    expect(localStorage.length).toBe(0);
  });

  it('sends the FinMind token only to FinMind, never our login token', () => {
    seedSession('MEMBER');
    const { service, httpMock } = setup();
    service.save('fm-token', false);

    service.checkUsage().subscribe((u) => expect(u).toEqual({ used: 5, limit: 600 }));
    const req = httpMock.expectOne(FinmindTokenService.USER_INFO_URL);
    expect(req.request.headers.get('Authorization')).toBe('Bearer fm-token');
    req.flush({ user_count: 5, api_request_limit: 600 });
  });

  it('never attaches the FinMind token to our own API', () => {
    seedSession('MEMBER');
    const { service, http, httpMock } = setup();
    service.save('fm-token', true);

    http.get('/api/me').subscribe();
    expect(httpMock.expectOne('/api/me').request.headers.get('Authorization')).toBe(
      'Bearer token-MEMBER',
    );
  });
});
