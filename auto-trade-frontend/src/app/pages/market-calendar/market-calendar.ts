import { Component, OnInit, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';

import { MarketNotes } from './market-notes/market-notes';

import { AdminApiService } from '../../core/admin/admin-api.service';
import {
  EVENT_LABELS,
  EventFilter,
  EventsResponse,
  MarketEventRow,
  dividendCashFlow,
  eventGroup,
  groupByDay,
  matchesFilter,
} from '../../core/events/events.model';
import { taipeiDate } from '../../core/market/market-data.service';

const FILTER_KEY = 'auto-trade.calendar-filter';

/**
 * 行事曆（管理員）：會影響股價的事件——除權息、股利入帳、法說會、月營收與財報期限、休市、FOMC、美國 CPI、央行。
 * 資料由「行事曆」排程每個平日早上 06:25 更新。
 */
@Component({
  selector: 'app-market-calendar',
  imports: [RouterLink, MarketNotes],
  templateUrl: './market-calendar.html',
  styleUrls: ['../market/market-page.scss', './market-calendar.scss'],
})
export class MarketCalendar implements OnInit {
  private readonly api = inject(AdminApiService);
  protected readonly labels = EVENT_LABELS;
  protected readonly group = eventGroup;
  protected readonly today = taipeiDate();

  protected readonly data = signal<EventsResponse | null>(null);
  protected readonly error = signal<string | null>(null);
  protected readonly loading = signal(false);
  protected readonly filter = signal<EventFilter>(readFilter());
  protected readonly showPast = signal(false);

  protected readonly filters: { value: EventFilter; label: string }[] = [
    { value: 'all', label: '全部' },
    { value: 'held', label: '持股' },
    { value: 'mine', label: '我的股票' },
    { value: 'watch', label: '追蹤清單' },
    { value: 'macro', label: '總經與法規' },
  ];

  protected readonly counts = computed(() => {
    const list = this.upcoming(this.data()?.events ?? []);
    const out: Record<EventFilter, number> = { all: 0, held: 0, mine: 0, watch: 0, macro: 0 };
    for (const f of this.filters) out[f.value] = list.filter((e) => matchesFilter(e, f.value)).length;
    return out;
  });

  protected readonly pastCount = computed(
    () =>
      (this.data()?.events ?? []).filter((e) => e.date < this.today && matchesFilter(e, this.filter()))
        .length,
  );

  protected readonly days = computed(() => {
    const all = this.data()?.events ?? [];
    const list = (this.showPast() ? all : this.upcoming(all)).filter((e) =>
      matchesFilter(e, this.filter()),
    );
    return groupByDay(list);
  });

  protected readonly cashFlow = computed(() => dividendCashFlow(this.data()?.events ?? [], this.today));
  protected readonly cashTotal = computed(() => this.cashFlow().reduce((s, d) => s + d.cash, 0));

  ngOnInit(): void {
    this.load();
  }

  protected load(): void {
    this.loading.set(true);
    this.error.set(null);
    this.api.events().subscribe({
      next: (d) => {
        this.data.set(d);
        this.loading.set(false);
      },
      error: () => {
        this.error.set('讀不到行事曆，請稍後再試');
        this.loading.set(false);
      },
    });
  }

  protected setFilter(f: EventFilter): void {
    this.filter.set(f);
    try {
      localStorage.setItem(FILTER_KEY, f);
    } catch {
      /* 存不了就算了 */
    }
  }

  protected relation(e: MarketEventRow): string | null {
    if (e.held) return '持股';
    if (e.mine) return '我的股票';
    if (e.watch) return '追蹤';
    return null;
  }

  /** 持股除息：用現在的股數估會領多少 */
  protected estimate(e: MarketEventRow): number | null {
    if (!e.held || !e.shares || !e.amount || (e.kind !== 'EX_DIVIDEND' && e.kind !== 'DIV_PAY'))
      return null;
    return Math.floor(e.shares * e.amount);
  }

  protected money(v: number): string {
    return Math.round(v).toLocaleString('zh-TW');
  }

  protected monthDay(date: string): string {
    const [, m, d] = date.split('-');
    return `${+m}/${+d}`;
  }

  protected isWeekend(weekday: string): boolean {
    return weekday === '六' || weekday === '日';
  }

  private upcoming(list: MarketEventRow[]): MarketEventRow[] {
    return list.filter((e) => e.date >= this.today);
  }
}

function readFilter(): EventFilter {
  try {
    const v = localStorage.getItem(FILTER_KEY);
    return v === 'held' || v === 'mine' || v === 'watch' || v === 'macro' ? v : 'all';
  } catch {
    return 'all';
  }
}
