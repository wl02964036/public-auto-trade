import { DatePipe } from '@angular/common';
import { Component, OnInit, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';

import { Job } from '../../core/admin/admin.model';
import { AdminApiService } from '../../core/admin/admin-api.service';
import {
  ACTION_LABELS,
  AnalystCall,
  AnalystOverview,
  AnalystToday,
  CallAction,
  CallRole,
  OverviewHolding,
  ROLE_LABELS,
  WatchingCall,
} from '../../core/analyst/analyst.model';
import * as f from '../../core/market/format';
import { EVENT_LABELS, MarketEventRow } from '../../core/events/events.model';
import { taipeiDate } from '../../core/market/market-data.service';
import { ExitSteps } from '../../shared/plan-steps/exit-steps';
import { PlanSteps } from '../../shared/plan-steps/plan-steps';
import { RichText } from '../../shared/rich-text/rich-text';
import { MyStockService } from '../../core/mystock/my-stock.service';
import { GoalCard } from './goal-card';

const KIND_LABELS = { POSTMARKET: '盤後', PREMARKET: '盤前', WEEKLY: '週報' } as const;
/** 要動作的判斷：買進、加碼、減碼、賣出 */
const ACTIONS: CallAction[] = ['BUY', 'ADD', 'REDUCE', 'SELL'];
/** 「接下來」列出的排程 */
const UPCOMING = ['ai-report-premarket', 'ai-report-postmarket'];
const DAYS = ['日', '一', '二', '三', '四', '五', '六'];

interface StockWarning {
  stockId: string;
  label: string;
  texts: string[];
}

/**
 * 今天（管理員首頁）：打開就知道今天要做什麼。
 * 依序：大盤一句話 → 要動作的（買賣建議、持股警訊）→ 我的持股 → AI 帳戶 → 觀察中 → 接下來；
 * 排程有失敗才出現紅色提示。三個資料來源各自載入，哪個先到先顯示。
 */
@Component({
  selector: 'app-today',
  imports: [DatePipe, RouterLink, PlanSteps, ExitSteps, RichText, GoalCard],
  templateUrl: './today.html',
  styleUrls: ['../market/market-page.scss', './today.scss'],
})
export class Today implements OnInit {
  private readonly api = inject(AdminApiService);
  private readonly myStocks = inject(MyStockService);
  /** 每月定期定額合計（自選股的定期定額設定加總） */
  protected readonly monthly = signal(0);
  protected readonly f = f;
  protected readonly Math = Math;
  protected readonly kinds = KIND_LABELS;
  protected readonly actions = ACTION_LABELS;
  protected readonly roles = ROLE_LABELS;

  protected readonly today = signal<AnalystToday | null>(null);
  protected readonly overview = signal<AnalystOverview | null>(null);
  protected readonly jobs = signal<Job[] | null>(null);
  protected readonly todayError = signal(false);
  protected readonly overviewError = signal(false);

  protected readonly report = computed(() => this.today()?.report ?? null);

  private readonly heldIds = computed(
    () => new Set((this.overview()?.holdings ?? []).map((h) => h.stockId)),
  );

  /** 要動作的判斷：買進、加碼、減碼、賣出（每日選股排前面） */
  protected readonly todo = computed<AnalystCall[]>(() =>
    (this.report()?.calls ?? [])
      .filter((c) => c.active !== false && ACTIONS.includes(c.action))
      .sort((a, b) => Number(b.pick) - Number(a.pick)),
  );

  /** 跟上一份報告一樣（同動作、同價格、同股數）：收成一行，點開才看完整內容 */
  protected unchanged(c: AnalystCall): boolean {
    const p = this.today()?.previous?.[c.stockId];
    return (
      !!p &&
      p.action === c.action &&
      (p.entryPrice === null ? null : Number(p.entryPrice)) ===
        (c.entryPrice === null ? null : Number(c.entryPrice)) &&
      (p.shares ?? null) === (c.shares ?? null)
    );
  }

  /** 新的或有變化的：完整卡片 */
  protected readonly changedTodo = computed(() => this.todo().filter((c) => !this.unchanged(c)));
  /** 跟上一份一樣的：一行一檔 */
  protected readonly sameTodo = computed(() => this.todo().filter((c) => this.unchanged(c)));
  /** 「跟上一份一樣」裡點開的 */
  protected readonly opened = signal<ReadonlySet<number>>(new Set());

  protected toggle(id: number): void {
    const next = new Set(this.opened());
    if (next.has(id)) next.delete(id);
    else next.add(id);
    this.opened.set(next);
  }

  /** 持股的警訊（沒有要動作的持股才列，避免重複） */
  protected readonly stockWarnings = computed<StockWarning[]>(() => {
    const content = this.report()?.content;
    const held = this.heldIds();
    const acting = new Set(this.todo().map((c) => c.stockId));
    return (content?.stocks ?? [])
      .filter((s) => held.has(s.stockId) && !acting.has(s.stockId) && (s.warnings ?? []).length)
      .map((s) => ({ stockId: s.stockId, label: this.label(s.stockId), texts: s.warnings ?? [] }));
  });

  protected readonly marketWarnings = computed(
    () => (this.report()?.content.market?.warnings ?? []).slice(0, 2),
  );

  /** 持股依今天漲跌幅絕對值排序 */
  protected readonly holdings = computed<OverviewHolding[]>(() =>
    [...(this.overview()?.holdings ?? [])].sort(
      (a, b) => Math.abs(b.changePct ?? 0) - Math.abs(a.changePct ?? 0),
    ),
  );

  protected readonly topHoldings = computed(() => this.holdings().slice(0, 3));

  /** 持股今天的損益（股數 × 漲跌） */
  protected readonly todayPnl = computed(() =>
    this.holdings().reduce((sum, h) => sum + (h.change ?? 0) * h.shares, 0),
  );

  /** 目標追蹤用的總資產：持股現值＋還沒投入的預算 */
  protected readonly goalTotal = computed(() => {
    const p = this.overview()?.portfolio;
    if (!p) return null;
    return p.holdingValue + Math.max(p.available ?? 0, 0);
  });

  protected readonly totalPnl = computed(() => {
    const p = this.overview()?.portfolio;
    return p ? p.holdingValue - p.holdingCost : null;
  });

  /** 同一檔只留最新一次觀察 */
  protected readonly watching = computed<WatchingCall[]>(() => {
    const seen = new Set<string>();
    return (this.today()?.watching ?? []).filter((w) => {
      if (seen.has(w.stockId)) return false;
      seen.add(w.stockId);
      return true;
    });
  });

  protected readonly excess = computed(() => {
    const s = this.overview()?.sim;
    return s && s.benchmark.returnPct !== null ? s.returnPct - s.benchmark.returnPct : null;
  });

  protected readonly failedJobs = computed(() =>
    (this.jobs() ?? []).filter((j) => j.lastRun?.status === 'FAILED'),
  );

  protected readonly failedNames = computed(() =>
    this.failedJobs()
      .map((j) => j.name)
      .join('、'),
  );

  protected readonly runningJobs = computed(() => (this.jobs() ?? []).filter((j) => j.running));

  /** 一週內跟自己有關（持股、我的股票）或總經的事件，最多 5 件 */
  protected readonly events = signal<MarketEventRow[]>([]);
  protected readonly eventLabels = EVENT_LABELS;
  protected readonly weekEvents = computed(() =>
    this.events()
      .filter((e) => e.held || e.mine || (!e.stockId && e.kind !== 'REVENUE' && e.kind !== 'FINANCIAL'))
      .slice(0, 5),
  );

  protected eventDay(date: string): string {
    const d = new Date(date + 'T00:00:00Z');
    return `${d.getUTCMonth() + 1}/${d.getUTCDate()}（${DAYS[d.getUTCDay()]}）`;
  }

  protected readonly upcoming = computed(() =>
    (this.jobs() ?? [])
      .filter((j) => UPCOMING.includes(j.key) && j.nextRunAt)
      .sort((a, b) => a.nextRunAt!.localeCompare(b.nextRunAt!)),
  );

  ngOnInit(): void {
    this.api.analystToday().subscribe({
      next: (d) => this.today.set(d),
      error: () => this.todayError.set(true),
    });
    this.api.analystOverview().subscribe({
      next: (d) => this.overview.set(d),
      error: () => this.overviewError.set(true),
    });
    this.myStocks.list().subscribe({
      next: (list) => this.monthly.set(list.reduce((sum, s) => sum + (s.dca?.amount ?? 0), 0)),
      error: () => this.monthly.set(0),
    });
    this.api.jobs().subscribe({
      next: (j) => this.jobs.set(j),
      error: () => this.jobs.set([]),
    });
    const start = taipeiDate();
    const end = new Date(Date.parse(start + 'T00:00:00Z') + 7 * 86400000).toISOString().slice(0, 10);
    this.api.events(start, end).subscribe({
      next: (d) => this.events.set(d.events),
      error: () => this.events.set([]),
    });
  }

  /** 「代號 名稱」；名稱從判斷或持股裡找 */
  protected label(stockId: string, name?: string | null): string {
    const n =
      name ??
      this.report()?.calls.find((c) => c.stockId === stockId)?.name ??
      this.overview()?.holdings.find((h) => h.stockId === stockId)?.name;
    return n ? `${stockId} ${n}` : stockId;
  }

  /** 報告與持股裡的股票代號（文字上色用） */
  protected readonly knownIds = computed(() => [
    ...new Set([
      ...(this.report()?.calls ?? []).map((c) => c.stockId),
      ...(this.overview()?.holdings ?? []).map((h) => h.stockId),
    ]),
  ]);

  /** 持股的角色（核心／衛星） */
  protected roleOf(stockId: string): CallRole | null {
    return this.report()?.calls.find((x) => x.stockId === stockId)?.role ?? null;
  }

  /** 持股的 AI 判斷（續抱、減碼…） */
  protected actionOf(stockId: string): string | null {
    const c = this.report()?.calls.find((x) => x.stockId === stockId);
    return c ? this.actions[c.action] : null;
  }

  protected isSell(c: AnalystCall): boolean {
    return c.action === 'REDUCE' || c.action === 'SELL';
  }

  protected price(v: number | null | undefined): string {
    return v === null || v === undefined ? '—' : f.price(v);
  }

  protected money(v: number | null | undefined): string {
    return v === null || v === undefined ? '—' : f.price(Math.round(v), 0);
  }

  protected amount(c: AnalystCall): number | null {
    return c.entryPrice !== null && c.shares !== null ? Math.round(c.entryPrice * c.shares) : null;
  }

  /** 10/16（五） */
  protected dayLabel(date: string | null | undefined): string {
    if (!date) return '';
    const d = new Date(`${date}T12:00:00Z`);
    return `${d.getUTCMonth() + 1}/${d.getUTCDate()}（${DAYS[d.getUTCDay()]}）`;
  }
}
