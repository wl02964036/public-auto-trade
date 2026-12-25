import { HttpErrorResponse } from '@angular/common/http';
import { Component, OnInit, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { TIER_LABELS, WatchStock, WatchTier, marketLabel } from '../../core/admin/admin.model';
import { AdminApiService } from '../../core/admin/admin-api.service';

/** 追蹤清單（管理員）：重點觀察 / 一般觀察，排程只收集清單內的股票 */
@Component({
  selector: 'app-admin-watchlist',
  imports: [FormsModule],
  templateUrl: './admin-watchlist.html',
  styleUrl: './admin-watchlist.scss',
})
export class AdminWatchlist implements OnInit {
  private readonly api = inject(AdminApiService);

  protected readonly stocks = signal<WatchStock[]>([]);
  protected readonly focus = computed(() => this.stocks().filter((s) => s.tier === 'FOCUS'));
  protected readonly watch = computed(() => this.stocks().filter((s) => s.tier === 'WATCH'));
  protected readonly groups = computed<{ tier: WatchTier; list: WatchStock[] }[]>(() => [
    { tier: 'FOCUS', list: this.focus() },
    { tier: 'WATCH', list: this.watch() },
  ]);
  protected readonly error = signal('');
  protected readonly message = signal('');
  protected readonly busy = signal(false);
  protected readonly confirmRemove = signal<string | null>(null);
  protected readonly editingNote = signal<string | null>(null);
  protected readonly tierLabels = TIER_LABELS;
  protected readonly marketLabel = marketLabel;

  protected newId = '';
  protected newTier: WatchTier = 'WATCH';
  protected newNote = '';
  protected noteDraft = '';

  ngOnInit(): void {
    this.api
      .watchlist()
      .subscribe({ next: (s) => this.stocks.set(s), error: (e) => this.showError(e) });
  }

  add(): void {
    this.busy.set(true);
    this.error.set('');
    this.message.set('');
    this.api.addWatch(this.newId.trim(), this.newTier, this.newNote.trim() || null).subscribe({
      next: (s) => {
        this.stocks.update((list) => sortStocks([...list, s]));
        this.message.set(
          `已加入 ${s.stockId} ${s.stockName ?? ''}。到「排程列表」執行「歷史資料回補」就能補齊過去的資料。`,
        );
        this.newId = '';
        this.newNote = '';
        this.busy.set(false);
      },
      error: (e) => {
        this.showError(e);
        this.busy.set(false);
      },
    });
  }

  moveTo(s: WatchStock, tier: WatchTier): void {
    this.save(s, tier, s.note);
  }

  startNote(s: WatchStock): void {
    this.editingNote.set(s.stockId);
    this.noteDraft = s.note ?? '';
  }

  saveNote(s: WatchStock): void {
    this.save(s, s.tier, this.noteDraft.trim() || null);
    this.editingNote.set(null);
  }

  remove(s: WatchStock): void {
    if (this.confirmRemove() !== s.stockId) {
      this.confirmRemove.set(s.stockId);
      return;
    }
    this.confirmRemove.set(null);
    this.api.removeWatch(s.stockId).subscribe({
      next: () => this.stocks.update((list) => list.filter((x) => x.stockId !== s.stockId)),
      error: (e) => this.showError(e),
    });
  }

  private save(s: WatchStock, tier: WatchTier, note: string | null): void {
    this.api.updateWatch(s.stockId, tier, note).subscribe({
      next: (updated) =>
        this.stocks.update((list) =>
          sortStocks(list.map((x) => (x.stockId === updated.stockId ? updated : x))),
        ),
      error: (e) => this.showError(e),
    });
  }

  private showError(e: HttpErrorResponse): void {
    this.error.set(e.error?.detail ?? e.error?.message ?? `操作失敗（HTTP ${e.status}）`);
  }
}

function sortStocks(list: WatchStock[]): WatchStock[] {
  return [...list].sort((a, b) =>
    a.tier === b.tier ? a.stockId.localeCompare(b.stockId) : a.tier === 'FOCUS' ? -1 : 1,
  );
}
