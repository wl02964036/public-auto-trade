/** 對應後端 GET /api/health 的回傳格式 */
export interface HealthResponse {
  status: 'UP' | 'DOWN';
  application: string;
  version: string;
  message: string;
  timestamp: string;
}

/** 對應後端 GET /api/health/db 的回傳格式 */
export interface DatabaseHealthResponse {
  status: 'UP' | 'DOWN';
  /** 例如 PostgreSQL 18.0；連線失敗時為 null */
  database: string | null;
  latencyMs: number | null;
  message: string;
  timestamp: string;
}
