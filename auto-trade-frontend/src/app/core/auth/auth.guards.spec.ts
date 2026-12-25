import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';

import { seedSession } from '../../../testing/auth-test-helpers';
import { routes } from '../../app.routes';
import { Role } from './auth.model';

async function navigate(role: Role | null, url: string): Promise<string> {
  seedSession(role);
  TestBed.configureTestingModule({
    providers: [provideRouter(routes), provideHttpClient(), provideHttpClientTesting()],
  });
  await RouterTestingHarness.create(url);
  return TestBed.inject(Router).url;
}

describe('requireRole guard', () => {
  afterEach(() => localStorage.clear());

  it('sends guests to login with a return url', async () => {
    expect(await navigate(null, '/settings/account')).toBe(
      '/login?returnUrl=%2Fsettings%2Faccount',
    );
  });

  it('sends guests away from market pages', async () => {
    expect(await navigate(null, '/market/stock/chips')).toBe('/login?returnUrl=%2Fmarket%2Fstock%2Fchips');
  });

  it('lets guests read the FinMind guide', async () => {
    expect(await navigate(null, '/guide/finmind')).toBe('/guide/finmind');
  });

  it('sends members away from admin pages', async () => {
    expect(await navigate('MEMBER', '/schedules/list')).toBe('/dashboard');
  });

  it('lets admins in', async () => {
    expect(await navigate('ADMIN', '/schedules/list')).toBe('/schedules/list');
  });

  it('lets members open member pages', async () => {
    expect(await navigate('MEMBER', '/portfolio')).toBe('/portfolio');
  });

  it('keeps the old watchlist address working', async () => {
    expect(await navigate('MEMBER', '/market/watchlist')).toBe('/portfolio');
  });

  it('keeps today picks for the admin only', async () => {
    expect(await navigate('MEMBER', '/picks')).toBe('/dashboard');
  });

  it('keeps AI analyst pages for the admin only', async () => {
    expect(await navigate('MEMBER', '/analyst/screen')).toBe('/dashboard');
  });
});
