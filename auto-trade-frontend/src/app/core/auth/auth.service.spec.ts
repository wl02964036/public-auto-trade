import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { seedSession } from '../../../testing/auth-test-helpers';
import { authInterceptor } from './auth.interceptor';
import { AuthService } from './auth.service';

function setup() {
  TestBed.configureTestingModule({
    providers: [
      provideRouter([{ path: '**', children: [] }]),
      provideHttpClient(withInterceptors([authInterceptor])),
      provideHttpClientTesting(),
    ],
  });
  return {
    auth: TestBed.inject(AuthService),
    http: TestBed.inject(HttpClient),
    httpMock: TestBed.inject(HttpTestingController),
  };
}

describe('AuthService + authInterceptor', () => {
  afterEach(() => localStorage.clear());

  it('stores the session after Google login', () => {
    seedSession(null);
    const { auth, httpMock } = setup();

    auth.loginWithGoogle('google-credential').subscribe();
    const req = httpMock.expectOne('/api/auth/google');
    expect(req.request.body).toEqual({ credential: 'google-credential' });
    req.flush({
      token: 'our-token',
      expiresAt: new Date(Date.now() + 3600_000).toISOString(),
      user: {
        id: 9,
        email: 'a@b.c',
        displayName: 'A',
        pictureUrl: null,
        role: 'MEMBER',
        createdAt: '',
        lastLoginAt: '',
      },
    });

    expect(auth.isLoggedIn()).toBe(true);
    expect(auth.isAdmin()).toBe(false);
    expect(localStorage.getItem('auto-trade.session')).toContain('our-token');
  });

  it('ignores an expired session', () => {
    localStorage.setItem(
      'auto-trade.session',
      JSON.stringify({ token: 't', expiresAt: '2000-01-01T00:00:00Z', user: {} }),
    );
    const { auth } = setup();
    expect(auth.isLoggedIn()).toBe(false);
    expect(localStorage.getItem('auto-trade.session')).toBeNull();
  });

  it('adds the bearer token to API calls', () => {
    seedSession('ADMIN');
    const { http, httpMock } = setup();

    http.get('/api/me').subscribe();
    expect(httpMock.expectOne('/api/me').request.headers.get('Authorization')).toBe(
      'Bearer token-ADMIN',
    );
  });

  it('does not send the token to other sites', () => {
    seedSession('ADMIN');
    const { http, httpMock } = setup();

    http.get('https://example.com/api/x').subscribe();
    expect(
      httpMock.expectOne('https://example.com/api/x').request.headers.has('Authorization'),
    ).toBe(false);
  });

  it('logs out when the API answers 401', () => {
    seedSession('MEMBER');
    const { auth, http, httpMock } = setup();

    http.get('/api/me').subscribe({ error: () => undefined });
    httpMock.expectOne('/api/me').flush(null, { status: 401, statusText: 'Unauthorized' });
    expect(auth.isLoggedIn()).toBe(false);
  });
});
