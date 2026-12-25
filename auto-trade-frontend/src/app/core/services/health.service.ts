import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';

import { environment } from '../../../environments/environment';
import { DatabaseHealthResponse, HealthResponse } from '../models/health.model';

@Injectable({ providedIn: 'root' })
export class HealthService {
  private readonly http = inject(HttpClient);
  private readonly baseUrl = environment.apiBaseUrl;

  /** 檢查後端是否正常運作 */
  check(): Observable<HealthResponse> {
    return this.http.get<HealthResponse>(`${this.baseUrl}/api/health`);
  }

  /** 檢查後端到資料庫的連線（資料庫休眠中時，第一次會花幾秒喚醒） */
  checkDatabase(): Observable<DatabaseHealthResponse> {
    return this.http.get<DatabaseHealthResponse>(`${this.baseUrl}/api/health/db`);
  }
}
