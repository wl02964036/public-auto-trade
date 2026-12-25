import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';

import { environment } from '../../../environments/environment';
import {
  BrokerSetting,
  DcaPlan,
  Dividend,
  LotKind,
  NewDividend,
  NewTrade,
  Trade,
  UserStock,
} from './my-stock.model';

/** 本人的自選股、持股、交易、定期定額、券商設定（後端只會讀寫登入者自己的資料） */
@Injectable({ providedIn: 'root' })
export class MyStockService {
  private readonly http = inject(HttpClient);
  private readonly base = `${environment.apiBaseUrl}/api/me`;

  list(): Observable<UserStock[]> {
    return this.http.get<UserStock[]>(`${this.base}/stocks`);
  }

  save(stockId: string, note: string | null): Observable<UserStock> {
    return this.http.put<UserStock>(`${this.stock(stockId)}`, { note });
  }

  remove(stockId: string): Observable<void> {
    return this.http.delete<void>(this.stock(stockId));
  }

  saveLot(stockId: string, kind: LotKind, shares: number, cost: number): Observable<UserStock> {
    return this.http.put<UserStock>(`${this.stock(stockId)}/lots/${kind}`, { shares, cost });
  }

  removeLot(stockId: string, kind: LotKind): Observable<UserStock> {
    return this.http.delete<UserStock>(`${this.stock(stockId)}/lots/${kind}`);
  }

  savePlan(stockId: string, plan: DcaPlan): Observable<UserStock> {
    return this.http.put<UserStock>(`${this.stock(stockId)}/dca`, plan);
  }

  removePlan(stockId: string): Observable<UserStock> {
    return this.http.delete<UserStock>(`${this.stock(stockId)}/dca`);
  }

  trades(limit = 200): Observable<Trade[]> {
    return this.http.get<Trade[]>(`${this.base}/trades`, { params: { limit: String(limit) } });
  }

  /** 定期定額預填該月已經有了，後端回 204（null） */
  addTrade(trade: NewTrade): Observable<Trade | null> {
    return this.http.post<Trade | null>(`${this.base}/trades`, trade);
  }

  confirm(
    id: number,
    body: { tradeDate: string; shares: number; amount: number; fee: number },
  ): Observable<Trade> {
    return this.http.post<Trade>(`${this.base}/trades/${id}/confirm`, body);
  }

  /** 刪除交易，持股一起還原；keepLot = 只刪紀錄、不動持股 */
  deleteTrade(id: number, keepLot = false): Observable<void> {
    return this.http.delete<void>(`${this.base}/trades/${id}${keepLot ? '?keepLot=true' : ''}`);
  }

  dividends(): Observable<Dividend[]> {
    return this.http.get<Dividend[]>(`${this.base}/dividends`);
  }

  /** 預填的同一個除權息日已經有了回傳 null（204） */
  addDividend(d: NewDividend): Observable<Dividend | null> {
    return this.http.post<Dividend | null>(`${this.base}/dividends`, d);
  }

  confirmDividend(
    id: number,
    body: { payDate: string | null; cashAmount: number; stockShares: number },
  ): Observable<Dividend> {
    return this.http.post<Dividend>(`${this.base}/dividends/${id}/confirm`, body);
  }

  deleteDividend(id: number, keepLot = false): Observable<void> {
    return this.http.delete<void>(`${this.base}/dividends/${id}${keepLot ? '?keepLot=true' : ''}`);
  }

  budget(): Observable<{ amount: number | null }> {
    return this.http.get<{ amount: number | null }>(`${this.base}/budget`);
  }

  saveBudget(amount: number): Observable<{ amount: number | null }> {
    return this.http.put<{ amount: number | null }>(`${this.base}/budget`, { amount });
  }

  broker(): Observable<BrokerSetting> {
    return this.http.get<BrokerSetting>(`${this.base}/broker`);
  }

  saveBroker(setting: BrokerSetting): Observable<BrokerSetting> {
    return this.http.put<BrokerSetting>(`${this.base}/broker`, setting);
  }

  private stock(stockId: string): string {
    return `${this.base}/stocks/${encodeURIComponent(stockId)}`;
  }
}
