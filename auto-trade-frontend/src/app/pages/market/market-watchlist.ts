import { HttpErrorResponse } from '@angular/common/http';
import { Component, DestroyRef, HostListener, OnInit, ViewChild, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { Observable, catchError, forkJoin, from, map, mergeMap, of, switchMap } from 'rxjs';

import { AuthService } from '../../core/auth/auth.service';
import * as f from '../../core/market/format';
import {
  MarketDataError,
  MarketDataService,
  MarketSource,
  taipeiDate,
} from '../../core/market/market-data.service';
import { DailyBar } from '../../core/market/market.model';
import { DividendPolicyRow, dividendEvents, sharesBefore } from '../../core/mystock/dividends';
import { estimateDca, estimateDividend, fee, netValue, tax, tradeAmount } from '../../core/mystock/fees';
import {
  Position,
  Quote,
  dcaTargetDate,
  investable,
  latestQuote,
  portfolioTotal,
  position,
} from '../../core/mystock/holding';
import {
  BrokerSetting,
  CATHAY,
  Dividend,
  LOT_LABELS,
  LotKind,
  SIDE_LABELS,
  Side,
  Trade,
  UserStock,
} from '../../core/mystock/my-stock.model';
import { MyStockService } from '../../core/mystock/my-stock.service';
import { StockSearch } from '../../shared/stock-picker/stock-search';

/** 報價抓最近幾天（日曆天），涵蓋連假 */
const QUOTE_DAYS = 20;
/** 同時查幾檔，避免一次送太多請求給 FinMind */
const CONCURRENCY = 3;
const KINDS: LotKind[] = ['NORMAL', 'DCA'];

/** 管理彈窗：none = 總覽，其餘是子頁 */
type Panel = 'none' | 'lots' | 'trade' | 'dividend' | 'plan' | 'note';

type QuoteState =
  | { status: 'loading' }
  | { status: 'ok'; quote: Quote | null }
  | { status: 'error'; message: string };

interface Row {
  stock: UserStock;
  name: string | null;
  quote: QuoteState | undefined;
  pos: Position | null;
}

interface LotDraft {
  shares: number | null;
  cost: number | null;
}

interface TradeDraft {
  kind: LotKind;
  side: Side;
  tradeDate: string;
  shares: number | null;
  /** 成交價（每股）；成交金額由股數 × 成交價算出 */
  price: number | null;
  amount: number | null;
  fee: number | null;
  tax: number | null;
}

interface DividendDraft {
  exDate: string;
  payDate: string;
  sharesHeld: number | null;
  cashPerShare: number | null;
  stockPerShare: number | null;
  cashAmount: number | null;
  stockShares: number | null;
  lotKind: LotKind;
}

interface DividendConfirmDraft {
  payDate: string;
  cashAmount: number;
  stockShares: number;
}

interface ConfirmDraft {
  tradeDate: string;
  shares: number;
  /** 成交價（每股，照對帳單填）；成交金額與手續費由它算出 */
  price: number | null;
  amount: number;
  fee: number;
}

/**
 * 自選股（會員）：清單、持股、交易紀錄、定期定額存在後端（只有本人能讀寫）；
 * 價格用會員自己瀏覽器的 FinMind token 查（管理員先讀資料庫，沒有的再用瀏覽器 token）。
 * 損益算法跟券商 App 一樣：現值 = 市值 − 賣出手續費 − 證交稅（每筆各自捨去），損益 = 現值 − 成本。
 */
@Component({
  selector: 'app-market-watchlist',
  imports: [FormsModule, RouterLink, StockSearch],
  templateUrl: './market-watchlist.html',
  styleUrls: ['./market-page.scss', './market-watchlist.scss'],
})
export class MarketWatchlist implements OnInit {
  private readonly api = inject(MyStockService);
  private readonly market = inject(MarketDataService);
  private readonly auth = inject(AuthService);
  private readonly destroyRef = inject(DestroyRef);
  protected readonly f = f;
  protected readonly kinds = KINDS;
  protected readonly lotLabels = LOT_LABELS;
  protected readonly sideLabels = SIDE_LABELS;

  protected readonly stocks = signal<UserStock[] | null>(null);
  protected readonly trades = signal<Trade[]>([]);
  protected readonly dividends = signal<Dividend[]>([]);
  protected readonly broker = signal<BrokerSetting>(CATHAY);
  /** 投資預算（含已買的持股成本）；AI 分析師依此建議持股分配 */
  protected readonly budget = signal<number | null>(null);
  protected readonly editingBudget = signal(false);
  protected budgetDraft: number | null = null;
  protected readonly loadError = signal<string | null>(null);
  protected readonly error = signal<string | null>(null);
  protected readonly message = signal<string | null>(null);
  protected readonly busy = signal(false);
  protected readonly quotes = signal<Record<string, QuoteState>>({});
  protected readonly names = signal<Record<string, string>>({});
  protected readonly managing = signal<string | null>(null);
  protected readonly showBroker = signal(false);
  /** 管理區目前打開哪個表單（預設只看目前持股） */
  protected readonly panel = signal<Panel>('none');
  protected readonly lotKind = signal<LotKind>('NORMAL');

  /** 會員沒有設定 FinMind token 就查不到價格 */
  protected readonly needsToken = computed(
    () => !this.auth.isAdmin() && !this.market.canUseFinmind(),
  );

  protected newId = '';
  protected newNote = '';
  protected noteDraft = '';
  protected lotDrafts: Record<LotKind, LotDraft> = {
    NORMAL: { shares: null, cost: null },
    DCA: { shares: null, cost: null },
  };
  protected tradeDraft: TradeDraft = blankTrade();
  protected planDraft = { amount: null as number | null, dayOfMonth: null as number | null };
  protected brokerDraft: BrokerSetting = { ...CATHAY };
  protected confirmDrafts: Record<number, ConfirmDraft> = {};
  protected dividendDraft: DividendDraft = blankDividend();
  protected dividendConfirms: Record<number, DividendConfirmDraft> = {};

  protected readonly rows = computed<Row[]>(() => {
    const q = this.quotes();
    const n = this.names();
    const b = this.broker();
    // 已賣完的排到後面，其餘照加入順序
    const stocks = [...(this.stocks() ?? [])].sort(
      (a, b) => Number(this.soldOut(a)) - Number(this.soldOut(b)),
    );
    return stocks.map((s) => {
      const state = q[s.stockId];
      const quote = state?.status === 'ok' ? state.quote : null;
      return {
        stock: s,
        name: n[s.stockId] ?? null,
        quote: state,
        pos: position(s.stockId, s.lots, quote, b),
      };
    });
  });

  protected readonly total = computed(() => portfolioTotal(this.rows().map((r) => r.pos)));

  /** 可投入（預算沒設定是 null） */
  protected readonly available = computed(() => {
    const b = this.budget();
    if (b === null) return null;
    const lots = (this.stocks() ?? []).flatMap((s) => s.lots);
    return investable(b, lots, this.trades(), this.dividends());
  });

  protected readonly pending = computed(() => this.trades().filter((t) => t.status === 'PENDING'));

  protected readonly pendingDividends = computed(() =>
    this.dividends().filter((d) => d.status === 'PENDING'),
  );

  protected readonly managedDividends = computed(() =>
    this.dividends().filter((d) => d.stockId === this.managing()),
  );

  /** 已入帳的現金股利（目前還在自選股裡的股票） */
  protected readonly dividendCash = computed(() => {
    const ids = new Set((this.stocks() ?? []).map((s) => s.stockId));
    return this.dividends()
      .filter((d) => d.status === 'CONFIRMED' && ids.has(d.stockId))
      .reduce((sum, d) => sum + d.cashAmount, 0);
  });

  protected readonly managed = computed(
    () => this.rows().find((r) => r.stock.stockId === this.managing()) ?? null,
  );

  protected readonly managedTrades = computed(() =>
    this.trades().filter((t) => t.stockId === this.managing()),
  );

  /** 報價日期（大家通常同一天；不同的話顯示最新的） */
  protected readonly quoteDate = computed(() => {
    const dates = Object.values(this.quotes())
      .map((s) => (s.status === 'ok' ? s.quote?.date : undefined))
      .filter((d): d is string => !!d)
      .sort();
    return dates.length ? dates[dates.length - 1] : null;
  });

  ngOnInit(): void {
    forkJoin({
      stocks: this.api.list(),
      trades: this.api.trades(),
      dividends: this.api.dividends(),
      broker: this.api.broker(),
      budget: this.api.budget(),
    })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: ({ stocks, trades, dividends, broker, budget }) => {
          this.budget.set(budget.amount);
          this.setDividends(dividends);
          this.stocks.set(stocks);
          this.setTrades(trades);
          this.broker.set(broker);
          this.loadMarket(stocks.map((s) => s.stockId));
          const removed = this.archived().map((x) => x.stockId);
          if (removed.length && !this.needsToken()) this.loadNames(removed);
          this.prefillDca(stocks, trades);
          this.prefillDividends(stocks, trades, dividends);
        },
        error: () => this.loadError.set('讀取自選股失敗，請稍後再試'),
      });
  }

  // ---------------------------------------------------------------- 自選股

  @ViewChild(StockSearch) private readonly search?: StockSearch;

  protected add(): void {
    if (!this.newId.trim()) return;
    // 打名稱也可以：用搜尋選單的第一檔
    const id = this.search?.resolve() ?? this.newId.trim().toUpperCase();
    if (!id) {
      this.error.set('找不到這檔股票，換個關鍵字試試');
      return;
    }
    if (this.stocks()?.some((s) => s.stockId === id)) {
      this.error.set(`${id} 已經在自選股裡`);
      return;
    }
    this.busy.set(true);
    this.clearMessages();
    this.api.save(id, this.newNote.trim() || null).subscribe({
      next: (s) => {
        this.stocks.update((list) => [...(list ?? []), s]);
        this.newId = '';
        this.newNote = '';
        this.busy.set(false);
        this.loadMarket([s.stockId]);
      },
      error: (e: HttpErrorResponse) => {
        this.showError(e);
        this.busy.set(false);
      },
    });
  }

  /** 移除前先跳確認視窗 */
  protected readonly removing = signal<Row | null>(null);
  /** 剛賣完自動跳出來問的（不是按「移除」） */
  protected readonly askedAfterSell = signal(false);

  /** 賣過而且現在 0 股 */
  protected soldOut(s: UserStock): boolean {
    return (
      !s.lots.length &&
      this.trades().some(
        (t) => t.stockId === s.stockId && t.side === 'SELL' && t.status === 'CONFIRMED',
      )
    );
  }

  /** 沒有持股但有紀錄：移出時後端只封存，紀錄會留著 */
  protected keepsRecords(s: UserStock): boolean {
    const mine = (x: { stockId: string; status: string }) =>
      x.stockId === s.stockId && x.status === 'CONFIRMED';
    return !s.lots.length && (this.trades().some(mine) || this.dividends().some(mine));
  }

  /** 已移出自選股、紀錄還留著的股票 */
  protected readonly archived = computed(() => {
    const active = new Set((this.stocks() ?? []).map((s) => s.stockId));
    const out = new Map<string, { stockId: string; trades: Trade[]; realized: number }>();
    const entry = (id: string) => {
      if (!out.has(id)) out.set(id, { stockId: id, trades: [], realized: 0 });
      return out.get(id)!;
    };
    for (const t of this.trades()) {
      if (active.has(t.stockId)) continue;
      const e = entry(t.stockId);
      e.trades.push(t);
      e.realized += t.realized ?? 0;
    }
    for (const d of this.dividends()) {
      if (!active.has(d.stockId)) entry(d.stockId).realized += d.cashAmount;
    }
    return [...out.values()];
  });

  protected restore(stockId: string): void {
    this.clearMessages();
    this.api.save(stockId, null).subscribe({
      next: (s) => {
        this.stocks.update((list) => [...(list ?? []), s]);
        this.message.set(`${stockId} 已加回自選股`);
        this.loadMarket([stockId]);
      },
      error: (e: HttpErrorResponse) => this.showError(e),
    });
  }

  protected askRemove(r: Row, afterSell = false): void {
    if (!afterSell) this.clearMessages();
    this.askedAfterSell.set(afterSell);
    this.removing.set(r);
  }

  protected holdingShares(s: UserStock): number {
    return s.lots.reduce((n, l) => n + l.shares, 0);
  }

  protected remove(s: UserStock): void {
    this.removing.set(null);
    const keep = this.keepsRecords(s);
    this.api.remove(s.stockId).subscribe({
      next: () => {
        this.stocks.update((list) => (list ?? []).filter((x) => x.stockId !== s.stockId));
        if (keep) {
          const confirmed = (x: { stockId: string; status: string }) =>
            x.stockId !== s.stockId || x.status === 'CONFIRMED';
          this.trades.update((list) => list.filter(confirmed));
          this.dividends.update((list) => list.filter(confirmed));
          if (this.managing() === s.stockId) this.managing.set(null);
          this.message.set(`${s.stockId} 已移出自選股，交易紀錄保留在「已移出的股票」`);
          return;
        }
        this.trades.update((list) => list.filter((t) => t.stockId !== s.stockId));
        this.dividends.update((list) => list.filter((d) => d.stockId !== s.stockId));
        if (this.managing() === s.stockId) this.managing.set(null);
        // 後端把這檔的已實現損益與股利併進預算了，重新讀
        this.api.budget().subscribe({ next: (b) => this.budget.set(b.amount) });
      },
      error: (e: HttpErrorResponse) => this.showError(e),
    });
  }

  // ---------------------------------------------------------------- 管理一檔

  /** 刪除時持股不能自動還原的那一筆（trade-1／dividend-1） */
  protected readonly undoBlocked = signal<string | null>(null);

  protected manage(s: UserStock): void {
    this.clearMessages();
    this.managing.set(s.stockId);
    this.noteDraft = s.note ?? '';
    for (const kind of KINDS) {
      const lot = s.lots.find((l) => l.kind === kind);
      this.lotDrafts[kind] = { shares: lot?.shares ?? null, cost: lot?.cost ?? null };
    }
    this.tradeDraft = blankTrade(s.dca ? 'DCA' : 'NORMAL');
    this.planDraft = { amount: s.dca?.amount ?? null, dayOfMonth: s.dca?.dayOfMonth ?? null };
    this.dividendDraft = blankDividend(
      s.lots.reduce((n, l) => n + l.shares, 0) || null,
      s.lots.find((l) => l.kind === 'NORMAL') ? 'NORMAL' : (s.lots[0]?.kind ?? 'NORMAL'),
    );
    this.panel.set('none');
    this.lotKind.set(s.lots[0]?.kind ?? 'NORMAL');
  }

  /** 彈窗裡的子頁標題 */
  protected readonly panelTitles: Record<Panel, string> = {
    none: '',
    lots: '調整持股',
    trade: '記一筆交易',
    dividend: '記一筆股利',
    plan: '定期定額',
    note: '備註',
  };

  protected openPanel(p: Exclude<Panel, 'none'>): void {
    this.clearMessages();
    this.panel.set(p);
  }

  /** 點持股那一列：直接改那一類（一般／定期定額） */
  protected editLot(kind: LotKind): void {
    this.lotKind.set(kind);
    this.openPanel('lots');
  }

  /** Esc：子頁先回上一層，再按一次關閉 */
  @HostListener('document:keydown.escape')
  protected onEscape(): void {
    if (this.removing()) {
      this.removing.set(null);
      return;
    }
    if (!this.managing()) return;
    if (this.panel() !== 'none') this.panel.set('none');
    else this.closeManage();
  }

  /** 一筆持股的現值（扣賣出手續費與證交稅） */
  protected lotValue(r: Row, lot: { shares: number }) {
    const q = this.quoteOf(r);
    return q ? netValue(lot.shares, q.close, r.stock.stockId, this.broker()) : null;
  }

  protected closeManage(): void {
    this.managing.set(null);
  }

  protected saveNote(s: UserStock): void {
    this.api.save(s.stockId, this.noteDraft.trim() || null).subscribe({
      next: (saved) => this.replace(saved, '備註已儲存'),
      error: (e: HttpErrorResponse) => this.showError(e),
    });
  }

  protected saveLot(s: UserStock, kind: LotKind): void {
    const d = this.lotDrafts[kind];
    if (!positive(d.shares) || d.cost === null || d.cost < 0) {
      this.error.set('請填股數與成本（成本 = 券商 App 的「成本」，含買進手續費）');
      return;
    }
    this.api.saveLot(s.stockId, kind, d.shares!, d.cost).subscribe({
      next: (saved) => this.replace(saved, `${LOT_LABELS[kind]}持股已儲存`),
      error: (e: HttpErrorResponse) => this.showError(e),
    });
  }

  protected clearLot(s: UserStock, kind: LotKind): void {
    this.api.removeLot(s.stockId, kind).subscribe({
      next: (saved) => {
        this.lotDrafts[kind] = { shares: null, cost: null };
        this.replace(saved, `${LOT_LABELS[kind]}持股已清除`);
      },
      error: (e: HttpErrorResponse) => this.showError(e),
    });
  }

  /**
   * 股數或成交價改了：成交金額 = 股數 × 成交價（無條件捨去），
   * 手續費與證交稅自動帶入（可以再改成對帳單上的數字）
   */
  protected suggestCosts(stockId: string): void {
    const d = this.tradeDraft;
    d.amount = positive(d.shares) && positive(d.price) ? tradeAmount(d.shares!, d.price!) : null;
    const amount = d.amount ?? 0;
    this.tradeDraft.fee = amount > 0 ? fee(amount, this.broker()) : null;
    this.tradeDraft.tax = this.tradeDraft.side === 'SELL' && amount > 0 ? tax(amount, stockId) : 0;
  }

  protected addTrade(s: UserStock): void {
    const d = this.tradeDraft;
    if (!d.tradeDate || !positive(d.shares) || !positive(d.price) || d.amount === null || d.amount < 0) {
      this.error.set('請填日期、股數與成交價');
      return;
    }
    this.api
      .addTrade({
        stockId: s.stockId,
        kind: d.kind,
        side: d.side,
        tradeDate: d.tradeDate,
        shares: d.shares!,
        amount: d.amount,
        fee: d.fee ?? 0,
        tax: d.side === 'SELL' ? (d.tax ?? 0) : 0,
      })
      .pipe(switchMap((t) => forkJoin({ t: of(t), stocks: this.api.list() })))
      .subscribe({
        next: ({ t, stocks }) => {
          this.stocks.set(stocks);
          if (t) this.setTrades([t, ...this.trades()]);
          const fresh = stocks.find((x) => x.stockId === s.stockId);
          if (fresh) this.manage(fresh);
          this.message.set(
            t?.realized != null
              ? `已記錄賣出，已實現損益 ${f.signed(t.realized, 0)} 元`
              : '已記錄，持股已更新',
          );
          // 賣到 0 股：問要不要移出自選股（還有定期定額會繼續買的不問）
          const row = this.rows().find((r) => r.stock.stockId === s.stockId);
          if (d.side === 'SELL' && row && !row.stock.lots.length && !row.stock.dca) {
            this.closeManage();
            this.askRemove(row, true);
          }
        },
        error: (e: HttpErrorResponse) => this.showError(e),
      });
  }

  protected deleteTrade(t: Trade, keepLot = false): void {
    this.deleteRecord(this.api.deleteTrade(t.id, keepLot), `trade-${t.id}`, keepLot, () => {
      this.trades.update((list) => list.filter((x) => x.id !== t.id));
      return t.status === 'CONFIRMED';
    });
  }

  /** 刪除紀錄後重新讀持股（後端會還原）；不能還原（409）時改成可以選「只刪紀錄」 */
  private deleteRecord(
    request: Observable<void>,
    key: string,
    keepLot: boolean,
    removed: () => boolean,
  ): void {
    this.clearMessages();
    request.pipe(switchMap(() => this.api.list())).subscribe({
      next: (stocks) => {
        const affectsLot = removed();
        this.stocks.set(stocks);
        const s = stocks.find((x) => x.stockId === this.managing());
        if (s) this.manage(s);
        this.message.set(
          !affectsLot
            ? '紀錄已刪除'
            : keepLot
              ? '紀錄已刪除，持股沒有變動'
              : '紀錄已刪除，持股已還原',
        );
      },
      error: (e: HttpErrorResponse) => {
        this.showError(e);
        if (e.status === 409) this.undoBlocked.set(key);
      },
    });
  }

  protected savePlan(s: UserStock): void {
    const { amount, dayOfMonth } = this.planDraft;
    if (!positive(amount) || !dayOfMonth || dayOfMonth < 1 || dayOfMonth > 31) {
      this.error.set('請填每月扣款金額與扣款日（1～31）');
      return;
    }
    this.api.savePlan(s.stockId, { amount: amount!, dayOfMonth }).subscribe({
      next: (saved) => {
        this.replace(
          saved,
          '定期定額已儲存，每月扣款日的下一個交易日起打開這頁，會自動預填一筆估算',
        );
        this.prefillDca([saved], this.trades());
      },
      error: (e: HttpErrorResponse) => this.showError(e),
    });
  }

  protected removePlan(s: UserStock): void {
    this.api.removePlan(s.stockId).subscribe({
      next: (saved) => {
        this.planDraft = { amount: null, dayOfMonth: null };
        this.replace(saved, '定期定額已停止預填');
      },
      error: (e: HttpErrorResponse) => this.showError(e),
    });
  }

  // ---------------------------------------------------------------- 除權息

  /** 依股數與每股股利估算實際入帳（扣匯費、二代健保），填進表單 */
  protected estimateDividendDraft(): void {
    const d = this.dividendDraft;
    if (!positive(d.sharesHeld)) return;
    const est = estimateDividend(d.sharesHeld!, d.cashPerShare ?? 0, d.stockPerShare ?? 0);
    d.cashAmount = est.cash;
    d.stockShares = est.stockShares;
  }

  protected addDividend(s: UserStock): void {
    const d = this.dividendDraft;
    const cash = d.cashPerShare ?? 0;
    const stock = d.stockPerShare ?? 0;
    if (!d.exDate || !positive(d.sharesHeld) || cash < 0 || stock < 0 || (cash === 0 && stock === 0)) {
      this.error.set('請填除權息日、當時持有股數，以及每股現金或股票股利');
      return;
    }
    if (d.cashAmount === null || d.cashAmount < 0 || d.stockShares === null || d.stockShares < 0) {
      this.error.set('請填實際入帳的現金與配到的股數（可以按「估算」）');
      return;
    }
    this.busy.set(true);
    this.api
      .addDividend({
        stockId: s.stockId,
        exDate: d.exDate,
        payDate: d.payDate || null,
        sharesHeld: d.sharesHeld!,
        cashPerShare: cash,
        stockPerShare: stock,
        cashAmount: d.cashAmount,
        stockShares: d.stockShares,
        lotKind: d.lotKind,
        status: 'CONFIRMED',
      })
      .pipe(switchMap((x) => forkJoin({ x: of(x), stocks: this.api.list() })))
      .subscribe({
        next: ({ x, stocks }) => {
          this.busy.set(false);
          this.stocks.set(stocks);
          if (x) this.setDividends([x, ...this.dividends()]);
          this.panel.set('none');
          this.message.set(`${s.stockId} 股利已記錄` + (d.stockShares ? '，配股已加進持股' : ''));
        },
        error: (e: HttpErrorResponse) => {
          this.busy.set(false);
          this.showError(e);
        },
      });
  }

  protected confirmDividend(d: Dividend): void {
    const c = this.dividendConfirms[d.id];
    if (!c || c.cashAmount < 0 || c.stockShares < 0) {
      this.error.set('請填存摺上的實際入帳金額與配到的股數');
      return;
    }
    this.api
      .confirmDividend(d.id, { ...c, payDate: c.payDate || null })
      .pipe(switchMap((x) => forkJoin({ x: of(x), stocks: this.api.list() })))
      .subscribe({
        next: ({ x, stocks }) => {
          this.stocks.set(stocks);
          this.setDividends(this.dividends().map((y) => (y.id === x.id ? x : y)));
          this.message.set(`${x.stockId} 股利已確認` + (x.stockShares ? '，配股已加進持股' : ''));
        },
        error: (e: HttpErrorResponse) => this.showError(e),
      });
  }

  protected deleteDividend(d: Dividend, keepLot = false): void {
    this.deleteRecord(this.api.deleteDividend(d.id, keepLot), `dividend-${d.id}`, keepLot, () => {
      this.setDividends(this.dividends().filter((x) => x.id !== d.id));
      return d.status === 'CONFIRMED' && d.stockShares > 0;
    });
  }

  /**
   * 股利預填：用 FinMind 股利政策（會員自己的 token），除權息日已過、而且是加入自選股之後的，
   * 依當時持股估算一筆「待確認」。加入自選股以前的股利請自己用「記一筆股利」補。
   * 管理員也是用瀏覽器的 FinMind token（資料庫沒有收股利政策）；沒設 token 就不預填。
   */
  private prefillDividends(stocks: UserStock[], trades: Trade[], existing: Dividend[]): void {
    if (!this.market.canUseFinmind()) return;
    const today = taipeiDate();
    const held = stocks.filter((s) => s.lots.length);
    from(held)
      .pipe(
        mergeMap(
          (s) =>
            this.market
              .raw(
                'TaiwanStockDividend',
                { data_id: s.stockId, start_date: s.createdAt.slice(0, 10) },
                'finmind',
              )
              .pipe(
                map((rows) => ({ s, events: dividendEvents(rows as unknown as DividendPolicyRow[]) })),
                catchError(() => of({ s, events: [] })),
              ),
          CONCURRENCY,
        ),
        mergeMap(({ s, events }) => {
          const since = s.createdAt.slice(0, 10);
          const current = s.lots.reduce((n, l) => n + l.shares, 0);
          const mine = trades.filter((t) => t.stockId === s.stockId);
          const todo = events.filter(
            (e) =>
              e.exDate < today &&
              e.exDate >= since &&
              !existing.some((d) => d.stockId === s.stockId && d.exDate === e.exDate),
          );
          return from(todo).pipe(
            mergeMap((e) => {
              const shares = sharesBefore(e.exDate, current, mine);
              if (shares <= 0) return of(null);
              const est = estimateDividend(shares, e.cashPerShare, e.stockPerShare);
              return this.api
                .addDividend({
                  stockId: s.stockId,
                  exDate: e.exDate,
                  payDate: e.payDate,
                  sharesHeld: shares,
                  cashPerShare: e.cashPerShare,
                  stockPerShare: e.stockPerShare,
                  cashAmount: est.cash,
                  stockShares: est.stockShares,
                  lotKind: s.lots.some((l) => l.kind === 'NORMAL') ? 'NORMAL' : s.lots[0].kind,
                  status: 'PENDING',
                })
                .pipe(catchError(() => of(null)));
            }, 1),
          );
        }),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe((d) => {
        if (d) this.setDividends([d, ...this.dividends()]);
      });
  }

  private setDividends(list: Dividend[]): void {
    for (const d of list) {
      if (d.status === 'PENDING' && !this.dividendConfirms[d.id]) {
        this.dividendConfirms[d.id] = {
          payDate: d.payDate ?? '',
          cashAmount: d.cashAmount,
          stockShares: d.stockShares,
        };
      }
    }
    this.dividends.set(list);
  }

  // ---------------------------------------------------------------- 定期定額預填

  /** 定期定額待確認：股數或成交價改了，成交金額（無條件捨去）與手續費跟著重算（手續費可以再改） */
  protected recalcPending(id: number): void {
    const d = this.confirmDrafts[id];
    if (!d || !positive(d.shares) || !positive(d.price)) return;
    d.amount = tradeAmount(d.shares, d.price!);
    d.fee = fee(d.amount, this.broker());
  }

  protected confirmPending(t: Trade): void {
    const d = this.confirmDrafts[t.id];
    if (!d || !d.tradeDate || !positive(d.shares) || !positive(d.price) || d.amount < 0 || d.fee < 0) {
      this.error.set('請填對帳單上的成交日期、股數與成交價');
      return;
    }
    this.api
      .confirm(t.id, { tradeDate: d.tradeDate, shares: d.shares, amount: d.amount, fee: d.fee })
      .pipe(switchMap((c) => forkJoin({ c: of(c), stocks: this.api.list() })))
      .subscribe({
        next: ({ c, stocks }) => {
          this.stocks.set(stocks);
          this.setTrades(this.trades().map((x) => (x.id === c.id ? c : x)));
          this.message.set(`${c.stockId} 定期定額已確認，持股已更新`);
        },
        error: (e: HttpErrorResponse) => this.showError(e),
      });
  }

  /**
   * 定期定額是盤後扣款，下一個交易日才知道實際金額：所以等扣款日（或之後第一個交易日）的
   * 下一個交易日起，才用扣款那天的收盤價估算買到的股數，預填一筆待確認。
   * 只看本月；本月已經有這檔的定期定額紀錄（預填或自己記的）就不再預填。
   * 價格用會員自己的 FinMind token 查，後端不碰行情資料。
   */
  private prefillDca(stocks: UserStock[], trades: Trade[]): void {
    if (this.needsToken()) return;
    const today = taipeiDate();
    const period = today.slice(0, 7);
    const todo = stocks.filter((s) => {
      if (!s.dca) return false;
      if (dcaTargetDate(period, s.dca.dayOfMonth) >= today) return false;
      return !trades.some(
        (t) =>
          t.stockId === s.stockId &&
          t.kind === 'DCA' &&
          t.side === 'BUY' &&
          (t.planPeriod === period || t.tradeDate.startsWith(period)),
      );
    });
    from(todo)
      .pipe(
        mergeMap((s) => {
          const target = dcaTargetDate(period, s.dca!.dayOfMonth);
          return this.bars(s.stockId, target, today).pipe(
            map((bars) => {
              const bar = bars.find((b) => b.date >= target && b.close > 0);
              // 扣款那天之後要已經有下一個交易日，才代表對帳單出來了
              const settled = !!bar && bars.some((b) => b.date > bar.date && b.close > 0);
              return { s, bar: settled ? bar : undefined };
            }),
            catchError(() => of({ s, bar: undefined })),
          );
        }, CONCURRENCY),
        mergeMap(({ s, bar }) => {
          const est = bar ? estimateDca(s.dca!.amount, bar.close, this.broker()) : null;
          if (!bar || !est) return of(null);
          return this.api
            .addTrade({
              stockId: s.stockId,
              kind: 'DCA',
              side: 'BUY',
              tradeDate: bar.date,
              shares: est.shares,
              amount: est.amount,
              fee: est.fee,
              tax: 0,
              status: 'PENDING',
              planPeriod: period,
            })
            .pipe(catchError(() => of(null)));
        }),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe((t) => {
        if (t) this.setTrades([t, ...this.trades()]);
      });
  }

  // ---------------------------------------------------------------- 預算

  protected startBudget(): void {
    this.budgetDraft = this.budget();
    this.editingBudget.set(true);
  }

  protected saveBudget(): void {
    const v = this.budgetDraft;
    if (v === null || !Number.isFinite(v) || v < 0) {
      this.error.set('預算請填 0 以上的金額');
      return;
    }
    this.api.saveBudget(Math.round(v)).subscribe({
      next: (b) => {
        this.budget.set(b.amount);
        this.editingBudget.set(false);
        this.message.set('預算已儲存');
      },
      error: (e: HttpErrorResponse) => this.showError(e),
    });
  }

  // ---------------------------------------------------------------- 券商設定

  protected toggleBroker(): void {
    this.brokerDraft = { ...this.broker() };
    this.showBroker.update((v) => !v);
  }

  protected pickBroker(id: string): void {
    this.brokerDraft = id === 'CATHAY' ? { ...CATHAY } : { ...this.brokerDraft, broker: 'CUSTOM' };
  }

  protected saveBroker(): void {
    const d = this.brokerDraft;
    if (!(d.feeDiscount > 0 && d.feeDiscount <= 1) || d.minFee < 0) {
      this.error.set('折扣請填 0.01～1（例如 2.8 折填 0.28），最低手續費不能小於 0');
      return;
    }
    this.api.saveBroker(d).subscribe({
      next: (b) => {
        this.broker.set(b);
        this.showBroker.set(false);
        this.message.set('券商設定已儲存，損益已重新計算');
      },
      error: (e: HttpErrorResponse) => this.showError(e),
    });
  }

  // ---------------------------------------------------------------- 畫面小工具

  protected quoteError(r: Row): string | null {
    return r.quote?.status === 'error' ? r.quote.message : null;
  }

  protected quoteOf(r: Row): Quote | null {
    return r.quote?.status === 'ok' ? r.quote.quote : null;
  }

  protected lotOf(s: UserStock, kind: LotKind) {
    return s.lots.find((l) => l.kind === kind) ?? null;
  }

  protected brokerLabel(b: BrokerSetting): string {
    const name = b.broker === 'CATHAY' ? '國泰證券' : '自訂';
    return `${name}・手續費 ${+(b.feeDiscount * 10).toFixed(2)} 折・最低 ${b.minFee} 元`;
  }

  private setTrades(list: Trade[]): void {
    this.trades.set(list);
    for (const t of list) {
      if (t.status === 'PENDING' && !this.confirmDrafts[t.id]) {
        this.confirmDrafts[t.id] = {
          tradeDate: t.tradeDate,
          shares: t.shares,
          // 預填是用收盤價估的，這裡反推回每股價格，讓使用者直接改成對帳單的成交價
          price: t.shares > 0 ? Math.round((t.amount / t.shares) * 100) / 100 : null,
          amount: t.amount,
          fee: t.fee,
        };
      }
    }
  }

  private replace(saved: UserStock, message: string): void {
    this.stocks.update((list) =>
      (list ?? []).map((x) => (x.stockId === saved.stockId ? saved : x)),
    );
    this.error.set(null);
    this.message.set(message);
    this.panel.set('none');
  }

  private clearMessages(): void {
    this.undoBlocked.set(null);
    this.error.set(null);
    this.message.set(null);
  }

  // ---------------------------------------------------------------- 行情

  private loadMarket(ids: string[]): void {
    if (!ids.length || this.needsToken()) return;
    this.loadNames(ids);
    this.quotes.update((q) => {
      const next = { ...q };
      ids.forEach((id) => (next[id] = { status: 'loading' }));
      return next;
    });
    from(ids)
      .pipe(
        mergeMap(
          (id) =>
            this.bars(id, taipeiDate(QUOTE_DAYS), taipeiDate()).pipe(
              map((bars): [string, QuoteState] => [id, { status: 'ok', quote: latestQuote(bars) }]),
              catchError((e: unknown) =>
                of<[string, QuoteState]>([id, { status: 'error', message: errorText(e) }]),
              ),
            ),
          CONCURRENCY,
        ),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe(([id, state]) => this.quotes.update((q) => ({ ...q, [id]: state })));
  }

  /** 管理員：資料庫沒有這檔（不在追蹤清單或選股池）就改用瀏覽器 token 查 FinMind */
  private bars(id: string, start: string, end: string): Observable<DailyBar[]> {
    const source = this.market.defaultSource();
    return this.market
      .bars(id, start, end, source)
      .pipe(
        switchMap((bars) =>
          bars.length || source === 'finmind' || !this.market.canUseFinmind()
            ? of(bars)
            : this.market.bars(id, start, end, 'finmind'),
        ),
      );
  }

  /** 名稱：會員一次抓全部股票清單（1 次請求），管理員逐檔讀資料庫 */
  private loadNames(ids: string[]): void {
    const source: MarketSource = this.market.defaultSource();
    const names$: Observable<Record<string, string>> =
      source === 'finmind'
        ? this.market.raw('TaiwanStockInfo', {}, 'finmind').pipe(
            map((rows) => {
              const out: Record<string, string> = {};
              rows.forEach((r) => (out[String(r['stock_id'])] = String(r['stock_name'] ?? '')));
              return out;
            }),
          )
        : from(ids).pipe(
            mergeMap(
              (id) => this.market.info(id, 'database').pipe(catchError(() => of(null))),
              CONCURRENCY,
            ),
            map((info) => (info ? { [info.stockId]: info.name } : {})),
          );
    names$
      .pipe(
        catchError(() => of({})),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe((n) => this.names.update((cur) => ({ ...cur, ...n })));
  }

  private showError(e: HttpErrorResponse): void {
    this.message.set(null);
    this.error.set(e.error?.detail ?? e.error?.message ?? `操作失敗（HTTP ${e.status}）`);
  }
}

function blankDividend(sharesHeld: number | null = null, lotKind: LotKind = 'NORMAL'): DividendDraft {
  return {
    exDate: '',
    payDate: '',
    sharesHeld,
    cashPerShare: null,
    stockPerShare: null,
    cashAmount: null,
    stockShares: null,
    lotKind,
  };
}

function blankTrade(kind: LotKind = 'NORMAL'): TradeDraft {
  return {
    kind,
    side: 'BUY',
    tradeDate: taipeiDate(),
    shares: null,
    price: null,
    amount: null,
    fee: null,
    tax: null,
  };
}

function positive(v: number | null | undefined): boolean {
  return v !== null && v !== undefined && Number.isFinite(v) && v > 0;
}

function errorText(e: unknown): string {
  return e instanceof MarketDataError ? e.message : '查詢失敗';
}
