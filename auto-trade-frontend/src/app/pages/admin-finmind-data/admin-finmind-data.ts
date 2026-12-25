import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';

import { FinmindTokenService } from '../../core/finmind/finmind-token.service';

interface FinmindQuery {
  dataset: string;
  dataId: string;
  startDate: string;
  endDate: string;
}

interface FinmindRawData {
  count: number;
  rows: Record<string, unknown>[];
}

/** 收到額度用完、IP 封鎖、token 無效時，暫停查詢多久（依 FinMind IP 封鎖政策，不要一直重試） */
const COOLDOWN_MS = 10 * 60 * 1000;
const MAX_DAYS = 400;

/** 常用的 dataset（也可以輸入其他名稱） */
export const COMMON_DATASETS: { name: string; label: string; needsId: boolean }[] = [
  { name: 'TaiwanStockPrice', label: '日K（個股或 TAIEX / TPEx）', needsId: true },
  { name: 'TaiwanStockInstitutionalInvestorsBuySell', label: '個股三大法人', needsId: true },
  { name: 'TaiwanStockTotalInstitutionalInvestors', label: '大盤三大法人', needsId: false },
  { name: 'TaiwanStockMarginPurchaseShortSale', label: '個股融資融券', needsId: true },
  { name: 'TaiwanStockTotalMarginPurchaseShortSale', label: '大盤融資融券', needsId: false },
  { name: 'TaiwanStockPER', label: '本益比、股價淨值比', needsId: true },
  { name: 'TaiwanStockMonthRevenue', label: '月營收', needsId: true },
  { name: 'TaiwanStockNews', label: '新聞', needsId: true },
  { name: 'TaiwanStockInfo', label: '股票基本資料', needsId: false },
  { name: 'TaiwanStockTradingDate', label: '交易日', needsId: false },
];

const MAX_RENDERED_ROWS = 500;

/**
 * 管理員用：直接帶參數查 FinMind 原始回應，用來確認資料長什麼樣子（例如排程驗證不過的那幾天）。
 * 由瀏覽器用管理員自己存在瀏覽器的 token 直接查 FinMind（走自己的網路），不經過後端、不寫入資料庫。
 */
@Component({
  selector: 'app-admin-finmind-data',
  imports: [FormsModule, RouterLink],
  templateUrl: './admin-finmind-data.html',
  styleUrl: './admin-finmind-data.scss',
})
export class AdminFinmindData {
  private readonly http = inject(HttpClient);
  protected readonly tokens = inject(FinmindTokenService);
  private blockedUntil = 0;
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);

  protected readonly datasets = COMMON_DATASETS;
  protected query: FinmindQuery = {
    dataset: 'TaiwanStockTotalMarginPurchaseShortSale',
    dataId: '',
    // 預設查最近一週，日期欄位一打開就有值，查詢按鈕可以直接按
    startDate: daysAgo(7),
    endDate: daysAgo(0),
  };
  protected filter = signal('');

  protected readonly loading = signal(false);
  protected readonly error = signal('');
  protected readonly result = signal<FinmindRawData | null>(null);

  protected readonly columns = computed(() => {
    const keys = new Set<string>();
    for (const row of this.result()?.rows ?? []) Object.keys(row).forEach((k) => keys.add(k));
    return [...keys];
  });

  protected readonly visibleRows = computed(() => {
    const rows = this.result()?.rows ?? [];
    const f = this.filter().trim().toLowerCase();
    const matched = f
      ? rows.filter((r) => Object.values(r).some((v) => String(v).toLowerCase().includes(f)))
      : rows;
    return { total: matched.length, rows: matched.slice(0, MAX_RENDERED_ROWS) };
  });

  constructor() {
    // 支援用網址帶參數，例如 ?dataset=...&start_date=2023-11-08
    const p = this.route.snapshot.queryParamMap;
    if (p.get('dataset')) {
      this.query = {
        dataset: p.get('dataset') ?? '',
        dataId: p.get('data_id') ?? '',
        startDate: p.get('start_date') ?? '',
        endDate: p.get('end_date') ?? '',
      };
      if (this.query.startDate) this.search();
    }
  }

  protected search(): void {
    const q = this.query;
    if (!q.dataset.trim() || !q.startDate) return;
    if (!this.tokens.hasToken()) {
      this.error.set('請先到「設定 › FinMind Token」設定瀏覽器 token');
      return;
    }
    if (Date.now() < this.blockedUntil) {
      this.error.set('剛剛 FinMind 拒絕了查詢，暫停 10 分鐘，避免一直呼叫被封鎖');
      return;
    }
    const end = q.endDate || q.startDate;
    const days = (new Date(end).getTime() - new Date(q.startDate).getTime()) / 86400000;
    if (days < 0 || days > MAX_DAYS) {
      this.error.set(`日期區間需在 ${MAX_DAYS} 天內，且結束日不可早於開始日`);
      return;
    }
    if (
      !/^[A-Za-z]{3,60}$/.test(q.dataset.trim()) ||
      !/^[A-Za-z0-9_]{0,20}$/.test(q.dataId.trim())
    ) {
      this.error.set('dataset 或代號格式不正確');
      return;
    }

    this.loading.set(true);
    this.error.set('');
    void this.router.navigate([], {
      queryParams: {
        dataset: q.dataset.trim(),
        data_id: q.dataId.trim() || null,
        start_date: q.startDate,
        end_date: q.endDate || null,
      },
      replaceUrl: true,
    });
    const params: Record<string, string> = {
      dataset: q.dataset.trim(),
      start_date: q.startDate,
      end_date: end,
    };
    if (q.dataId.trim()) params['data_id'] = q.dataId.trim();
    // 瀏覽器直接呼叫 FinMind 資料 API 時，token 放在網址參數（token=）而不是 Authorization header：
    // 加了自訂 header 會觸發 CORS 預檢（OPTIONS），FinMind 的資料 API 不接受，瀏覽器就會擋下
    params['token'] = this.tokens.token() ?? '';
    this.http
      .get<{ status: number; msg: string; data?: Record<string, unknown>[] }>(
        FinmindTokenService.DATA_URL,
        { params },
      )
      .subscribe({
        next: (res) => {
          this.loading.set(false);
          if (res.status !== 200 || !res.data) {
            this.result.set(null);
            this.error.set(`FinMind 回應異常：${res.msg}`);
            return;
          }
          this.result.set({ count: res.data.length, rows: res.data });
        },
        error: (err: HttpErrorResponse) => {
          this.result.set(null);
          this.loading.set(false);
          if ([401, 402, 403].includes(err.status) || err.status === 400) {
            this.blockedUntil = Date.now() + COOLDOWN_MS;
          }
          const msg = (err.error as { msg?: string } | null)?.msg;
          this.error.set(
            err.status === 402
              ? 'FinMind 額度已用完（帳號或 IP），暫停查詢 10 分鐘'
              : err.status === 403
                ? 'FinMind 拒絕存取（可能 IP 被暫時封鎖），暫停查詢 10 分鐘'
                : err.status === 401 || err.status === 400
                  ? `token 或參數有誤：${msg ?? `HTTP ${err.status}`}（暫停 10 分鐘）`
                  : err.status === 0
                    ? '瀏覽器無法連到 FinMind（網路或跨網域限制，可按 F12 看 Console 的錯誤）'
                    : `FinMind 回應錯誤：${msg ?? `HTTP ${err.status}`}`,
          );
        },
      });
  }

  protected copyJson(): void {
    const res = this.result();
    if (res) void navigator.clipboard?.writeText(JSON.stringify(res.rows, null, 2));
  }

  protected format(value: unknown): string {
    if (value === null || value === undefined) return '—';
    return typeof value === 'object' ? JSON.stringify(value) : String(value);
  }

  protected isNumber(value: unknown): boolean {
    return typeof value === 'number';
  }
}

/** 台灣日期（YYYY-MM-DD），n 天前 */
function daysAgo(n: number): string {
  const d = new Date(Date.now() - n * 86400000);
  return d.toLocaleDateString('sv-SE', { timeZone: 'Asia/Taipei' });
}
