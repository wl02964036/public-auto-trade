import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';

import { seedSession } from '../../../testing/auth-test-helpers';
import { routes } from '../../app.routes';
import { Role } from '../../core/auth/auth.model';
import { AdminLayout } from './admin-layout';

function setup(role: Role | null) {
  seedSession(role);
  TestBed.configureTestingModule({
    imports: [AdminLayout],
    providers: [provideRouter(routes), provideHttpClient(), provideHttpClientTesting()],
  });
}

function labels(el: Element, selector: string): string[] {
  return Array.from(el.querySelectorAll(selector)).map((n) => n.textContent?.trim() ?? '');
}

describe('AdminLayout', () => {
  afterEach(() => localStorage.clear());

  it('guest only sees the overview and a login button', () => {
    setup(null);
    const fixture = TestBed.createComponent(AdminLayout);
    fixture.detectChanges();
    const el = fixture.nativeElement as HTMLElement;
    expect(labels(el, '.side-link')).toEqual(['總覽']);
    expect(el.querySelectorAll('.bottom-link').length).toBe(1);
    expect(el.querySelector('.login-btn')).toBeTruthy();
  });

  it('member sees overview, mine and research; settings live in the account menu', () => {
    setup('MEMBER');
    const fixture = TestBed.createComponent(AdminLayout);
    fixture.detectChanges();
    const el = fixture.nativeElement as HTMLElement;
    expect(labels(el, '.side-link')).toEqual(['總覽', '我的', '研究']);
    el.querySelector<HTMLButtonElement>('.user-btn')!.click();
    fixture.detectChanges();
    expect(labels(el, '.menu-title')).toEqual(['設定']);
    expect(labels(el, '.menu a')).toEqual(['帳號', '通知', 'FinMind Token']);
  });

  it('admin sees every section and the user menu', () => {
    setup('ADMIN');
    const fixture = TestBed.createComponent(AdminLayout);
    fixture.detectChanges();
    const el = fixture.nativeElement as HTMLElement;
    // 主選單只有四個：今天、我的、研究、AI（總覽給一般人，管理員的首頁是今天）
    expect(labels(el, '.side-link')).toEqual(['今天', '我的', '研究', 'AI']);
    expect(el.querySelectorAll('.bottom-link').length).toBe(4);
    expect(el.querySelector('.login-btn')).toBeNull();
    el.querySelector<HTMLButtonElement>('.user-btn')!.click();
    fixture.detectChanges();
    expect(el.querySelector('.menu .badge')?.textContent?.trim()).toBe('管理員');
    expect(labels(el, '.menu-title')).toEqual(['管理（只有你看得到）', '設定']);
    expect(labels(el, '.menu a')).toContain('排程列表');
    expect(labels(el, '.menu a')).toContain('資料包');
  });

  it('toggles and remembers the collapsed sidebar', () => {
    setup(null);
    const fixture = TestBed.createComponent(AdminLayout);
    fixture.detectChanges();
    const el = fixture.nativeElement as HTMLElement;
    el.querySelector<HTMLButtonElement>('.collapse-btn')!.click();
    fixture.detectChanges();
    expect(el.querySelector('.shell')!.classList).toContain('collapsed');
    expect(localStorage.getItem('auto-trade.sidebar-collapsed')).toBe('true');
  });

  it('member sees account and FinMind settings but not admin settings', async () => {
    setup('MEMBER');
    const harness = await RouterTestingHarness.create('/settings/account');
    expect(labels(harness.routeNativeElement!, '.subtab')).toEqual(['帳號', '通知', 'FinMind Token']);
  });

  it('admin sees every settings tab', async () => {
    setup('ADMIN');
    const harness = await RouterTestingHarness.create('/settings/account');
    expect(labels(harness.routeNativeElement!, '.subtab')).toEqual([
      '帳號',
      '通知',
      'FinMind Token',
      '使用者清單',
      '系統',
    ]);
  });

  it('admin lands on today and old addresses still work', async () => {
    setup('ADMIN');
    const harness = await RouterTestingHarness.create('/');
    expect(TestBed.inject(Router).url).toBe('/today');
    await harness.navigateByUrl('/picks');
    expect(TestBed.inject(Router).url).toBe('/today');
    await harness.navigateByUrl('/analyst/pack');
    expect(TestBed.inject(Router).url).toBe('/schedules/pack');
    expect(labels(harness.routeNativeElement!, '.subtab')).toContain('資料包');
    await harness.navigateByUrl('/analyst/screen');
    expect(TestBed.inject(Router).url).toBe('/market/screen');
  });

  it('member lands on the overview', async () => {
    setup('MEMBER');
    await RouterTestingHarness.create('/');
    expect(TestBed.inject(Router).url).toBe('/dashboard');
  });

  it('shows the market sub-tabs after login', async () => {
    setup('MEMBER');
    const harness = await RouterTestingHarness.create('/market/chips?stock=2330');
    // 舊網址轉到個股底下，股票代號保留
    expect(TestBed.inject(Router).url).toBe('/market/stock/chips?stock=2330');
    expect(labels(harness.routeNativeElement!, '.subtab')).toEqual(['大盤', '個股', '警示']);
    expect(labels(harness.routeNativeElement!, '.stock-tabs a')).toEqual(['總覽', '技術', '籌碼', '基本面', '定期定額']);
  });
});
