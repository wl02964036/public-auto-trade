import { DatePipe } from '@angular/common';
import { Component, OnInit, inject } from '@angular/core';

import { ROLE_LABELS, loginIdOf, nameOf } from '../../core/auth/auth.model';
import { AuthService } from '../../core/auth/auth.service';
import { UserAvatar } from '../../shared/user-avatar/user-avatar';
import { LoginMethods } from './login-methods';

@Component({
  selector: 'app-account',
  imports: [DatePipe, UserAvatar, LoginMethods],
  template: `
    @if (auth.user(); as u) {
      <section class="card">
        <div class="profile">
          <app-user-avatar [name]="nameOf(u)" [pictureUrl]="u.pictureUrl" />
          <div>
            <h2>{{ nameOf(u) }}</h2>
            <p class="email">{{ loginIdOf(u) }}</p>
          </div>
        </div>
        <dl>
          <dt>角色</dt>
          <dd>
            <span class="badge" [class.admin]="u.role === 'ADMIN'">{{ roleLabels[u.role] }}</span>
          </dd>
          <dt>加入時間</dt>
          <dd class="num">{{ u.createdAt | date: 'yyyy-MM-dd HH:mm' }}</dd>
          <dt>上次登入</dt>
          <dd class="num">{{ u.lastLoginAt | date: 'yyyy-MM-dd HH:mm' }}</dd>
        </dl>
        <button type="button" class="logout" (click)="auth.logout()">登出</button>
      </section>
      <app-login-methods />
    }
  `,
  styles: `
    .card {
      max-width: 560px;
      padding: 24px;
      background: var(--panel);
      border: 1px solid var(--line);
      border-radius: var(--radius-lg);
    }
    .profile {
      display: flex;
      align-items: center;
      gap: 16px;
      --avatar-size: 56px;
    }
    h2 {
      margin: 0;
      font-size: 1.125rem;
    }
    .email {
      margin: 2px 0 0;
      color: var(--text-muted);
      word-break: break-all;
    }
    dl {
      display: grid;
      grid-template-columns: max-content 1fr;
      gap: 10px 20px;
      margin: 20px 0;
      padding-top: 16px;
      border-top: 1px solid var(--line);
    }
    dt {
      color: var(--text-muted);
    }
    dd {
      margin: 0;
    }
    .badge {
      padding: 2px 10px;
      border-radius: 999px;
      background: var(--raised);
      font-size: 0.8125rem;
    }
    .badge.admin {
      background: var(--accent-soft);
      color: var(--accent);
    }
    .logout {
      padding: 8px 18px;
      border: 1px solid var(--line);
      border-radius: var(--radius);
      background: var(--raised);
      color: var(--text);
      cursor: pointer;
    }
    .logout:hover {
      border-color: var(--danger);
      color: var(--danger);
    }
  `,
})
export class Account implements OnInit {
  protected readonly auth = inject(AuthService);
  protected readonly roleLabels = ROLE_LABELS;
  protected readonly nameOf = nameOf;
  protected readonly loginIdOf = loginIdOf;

  ngOnInit(): void {
    // 取得最新資料（例如角色剛被管理員調整）
    this.auth.refreshUser().subscribe({ error: () => undefined });
  }
}
