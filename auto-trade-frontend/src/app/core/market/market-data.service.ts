import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, catchError, map, shareReplay, throwError } from 'rxjs';

import { environment } from '../../../environments/environment';
import { AuthService } from '../auth/auth.service';
import { FinmindTokenService } from '../finmind/finmind-token.service';
import {
  DailyBar,
  InstitutionalDay,
  MarketMarginDay,
  MonthRevenue,
  RawRow,
  ShareholdingDay,
  ShortBalanceDay,
  StockInfo,
  StockMarginDay,
  ValuationDay,
} from './market.model';
import {
  toBars,
  toInstitutional,
  toMarketMargin,
  toRevenue,
  toShareholding,
  toShortBalance,
  toStockInfo,
  toStockMargin,
  toValuation,
} from './market.normalize';

/**
 * database：管理員，讀後端資料庫（排程收集，只給管理員看）
 * finmind：會員（或管理員查追蹤清單以外的股票），用自己存在瀏覽器的 token 直接查 FinMind
 */
export type MarketSource = 'database' | 'finmind';

/**
 * 個股頁（總覽、技術、基本面）共用的股價期間：5 年多一點。
 * 用同一個期間，切換分頁時會用到同一份快取，不會重複花 FinMind 額度。
 */
export const PRICE_HISTORY_DAYS = 5 * 365 + 60;
/** 估值（本益比、淨值比）期間：5 年 */
export const VALUATION_HISTORY_DAYS = 5 * 365;
/**
 * 月營收期間：6 年（第一年拿來算年增率）。
 * 管理員走後端資料庫時，後端單次最多 7 年（AdminMarketController.MAX_DAYS），這裡的期間都要在那之內。
 */
export const REVENUE_HISTORY_DAYS = 6 * 365;
/** 法人、融資融券期間：約 120 個交易日（個股總覽與籌碼頁共用快取） */
export const CHIP_HISTORY_DAYS = 180;
/** 外資持股期間：1 年 */
export const SHAREHOLDING_HISTORY_DAYS = 365;

export type MarketErrorKind = 'no-token' | 'quota' | 'blocked' | 'auth' | 'network' | 'other';

export class MarketDataError extends Error {
  constructor(
    readonly kind: MarketErrorKind,
    message: string,
  ) {
    super(message);
  }
}

interface FinmindLikeResponse {
  msg: string;
  status: number;
  data?: RawRow[];
}

/** 同一個查詢 10 分鐘內共用結果，避免切換頁面就重查、浪費額度 */
const CACHE_MS = 10 * 60 * 1000;

@Injectable({ providedIn: 'root' })
export class MarketDataService {
  private readonly http = inject(HttpClient);
  private readonly auth = inject(AuthService);
  private readonly tokens = inject(FinmindTokenService);
  private readonly cache = new Map<string, { at: number; data: Observable<RawRow[]> }>();
  /** FinMind 拒絕（額度、封鎖）後暫停呼叫到這個時間，依 FinMind IP 封鎖政策不要一直重試 */
  private finmindBlockedUntil = 0;

  defaultSource(): MarketSource {
    return this.auth.isAdmin() ? 'database' : 'finmind';
  }

  canUseFinmind(): boolean {
    return this.tokens.hasToken();
  }

  raw(
    dataset: string,
    params: Record<string, string>,
    source = this.defaultSource(),
  ): Observable<RawRow[]> {
    if (source === 'finmind') {
      if (!this.tokens.hasToken()) {
        return throwError(() => new MarketDataError('no-token', '尚未設定 FinMind Token'));
      }
      if (Date.now() < this.finmindBlockedUntil) {
        return throwError(
          () => new MarketDataError('blocked', 'FinMind 剛剛拒絕了查詢，暫停一段時間後再試'),
        );
      }
    }
    const key = `${source}|${dataset}|${JSON.stringify(params)}|${this.auth.user()?.id ?? ''}`;
    const hit = this.cache.get(key);
    if (hit && Date.now() - hit.at < CACHE_MS) return hit.data;

    const request =
      source === 'database'
        ? this.http.get<FinmindLikeResponse>(`${environment.apiBaseUrl}/api/admin/market/data`, {
            params: { dataset, ...params },
          })
        : // token 放網址參數，不加 Authorization header，避免 CORS 預檢被擋
          this.http.get<FinmindLikeResponse>(FinmindTokenService.DATA_URL, {
            params: { dataset, ...params, token: this.tokens.token() ?? '' },
          });

    const data = request.pipe(
      map((res) => {
        if (res.status !== 200 || !res.data) {
          throw new MarketDataError('other', `資料來源回應異常：${res.msg}`);
        }
        return res.data;
      }),
      catchError((err: unknown) => {
        this.cache.delete(key);
        return throwError(() => this.toError(err, source));
      }),
      shareReplay(1),
    );
    this.cache.set(key, { at: Date.now(), data });
    return data;
  }

  // ---------------------------------------------------------------- 常用查詢

  bars(id: string, start: string, end: string, source?: MarketSource): Observable<DailyBar[]> {
    return this.raw('TaiwanStockPrice', range(id, start, end), source).pipe(map(toBars));
  }

  stockInstitutional(
    id: string,
    start: string,
    end: string,
    source?: MarketSource,
  ): Observable<InstitutionalDay[]> {
    return this.raw('TaiwanStockInstitutionalInvestorsBuySell', range(id, start, end), source).pipe(
      map(toInstitutional),
    );
  }

  marketInstitutional(
    start: string,
    end: string,
    source?: MarketSource,
  ): Observable<InstitutionalDay[]> {
    return this.raw('TaiwanStockTotalInstitutionalInvestors', range(null, start, end), source).pipe(
      map(toInstitutional),
    );
  }

  shortBalance(
    id: string,
    start: string,
    end: string,
    source?: MarketSource,
  ): Observable<ShortBalanceDay[]> {
    return this.raw('TaiwanDailyShortSaleBalances', range(id, start, end), source).pipe(
      map(toShortBalance),
    );
  }

  shareholding(
    id: string,
    start: string,
    end: string,
    source?: MarketSource,
  ): Observable<ShareholdingDay[]> {
    return this.raw('TaiwanStockShareholding', range(id, start, end), source).pipe(
      map(toShareholding),
    );
  }

  stockMargin(
    id: string,
    start: string,
    end: string,
    source?: MarketSource,
  ): Observable<StockMarginDay[]> {
    return this.raw('TaiwanStockMarginPurchaseShortSale', range(id, start, end), source).pipe(
      map(toStockMargin),
    );
  }

  marketMargin(start: string, end: string, source?: MarketSource): Observable<MarketMarginDay[]> {
    return this.raw(
      'TaiwanStockTotalMarginPurchaseShortSale',
      range(null, start, end),
      source,
    ).pipe(map(toMarketMargin));
  }

  valuation(
    id: string,
    start: string,
    end: string,
    source?: MarketSource,
  ): Observable<ValuationDay[]> {
    return this.raw('TaiwanStockPER', range(id, start, end), source).pipe(map(toValuation));
  }

  revenue(
    id: string,
    start: string,
    end: string,
    source?: MarketSource,
  ): Observable<MonthRevenue[]> {
    return this.raw('TaiwanStockMonthRevenue', range(id, start, end), source).pipe(map(toRevenue));
  }

  info(id: string, source?: MarketSource): Observable<StockInfo | null> {
    return this.raw('TaiwanStockInfo', { data_id: id }, source).pipe(
      map((rows) => toStockInfo(id, rows)),
    );
  }

  private toError(err: unknown, source: MarketSource): MarketDataError {
    if (err instanceof MarketDataError) return err;
    if (!(err instanceof HttpErrorResponse)) return new MarketDataError('other', String(err));
    if (source === 'database') {
      return new MarketDataError(
        err.status === 0 ? 'network' : 'other',
        err.status === 0
          ? '無法連線到後端，伺服器可能正在啟動'
          : `後端回應錯誤（HTTP ${err.status}）`,
      );
    }
    switch (err.status) {
      case 402:
        this.finmindBlockedUntil = Date.now() + 10 * 60 * 1000;
        return new MarketDataError('quota', 'FinMind 額度已用完（帳號或 IP），10 分鐘後再試');
      case 403:
        this.finmindBlockedUntil = Date.now() + 35 * 60 * 1000;
        return new MarketDataError(
          'blocked',
          'FinMind 拒絕存取（可能 IP 被暫時封鎖），35 分鐘後再試',
        );
      case 400:
      case 401:
        this.finmindBlockedUntil = Date.now() + 10 * 60 * 1000;
        return new MarketDataError('auth', 'FinMind Token 無效或方案等級不足，請到設定檢查');
      case 0:
        return new MarketDataError('network', '瀏覽器無法連到 FinMind');
      default:
        return new MarketDataError('other', `FinMind 回應錯誤（HTTP ${err.status}）`);
    }
  }
}

function range(id: string | null, start: string, end: string): Record<string, string> {
  const p: Record<string, string> = { start_date: start, end_date: end };
  if (id) p['data_id'] = id;
  return p;
}

/** 台灣日期（YYYY-MM-DD），n 天前 */
export function taipeiDate(daysAgo = 0): string {
  return new Date(Date.now() - daysAgo * 86400000).toLocaleDateString('sv-SE', {
    timeZone: 'Asia/Taipei',
  });
}
