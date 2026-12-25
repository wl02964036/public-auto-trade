import { HttpErrorResponse, HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { catchError, throwError } from 'rxjs';

import { environment } from '../../../environments/environment';
import { AuthService } from './auth.service';

/**
 * 呼叫我們自己的後端時，自動帶上登入憑證：Authorization: Bearer <token>
 * 後端回 401（憑證過期或無效）時自動登出
 */
export const authInterceptor: HttpInterceptorFn = (req, next) => {
  const auth = inject(AuthService);
  const token = auth.token;
  const isOurApi = req.url.startsWith(`${environment.apiBaseUrl}/api/`);

  if (!token || !isOurApi) {
    return next(req);
  }

  return next(req.clone({ setHeaders: { Authorization: `Bearer ${token}` } })).pipe(
    catchError((err: unknown) => {
      // 登入 API 回 401 代表帳號或密碼錯誤，不是登入過期
      const isLoginApi = req.url.startsWith(`${environment.apiBaseUrl}/api/auth/`);
      if (err instanceof HttpErrorResponse && err.status === 401 && !isLoginApi) {
        auth.logout();
      }
      return throwError(() => err);
    }),
  );
};
