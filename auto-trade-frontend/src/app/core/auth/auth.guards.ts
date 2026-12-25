import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';

import { Role } from './auth.model';
import { AuthService } from './auth.service';

/**
 * 路由守衛：需要某個角色才能進入的頁面
 * - 未登入 → 導到登入頁，登入後回到原本頁面
 * - 已登入但權限不足 → 導回總覽
 *
 * 注意：這只是畫面上的保護，真正的權限檢查在後端（SecurityConfig）
 */
export function requireRole(role: Role): CanActivateFn {
  return (_route, state) => {
    const auth = inject(AuthService);
    const router = inject(Router);
    if (auth.hasRole(role)) {
      return true;
    }
    if (!auth.isLoggedIn()) {
      return router.createUrlTree(['/login'], { queryParams: { returnUrl: state.url } });
    }
    return router.createUrlTree(['/dashboard']);
  };
}
