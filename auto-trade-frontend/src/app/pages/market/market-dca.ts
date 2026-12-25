import { Component, DestroyRef, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';

import { AuthService } from '../../core/auth/auth.service';
import { DcaResult, dcaBacktest } from '../../core/market/dca';
import { loadInto, loadable } from '../../core/market/loadable';
import { DailyBar, StockInfo } from '../../core/market/market.model';
import {
  MarketDataService,
  PRICE_HISTORY_DAYS,
  taipeiDate,
} from '../../core/market/market-data.service';
import * as f from '../../core/market/format';
import { BrokerSetting, CATHAY } from '../../core/mystock/my-stock.model';
import { MyStockService } from '../../core/mystock/my-stock.service';
import { CompareChart, ComparePoint } from '../../shared/charts/compare-chart';
import { StockTabs } from '../../shared/stock-picker/stock-tabs';
import { StockPicker, StockSelection } from '../../shared/stock-picker/stock-picker';

/** 7 年要另外查（其他頁籤用 5 年多，共用快取） */
const LONG_DAYS = 7 * 365 + 30;
const SETTINGS_KEY = 'auto-trade.dca-settings';

interface Settings {
  amount: number;
  day: number;
  years: number;
  reinvest: boolean;
}

const DEFAULTS: Settings = { amount: 5000, day: 6, years: 5, reinvest: true };

function loadSettings(): Settings {
  try {
    const raw = localStorage.getItem(SETTINGS_KEY);
    if (!raw) return DEFAULTS;
    const s = JSON.parse(raw) as Partial<Settings>;
    return {
      amount: Number(s.amount) > 0 ? Number(s.amount) : DEFAULTS.amount,
      day: Number(s.day) >= 1 && Number(s.day) <= 28 ? Number(s.day) : DEFAULTS.day,
      years: [1, 3, 5, 7].includes(Number(s.years)) ? Number(s.years) : DEFAULTS.years,
      reinvest: s.reinvest !== false,
    };
  } catch {
    return DEFAULTS;
  }
}

/** 從今天往前推 n 年的日期 */
function yearsAgo(n: number): string {
  const d = new Date(taipeiDate() + 'T00:00:00Z');
  d.setUTCFullYear(d.getUTCFullYear() - n);
  return d.toISOString().slice(0, 10);
}

/**
 * 定期定額回測：每月固定日期買一筆，股利放回去（或領出來），看投入多少、現在值多少、最慘的時候虧多少。
 * 除權息與分割從日 K 的參考價推算（不用另外查股利資料）。
 */
@Component({
  selector: 'app-market-dca',
  imports: [CompareChart, FormsModule, RouterLink, StockPicker, StockTabs],
  templateUrl: './market-dca.html',
  styleUrls: ['./market-page.scss', './market-dca.scss'],
})
export class MarketDca {
  private readonly market = inject(MarketDataService);
  private readonly myStocks = inject(MyStockService);
  private readonly auth = inject(AuthService);
  private readonly destroyRef = inject(DestroyRef);
  protected readonly f = f;

  protected readonly stockId = signal<string | null>(null);
  protected readonly info = loadable<StockInfo | null>();
  protected readonly bars = loadable<DailyBar[]>();
  private selection: StockSelection | null = null;

  private readonly saved = loadSettings();
  protected readonly amount = signal(this.saved.amount);
  protected readonly day = signal(this.saved.day);
  protected readonly years = signal(this.saved.years);
  protected readonly reinvest = signal(this.saved.reinvest);
  protected readonly yearOptions = [1, 3, 5, 7];
  protected readonly dayOptions = Array.from({ length: 28 }, (_, i) => i + 1);
  protected readonly broker = signal<BrokerSetting>(CATHAY);

  protected readonly discountText = computed(() => {
    const d = this.broker().feeDiscount;
    return d >= 1 ? '不打折' : `${Math.round(d * 1000) / 100} 折`;
  });

  protected readonly start = computed(() => yearsAgo(this.years()));

  protected readonly result = computed<DcaResult | null>(() => {
    const bars = this.bars().data;
    if (!bars?.length) return null;
    return dcaBacktest({
      bars,
      amount: this.amount(),
      day: this.day(),
      start: this.start(),
      broker: this.broker(),
      reinvest: this.reinvest(),
    });
  });

  /** 資料比選的期間短（例如上市沒幾年、資料庫只收到某年） */
  protected readonly shortHistory = computed(() => {
    const r = this.result();
    if (!r?.buys.length) return null;
    const first = r.buys[0].date;
    const want = this.start();
    const gap = (Date.parse(first) - Date.parse(want)) / 86400000;
    return gap > 45 ? first : null;
  });

  protected readonly points = computed<ComparePoint[]>(() =>
    (this.result()?.points ?? []).map((p) => ({ date: p.date, a: p.value, b: p.invested })),
  );
  protected readonly money = (v: number) => Math.round(v).toLocaleString('zh-TW');

  protected readonly recentBuys = computed(() => [...(this.result()?.buys ?? [])].slice(-12).reverse());
  /** 除權息與分割依日期排在一起（新的在上） */
  protected readonly dividendRows = computed(() => {
    const r = this.result();
    if (!r) return [];
    const rows: { date: string; perShare?: number; shares?: number; cash?: number; factor?: number }[] = [
      ...r.dividendList,
      ...r.splits.map((s) => ({ date: s.date, factor: s.factor })),
    ];
    return rows.sort((a, b) => b.date.localeCompare(a.date));
  });

  constructor() {
    if (this.auth.isLoggedIn()) {
      this.myStocks
        .broker()
        .pipe(takeUntilDestroyed(this.destroyRef))
        .subscribe({ next: (b) => this.broker.set(b), error: () => undefined });
    }
  }

  protected onSelect(sel: StockSelection): void {
    this.selection = sel;
    this.stockId.set(sel.id);
    loadInto(this.info, this.market.info(sel.id, sel.source), this.destroyRef);
    this.load();
  }

  protected setYears(n: number): void {
    const needLong = n > 5 && this.years() <= 5;
    this.years.set(n);
    this.save();
    if (needLong) this.load();
  }

  protected changed(): void {
    this.save();
  }

  private load(): void {
    const sel = this.selection;
    if (!sel) return;
    const days = this.years() > 5 ? LONG_DAYS : PRICE_HISTORY_DAYS;
    loadInto(this.bars, this.market.bars(sel.id, taipeiDate(days), taipeiDate(), sel.source), this.destroyRef);
  }

  private save(): void {
    try {
      localStorage.setItem(
        SETTINGS_KEY,
        JSON.stringify({
          amount: this.amount(),
          day: this.day(),
          years: this.years(),
          reinvest: this.reinvest(),
        }),
      );
    } catch {
      /* 無痕模式等存不了就算了 */
    }
  }
}
