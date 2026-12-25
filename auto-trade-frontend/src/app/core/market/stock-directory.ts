import { Injectable, inject } from '@angular/core';
import { Observable, catchError, map, of, shareReplay, tap } from 'rxjs';

import { MarketDataService, taipeiDate } from './market-data.service';

/** 搜尋用的股票清單（代號、名稱、市場、產業） */
export interface StockEntry {
  id: string;
  name: string;
  market: string | null;
  industry: string | null;
}

const CACHE_KEY = 'auto-trade.stock-directory';

const MARKET_LABELS: Record<string, string> = {
  twse: '上市',
  tpex: '上櫃',
  emerging: '興櫃',
};

export function marketLabel(m: string | null): string {
  return m ? (MARKET_LABELS[m] ?? m) : '';
}

/**
 * 全部股票的清單，給個股搜尋選單用。
 * 管理員讀資料庫（排程收集的股票基本資料）；會員用自己瀏覽器的 FinMind token 抓一次（1 次請求）。
 * 一天只抓一次，存在瀏覽器；沒有 token 就是空清單（還是可以直接輸入代號）。
 */
@Injectable({ providedIn: 'root' })
export class StockDirectoryService {
  private readonly market = inject(MarketDataService);
  private list$: Observable<StockEntry[]> | null = null;

  list(): Observable<StockEntry[]> {
    if (this.list$) return this.list$;
    const today = taipeiDate();
    const cached = readCache(today);
    if (cached) {
      this.list$ = of(cached);
      return this.list$;
    }
    const source = this.market.defaultSource();
    if (source === 'finmind' && !this.market.canUseFinmind()) return of([]);
    this.list$ = this.market.raw('TaiwanStockInfo', {}, source).pipe(
      map((rows) => toEntries(rows)),
      tap((list) => list.length && writeCache(today, list)),
      catchError(() => {
        this.list$ = null;
        return of([]);
      }),
      shareReplay(1),
    );
    return this.list$;
  }
}

/** FinMind／資料庫的 TaiwanStockInfo → 每檔一筆（同一檔可能有多個產業別） */
export function toEntries(rows: Record<string, unknown>[]): StockEntry[] {
  const byId = new Map<string, StockEntry>();
  for (const r of rows) {
    const id = String(r['stock_id'] ?? '').trim().toUpperCase();
    const name = String(r['stock_name'] ?? '').trim();
    if (!/^[0-9A-Z]{4,6}$/.test(id) || !name) continue;
    const industry = String(r['industry_category'] ?? '').trim() || null;
    const cur = byId.get(id);
    if (cur) {
      if (industry && !cur.industry?.includes(industry)) {
        cur.industry = cur.industry ? `${cur.industry}、${industry}` : industry;
      }
    } else {
      byId.set(id, { id, name, market: String(r['type'] ?? '').trim() || null, industry });
    }
  }
  return [...byId.values()].sort((a, b) => a.id.localeCompare(b.id));
}

/** 全形數字、英文轉半形，去掉空白 */
function normalize(q: string): string {
  return q
    .replace(/[！-～]/g, (c) => String.fromCharCode(c.charCodeAt(0) - 0xfee0))
    .replace(/\s+/g, '')
    .toUpperCase();
}

/** 名稱的字依序出現（例如「台積」「台電」都找得到台積電） */
function inOrder(name: string, q: string): boolean {
  let i = 0;
  for (const ch of name) {
    if (ch === q[i]) i++;
    if (i === q.length) return true;
  }
  return false;
}

/**
 * 模糊搜尋：代號或名稱都可以。排序：代號完全符合 > 代號開頭 > 名稱完全符合 > 名稱開頭 > 名稱包含
 * > 名稱的字依序出現 > 產業包含；同分代號短的、小的在前（一般股票排在權證、債券前面）。
 */
export function searchStocks(list: StockEntry[], query: string, limit = 8): StockEntry[] {
  const q = normalize(query);
  if (!q) return [];
  const scored: { e: StockEntry; s: number }[] = [];
  for (const e of list) {
    const name = e.name.toUpperCase();
    let s: number;
    if (e.id === q) s = 0;
    else if (e.id.startsWith(q)) s = 1;
    else if (name === q) s = 2;
    else if (name.startsWith(q)) s = 3;
    else if (name.includes(q)) s = 4;
    else if (q.length >= 2 && inOrder(name, q)) s = 5;
    else if (e.industry?.toUpperCase().includes(q)) s = 6;
    else continue;
    scored.push({ e, s });
  }
  scored.sort((a, b) => a.s - b.s || a.e.id.length - b.e.id.length || a.e.id.localeCompare(b.e.id));
  return scored.slice(0, limit).map((x) => x.e);
}

function readCache(today: string): StockEntry[] | null {
  try {
    const v = JSON.parse(localStorage.getItem(CACHE_KEY) ?? 'null');
    return v && v.date === today && Array.isArray(v.list) && v.list.length ? v.list : null;
  } catch {
    return null;
  }
}

function writeCache(today: string, list: StockEntry[]): void {
  try {
    localStorage.setItem(CACHE_KEY, JSON.stringify({ date: today, list }));
  } catch {
    // 存不下就每次重抓
  }
}
