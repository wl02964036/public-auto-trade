import { HttpErrorResponse } from '@angular/common/http';
import { Component, DestroyRef, HostListener, OnInit, computed, inject, signal } from '@angular/core';
import { NgTemplateOutlet } from '@angular/common';
import { FormsModule } from '@angular/forms';

import { AdminApiService } from '../../../core/admin/admin-api.service';
import {
  MarketNote,
  MarketNoteInput,
  NOTE_STATE_LABELS,
  addDays,
  noteState,
} from '../../../core/events/market-note.model';
import { taipeiDate } from '../../../core/market/market-data.service';

interface Draft {
  eventDate: string;
  title: string;
  detail: string;
  validUntil: string;
}

/** AI 查詢中時多久重新讀一次（毫秒） */
const POLL_MS = 15_000;

/**
 * 市場大事（行事曆頁上方）：打一句話請 AI 上網查 → 待確認 → 確認後 AI 寫報告才會參考；也可以自己填。
 */
@Component({
  selector: 'app-market-notes',
  imports: [FormsModule, NgTemplateOutlet],
  templateUrl: './market-notes.html',
  styleUrl: './market-notes.scss',
})
export class MarketNotes implements OnInit {
  private readonly api = inject(AdminApiService);
  protected readonly today = taipeiDate();
  protected readonly stateOf = (n: MarketNote) => noteState(n, this.today);
  protected readonly stateLabels = NOTE_STATE_LABELS;

  protected readonly notes = signal<MarketNote[]>([]);
  protected readonly loaded = signal(false);
  protected readonly error = signal<string | null>(null);
  protected readonly busy = signal(false);
  protected query = '';

  /** 編輯中：'new' = 自己填一筆新的，數字 = 修改那一筆 */
  protected readonly editing = signal<'new' | number | null>(null);
  protected draft: Draft = blank(this.today);

  protected readonly researching = computed(() => this.notes().some((n) => n.status === 'RESEARCHING'));
  /** 過期的收起來，只顯示最近 5 筆 */
  protected readonly showExpired = signal(false);
  protected readonly visible = computed(() => {
    const all = this.notes();
    const live = all.filter((n) => this.stateOf(n) !== 'expired');
    return this.showExpired() ? all : live;
  });
  protected readonly expiredCount = computed(
    () => this.notes().filter((n) => this.stateOf(n) === 'expired').length,
  );

  /** 頁面上只放一條摘要，完整內容在彈窗 */
  protected readonly open = signal(false);
  /** 生效中的（摘要列顯示標題） */
  protected readonly activeNotes = computed(() => this.notes().filter((n) => this.stateOf(n) === 'active'));
  protected readonly pendingCount = computed(() => this.notes().filter((n) => n.status === 'PENDING').length);

  /** 展開細項的那幾筆（待確認的預設展開，其他預設收起來） */
  private readonly expandedIds = signal<ReadonlySet<number>>(new Set());

  protected isExpanded(n: MarketNote): boolean {
    return n.status === 'PENDING' || this.expandedIds().has(n.id);
  }

  protected toggle(n: MarketNote): void {
    this.expandedIds.update((s) => {
      const next = new Set(s);
      if (next.has(n.id)) next.delete(n.id);
      else next.add(n.id);
      return next;
    });
  }

  protected openModal(): void {
    this.error.set(null);
    this.open.set(true);
  }

  @HostListener('document:keydown.escape')
  protected onEscape(): void {
    if (this.open()) this.closeModal();
  }

  protected closeModal(): void {
    this.open.set(false);
    this.editing.set(null);
    this.deleting.set(null);
  }

  private timer: ReturnType<typeof setTimeout> | null = null;

  constructor() {
    inject(DestroyRef).onDestroy(() => this.stopPolling());
  }

  ngOnInit(): void {
    this.load();
  }

  protected load(): void {
    this.api.marketNotes().subscribe({
      next: (list) => {
        this.notes.set(list);
        this.loaded.set(true);
        this.schedulePoll();
      },
      error: (e: HttpErrorResponse) => {
        this.loaded.set(true);
        this.showError(e, '讀不到市場大事');
      },
    });
  }

  protected research(): void {
    const q = this.query.trim();
    if (!q || this.busy()) return;
    this.busy.set(true);
    this.error.set(null);
    this.api.researchMarketNote(q).subscribe({
      next: (n) => {
        this.query = '';
        this.busy.set(false);
        this.notes.update((list) => [n, ...list]);
        this.schedulePoll();
      },
      error: (e: HttpErrorResponse) => {
        this.busy.set(false);
        this.showError(e, '請 AI 查失敗');
      },
    });
  }

  protected startNew(fromQuery?: string): void {
    this.error.set(null);
    this.draft = blank(this.today);
    if (fromQuery) this.draft.title = fromQuery;
    this.editing.set('new');
  }

  protected startEdit(n: MarketNote): void {
    this.error.set(null);
    this.draft = {
      eventDate: n.eventDate ?? this.today,
      title: n.title ?? n.query ?? '',
      detail: n.detail ?? '',
      validUntil: n.validUntil ?? addDays(n.eventDate ?? this.today, 30),
    };
    this.editing.set(n.id);
  }

  protected cancel(): void {
    this.editing.set(null);
  }

  /** 儲存；confirm = true 時一起確認生效（待確認的那筆） */
  protected save(confirm = false): void {
    const body = this.input();
    if (!body) return;
    const target = this.editing();
    this.busy.set(true);
    const req =
      target === 'new'
        ? this.api.createMarketNote(body)
        : this.api.updateMarketNote(target as number, body, confirm);
    req.subscribe({
      next: (n) => {
        this.busy.set(false);
        this.editing.set(null);
        this.notes.update((list) =>
          target === 'new' ? [n, ...list] : list.map((x) => (x.id === n.id ? n : x)),
        );
      },
      error: (e: HttpErrorResponse) => {
        this.busy.set(false);
        this.showError(e, '儲存失敗');
      },
    });
  }

  /** 待確認的直接確認（不改內容） */
  protected confirm(n: MarketNote): void {
    if (!n.eventDate || !n.title) return;
    this.busy.set(true);
    this.api
      .updateMarketNote(
        n.id,
        { eventDate: n.eventDate, title: n.title, detail: n.detail, validUntil: n.validUntil },
        true,
      )
      .subscribe({
        next: (saved) => {
          this.busy.set(false);
          this.notes.update((list) => list.map((x) => (x.id === saved.id ? saved : x)));
        },
        error: (e: HttpErrorResponse) => {
          this.busy.set(false);
          this.showError(e, '確認失敗');
        },
      });
  }

  /** 刪除：按第一次變成「確定刪除？」，再按一次才刪 */
  protected readonly deleting = signal<number | null>(null);

  protected remove(n: MarketNote): void {
    if (this.deleting() !== n.id) {
      this.deleting.set(n.id);
      return;
    }
    this.deleting.set(null);
    this.api.deleteMarketNote(n.id).subscribe({
      next: () => this.notes.update((list) => list.filter((x) => x.id !== n.id)),
      error: (e: HttpErrorResponse) => this.showError(e, '刪除失敗'),
    });
  }

  protected md(date: string | null): string {
    if (!date) return '';
    const [, m, d] = date.split('-');
    return `${+m}/${+d}`;
  }

  protected weekday(date: string | null): string {
    if (!date) return '';
    return '日一二三四五六'[new Date(`${date}T12:00:00Z`).getUTCDay()];
  }

  private input(): MarketNoteInput | null {
    const d = this.draft;
    if (!d.eventDate || !d.title.trim()) {
      this.error.set('請填日期與標題');
      return null;
    }
    return {
      eventDate: d.eventDate,
      title: d.title.trim(),
      detail: d.detail.trim() || null,
      validUntil: d.validUntil || null,
    };
  }

  /** 有 AI 在查就每 15 秒重新讀一次，查完就停 */
  private schedulePoll(): void {
    this.stopPolling();
    if (!this.researching()) return;
    this.timer = setTimeout(() => this.load(), POLL_MS);
  }

  private stopPolling(): void {
    if (this.timer !== null) clearTimeout(this.timer);
    this.timer = null;
  }

  private showError(e: HttpErrorResponse, fallback: string): void {
    this.error.set(e.error?.detail ?? e.error?.message ?? `${fallback}（HTTP ${e.status}）`);
  }
}

function blank(today: string): Draft {
  return { eventDate: today, title: '', detail: '', validUntil: addDays(today, 30) };
}
