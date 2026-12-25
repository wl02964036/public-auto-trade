import { DatePipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { Component, OnInit, inject, signal } from '@angular/core';

import { RouterLink } from '@angular/router';

import { environment } from '../../../environments/environment';
import { ServerFinmindStatus } from '../../core/admin/admin.model';
import { AdminApiService } from '../../core/admin/admin-api.service';
import { AuthService } from '../../core/auth/auth.service';
import { PwaService } from '../../core/pwa/pwa.service';
import { FinmindTokenService } from '../../core/finmind/finmind-token.service';
import { DatabaseHealthResponse, HealthResponse } from '../../core/models/health.model';
import { HealthService } from '../../core/services/health.service';

type ConnectionState = 'loading' | 'connected' | 'error';

/** 連不到後端時的提示：正式環境多半是伺服器剛被喚醒，本機則多半是後端沒開 */
const BACKEND_UNREACHABLE = environment.production
  ? '無法連線到後端，伺服器可能正在啟動，請約 1 分鐘後按「重新檢查」'
  : '無法連線到後端，請確認後端是否已啟動（port 8080）';

@Component({
  selector: 'app-dashboard',
  imports: [DatePipe, RouterLink],
  templateUrl: './dashboard.html',
  styleUrl: './dashboard.scss',
})
export class Dashboard implements OnInit {
  private readonly healthService = inject(HealthService);
  protected readonly auth = inject(AuthService);
  protected readonly pwa = inject(PwaService);
  protected readonly finmind = inject(FinmindTokenService);
  private readonly adminApi = inject(AdminApiService);

  // 伺服器端 FinMind token（管理員排程用）
  protected readonly serverFinmind = signal<ServerFinmindStatus | null>(null);
  protected readonly serverFinmindError = signal('');

  // 後端
  protected readonly state = signal<ConnectionState>('loading');
  protected readonly health = signal<HealthResponse | null>(null);
  protected readonly errorMessage = signal('');

  // 資料庫
  protected readonly dbState = signal<ConnectionState>('loading');
  protected readonly dbHealth = signal<DatabaseHealthResponse | null>(null);
  protected readonly dbErrorMessage = signal('');

  ngOnInit(): void {
    // 系統狀態只有管理員看得到（資料庫狀態後端也會擋）
    if (this.auth.isAdmin()) {
      this.checkBackend();
      this.checkDatabase();
      this.checkServerFinmind();
    }
  }

  checkServerFinmind(): void {
    this.serverFinmindError.set('');
    this.adminApi.finmindStatus().subscribe({
      next: (res) => this.serverFinmind.set(res),
      error: (err: HttpErrorResponse) =>
        this.serverFinmindError.set(err.status ? `HTTP ${err.status}` : '無法連線到後端'),
    });
  }

  checkBackend(): void {
    this.state.set('loading');
    this.healthService.check().subscribe({
      next: (res) => {
        this.health.set(res);
        this.state.set('connected');
      },
      error: (err: HttpErrorResponse) => {
        this.health.set(null);
        this.errorMessage.set(err.status ? `HTTP ${err.status}` : BACKEND_UNREACHABLE);
        this.state.set('error');
      },
    });
  }

  checkDatabase(): void {
    this.dbState.set('loading');
    this.healthService.checkDatabase().subscribe({
      next: (res) => {
        this.dbHealth.set(res);
        this.dbState.set('connected');
      },
      error: (err: HttpErrorResponse) => {
        this.dbHealth.set(null);
        this.dbErrorMessage.set(
          err.status === 503
            ? '後端連不到資料庫，請檢查連線設定（本機為 application-local.yml）'
            : err.status
              ? `HTTP ${err.status}`
              : '無法連線到後端',
        );
        this.dbState.set('error');
      },
    });
  }
}
