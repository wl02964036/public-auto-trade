import { DatePipe } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { Component, OnInit, inject, signal } from '@angular/core';

import { environment } from '../../../environments/environment';
import { AppUser, ROLE_LABELS, loginIdOf, nameOf } from '../../core/auth/auth.model';
import { AuthService } from '../../core/auth/auth.service';
import { UserAvatar } from '../../shared/user-avatar/user-avatar';

/**
 * 使用者清單（管理員專用，唯讀）
 * 管理員只由後端設定的名單決定，網頁上無法新增或調整。
 */
@Component({
  selector: 'app-admin-users',
  imports: [DatePipe, UserAvatar],
  template: `
    @if (loading()) {
      <p class="hint">載入中…</p>
    } @else if (loadError()) {
      <p class="hint error">{{ loadError() }}</p>
    } @else {
      <p class="summary">
        共
        <span class="num">{{ users().length }}</span>
        位使用者。管理員由系統設定決定，無法在網頁上調整。
      </p>
      <ul class="list">
        @for (u of users(); track u.id) {
          <li class="row">
            <div class="who">
              <app-user-avatar [name]="nameOf(u)" [pictureUrl]="u.pictureUrl" />
              <div class="names">
                <span class="name">{{ u.displayName || '（未命名）' }}</span>
                <span class="email"
                  >{{ loginIdOf(u) }}
                  <span class="methods"
                    >{{ u.googleLinked ? 'Google' : ''
                    }}{{ u.googleLinked && u.hasPassword ? '・' : ''
                    }}{{ u.hasPassword ? '帳號密碼' : '' }}</span
                  ></span
                >
              </div>
            </div>
            <div class="meta">
              <span class="label">上次登入</span>
              <span class="num">{{ u.lastLoginAt | date: 'yyyy-MM-dd HH:mm' }}</span>
            </div>
            <span class="badge" [class.admin]="u.role === 'ADMIN'">{{ roleLabels[u.role] }}</span>
          </li>
        }
      </ul>
    }
  `,
  styles: `
    .summary,
    .hint {
      margin: 0 0 12px;
      color: var(--text-muted);
    }
    .error {
      color: var(--danger);
    }
    .methods {
      margin-left: 6px;
      font-size: 0.75rem;
      color: var(--text-muted);
    }
    .list {
      list-style: none;
      margin: 0;
      padding: 0;
      max-width: 900px;
      background: var(--panel);
      border: 1px solid var(--line);
      border-radius: var(--radius-lg);
    }
    .row {
      display: grid;
      grid-template-columns: minmax(0, 1fr) auto auto;
      align-items: center;
      gap: 16px;
      padding: 14px 16px;
      border-top: 1px solid var(--line);
    }
    .row:first-child {
      border-top: none;
    }
    .who {
      display: flex;
      align-items: center;
      gap: 12px;
      min-width: 0;
    }
    .names {
      display: flex;
      flex-direction: column;
      min-width: 0;
    }
    .name {
      font-weight: 500;
    }
    .email {
      color: var(--text-muted);
      font-size: 0.875rem;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }
    .meta {
      display: flex;
      flex-direction: column;
      font-size: 0.875rem;
    }
    .label {
      color: var(--text-muted);
      font-size: 0.75rem;
    }
    .badge {
      padding: 4px 12px;
      border-radius: 999px;
      background: var(--raised);
      font-size: 0.8125rem;
    }
    .badge.admin {
      background: var(--accent-soft);
      color: var(--accent);
    }
    @media (max-width: 767.98px) {
      .row {
        grid-template-columns: minmax(0, 1fr) auto;
      }
      .meta {
        display: none;
      }
    }
  `,
})
export class AdminUsers implements OnInit {
  private readonly http = inject(HttpClient);
  protected readonly auth = inject(AuthService);
  protected readonly roleLabels = ROLE_LABELS;
  protected readonly nameOf = nameOf;
  protected readonly loginIdOf = loginIdOf;

  protected readonly users = signal<AppUser[]>([]);
  protected readonly loading = signal(true);
  protected readonly loadError = signal('');

  ngOnInit(): void {
    this.http.get<AppUser[]>(`${environment.apiBaseUrl}/api/admin/users`).subscribe({
      next: (users) => {
        this.users.set(users);
        this.loading.set(false);
      },
      error: () => {
        this.loadError.set('無法載入使用者清單');
        this.loading.set(false);
      },
    });
  }
}
