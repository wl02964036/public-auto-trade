import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';

import { authInterceptor } from '../../core/auth/auth.interceptor';
import { AuthService } from '../../core/auth/auth.service';
import { GoogleIdentityService } from '../../core/auth/google-identity.service';
import { Login } from './login';

const USER = {
  id: 7,
  email: null,
  username: 'tester',
  displayName: 'Tester',
  pictureUrl: null,
  role: 'MEMBER',
  hasPassword: true,
  googleLinked: false,
  createdAt: '2026-01-01T00:00:00Z',
  lastLoginAt: null,
};

function setup() {
  localStorage.clear();
  TestBed.configureTestingModule({
    imports: [Login],
    providers: [
      provideRouter([]),
      provideHttpClient(withInterceptors([authInterceptor])),
      provideHttpClientTesting(),
      // 測試時不真的載入 Google 的程式
      {
        provide: GoogleIdentityService,
        useValue: { isConfigured: true, renderButton: () => Promise.resolve() },
      },
    ],
  });
  const fixture = TestBed.createComponent(Login);
  fixture.detectChanges();
  return {
    fixture,
    httpMock: TestBed.inject(HttpTestingController),
    el: fixture.nativeElement as HTMLElement,
  };
}

async function type(
  fixture: { whenStable(): Promise<unknown>; detectChanges(): void },
  el: HTMLElement,
  id: string,
  value: string,
) {
  await fixture.whenStable();
  const input = el.querySelector<HTMLInputElement>(`#${id}`)!;
  input.value = value;
  input.dispatchEvent(new Event('input'));
  fixture.detectChanges();
  await fixture.whenStable();
}

describe('Login', () => {
  it('offers both password and Google sign-in', () => {
    const { el } = setup();
    expect(el.textContent).toContain('登入 Auto Trade');
    expect(el.querySelector('#username')).toBeTruthy();
    expect(el.querySelector('#password')).toBeTruthy();
    expect(el.querySelector('.button-host')).toBeTruthy();
  });

  it('logs in with username and password', async () => {
    const { fixture, httpMock, el } = setup();
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigateByUrl').mockResolvedValue(true);
    await type(fixture, el, 'username', 'tester');
    await type(fixture, el, 'password', 'Str0ng-pass!');
    el.querySelector<HTMLFormElement>('form')!.dispatchEvent(new Event('submit'));

    const req = httpMock.expectOne('/api/auth/login');
    expect(req.request.body).toEqual({ username: 'tester', password: 'Str0ng-pass!' });
    req.flush({ token: 'tok', expiresAt: new Date(Date.now() + 60_000).toISOString(), user: USER });
    expect(TestBed.inject(AuthService).user()?.username).toBe('tester');
    expect(navigate).toHaveBeenCalledWith('/dashboard');
  });

  it('shows the server message on a wrong password without logging anyone out', async () => {
    const { fixture, httpMock, el } = setup();
    await type(fixture, el, 'username', 'tester');
    await type(fixture, el, 'password', 'wrong-pass');
    el.querySelector<HTMLFormElement>('form')!.dispatchEvent(new Event('submit'));
    httpMock
      .expectOne('/api/auth/login')
      .flush({ detail: '帳號或密碼錯誤' }, { status: 401, statusText: 'Unauthorized' });
    fixture.detectChanges();
    expect(el.textContent).toContain('帳號或密碼錯誤');
  });

  it('checks that both passwords match before registering', async () => {
    const { fixture, httpMock, el } = setup();
    el.querySelector<HTMLButtonElement>('.switch .link')!.click();
    fixture.detectChanges();
    await type(fixture, el, 'username', 'newbie');
    await type(fixture, el, 'password', 'Str0ng-pass!');
    await type(fixture, el, 'confirm', 'Different-1');
    el.querySelector<HTMLFormElement>('form')!.dispatchEvent(new Event('submit'));
    fixture.detectChanges();
    httpMock.expectNone('/api/auth/register');
    expect(el.textContent).toContain('兩次輸入的密碼不一樣');
  });
});
