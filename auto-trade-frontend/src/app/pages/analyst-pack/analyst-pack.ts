import { Component, OnInit, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';

import { AdminApiService } from '../../core/admin/admin-api.service';
import { AnalystPack as Pack, PackStock } from '../../core/analyst/analyst.model';
import * as f from '../../core/market/format';

const DATASET_LABELS: Partial<Record<string, string>> = {
  price: '股價',
  institutional: '法人',
  margin: '融資券',
  valuation: '本益比',
  revenue: '月營收',
  financials: '季報',
};

/**
 * 資料包預覽（管理員）：AI 分析師會讀到的完全一樣的數字。
 * 先在這裡核對漲跌停、均線、賣壓區、持股現值算得對不對，再接上 AI。
 */
@Component({
  selector: 'app-analyst-pack',
  imports: [RouterLink],
  templateUrl: './analyst-pack.html',
  styleUrls: ['../market/market-page.scss', './analyst-pack.scss'],
})
export class AnalystPack implements OnInit {
  private readonly api = inject(AdminApiService);
  protected readonly f = f;
  protected readonly labels = DATASET_LABELS;

  protected readonly pack = signal<Pack | null>(null);
  protected readonly error = signal<string | null>(null);

  protected hasDerived(s: PackStock): boolean {
    return !!s.financials?.some((q) => q.q4Derived);
  }
  /** 海外行情每個代號的最新一筆 */
  protected readonly globals = computed(() =>
    Object.entries(this.pack()?.global ?? {}).map(([symbol, g]) => ({
      symbol,
      name: g.name,
      last: g.rows[0] ?? null,
    })),
  );
  /** 美股新聞：大盤加上每檔個股，依時間排（新到舊） */
  protected readonly usNews = computed(() => {
    const n = this.pack()?.usNews;
    if (!n) return [];
    const rows = [
      ...n.market.map((x) => ({ ...x, symbol: '大盤' })),
      ...Object.entries(n.company).flatMap(([symbol, list]) => list.map((x) => ({ ...x, symbol }))),
    ];
    return rows.sort((a, b) => b.time.localeCompare(a.time));
  });
  protected readonly showJson = signal(false);
  protected readonly copied = signal(false);

  ngOnInit(): void {
    this.api.analystPack().subscribe({
      next: (p) => this.pack.set(p),
      error: () => this.error.set('讀取資料包失敗，請稍後再試'),
    });
  }

  protected json(): string {
    return JSON.stringify(this.pack(), null, 2);
  }

  protected copy(): void {
    navigator.clipboard?.writeText(this.json()).then(
      () => {
        this.copied.set(true);
        setTimeout(() => this.copied.set(false), 1500);
      },
      () => this.copied.set(false),
    );
  }

  protected entries(s: PackStock): [string, string | null][] {
    return Object.entries(s.completeness);
  }

  protected investor(m: Record<string, number> | null | undefined, k: string): number | null {
    return m?.[k] ?? null;
  }
}
