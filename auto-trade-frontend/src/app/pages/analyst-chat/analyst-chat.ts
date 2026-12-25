import { DatePipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { Component, DestroyRef, ElementRef, OnInit, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';

import { AdminApiService } from '../../core/admin/admin-api.service';
import { ChatMessage } from '../../core/analyst/analyst.model';
import { ChatDraftService } from '../../core/analyst/chat-draft.service';
import { RichText } from '../../shared/rich-text/rich-text';

const MAX_LENGTH = 1000;
const POLL_MS = 15000;
const WEEKDAYS = ['日', '一', '二', '三', '四', '五', '六'];

/** 對話串的一列：日期分隔線、我的問題、AI 的回答 */
export type ChatItem =
  | { kind: 'date'; key: string; label: string }
  | { kind: 'me'; key: string; m: ChatMessage }
  | { kind: 'ai'; key: string; m: ChatMessage };

/** 台北時間的日期（yyyy-mm-dd） */
function taipeiDay(iso: string): string {
  return new Date(new Date(iso).getTime() + 8 * 3600_000).toISOString().slice(0, 10);
}

/** 像 LINE 的日期分隔：今天、昨天，其他是「10月16日（五）」，不同年加上年份 */
export function dayLabel(day: string, today: string): string {
  const d = new Date(`${day}T12:00:00Z`);
  const t = new Date(`${today}T12:00:00Z`);
  const diff = Math.round((t.getTime() - d.getTime()) / 86_400_000);
  if (diff === 0) return '今天';
  if (diff === 1) return '昨天';
  const md = `${d.getUTCMonth() + 1}月${d.getUTCDate()}日（${WEEKDAYS[d.getUTCDay()]}）`;
  return d.getUTCFullYear() === t.getUTCFullYear() ? md : `${d.getUTCFullYear()}年${md}`;
}

/** 依時間攤平成一列一列，日期換了就插一條分隔線（回答隔天才好的話，分隔線在回答前面） */
export function chatItems(list: ChatMessage[], now: Date = new Date()): ChatItem[] {
  const today = taipeiDay(now.toISOString());
  const out: ChatItem[] = [];
  let current = '';
  const mark = (iso: string) => {
    const day = taipeiDay(iso);
    if (day !== current) {
      current = day;
      out.push({ kind: 'date', key: `d-${day}`, label: dayLabel(day, today) });
    }
  };
  for (const m of list) {
    mark(m.createdAt);
    out.push({ kind: 'me', key: `q-${m.id}`, m });
    if (m.answeredAt) mark(m.answeredAt);
    out.push({ kind: 'ai', key: `a-${m.id}`, m });
  }
  return out;
}

/**
 * AI 對話（管理員）：一問一答。Claude 在 GitHub Actions 上讀資料包回答，約 2～5 分鐘，回答好了會推播。
 * 等待中每 15 秒重新讀一次。
 */
@Component({
  selector: 'app-analyst-chat',
  imports: [DatePipe, FormsModule, RouterLink, RichText],
  templateUrl: './analyst-chat.html',
  styleUrl: './analyst-chat.scss',
})
export class AnalystChat implements OnInit {
  private readonly api = inject(AdminApiService);
  private readonly destroyRef = inject(DestroyRef);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  protected readonly maxLength = MAX_LENGTH;

  protected readonly messages = signal<ChatMessage[] | null>(null);
  protected readonly error = signal<string | null>(null);
  protected readonly sending = signal(false);
  private readonly drafts = inject(ChatDraftService);

  /** 打到一半的字放在共用的地方，切頁、關掉浮動視窗都不會不見 */
  protected get draft(): string {
    return this.drafts.text();
  }
  protected set draft(v: string) {
    this.drafts.set(v);
  }

  protected readonly items = computed(() => chatItems(this.messages() ?? []));

  /** 說明預設收起來，第一次沒有對話時打開 */
  protected readonly showHelp = signal(false);

  protected readonly waiting = computed(() =>
    (this.messages() ?? []).some((m) => m.status === 'QUEUED'),
  );

  private timer: ReturnType<typeof setTimeout> | null = null;

  ngOnInit(): void {
    this.destroyRef.onDestroy(() => this.stopPolling());
    this.load();
  }

  protected send(): void {
    const q = this.draft.trim();
    if (!q || this.waiting() || this.sending()) return;
    this.error.set(null);
    this.sending.set(true);
    this.api.askAnalyst(q).subscribe({
      next: (m) => {
        this.sending.set(false);
        this.drafts.clear();
        const box = this.host.nativeElement.querySelector('textarea');
        if (box) box.style.height = '';
        this.messages.set([...(this.messages() ?? []), m]);
        this.schedulePoll();
        setTimeout(() => this.scrollToEnd());
      },
      error: (e: HttpErrorResponse) => {
        this.sending.set(false);
        this.error.set(e.error?.message ?? '送出失敗，請稍後再試');
      },
    });
  }

  /** Ctrl／⌘ + Enter 送出（手機鍵盤的 Enter 照常換行） */
  protected onKey(e: KeyboardEvent): void {
    if (e.key === 'Enter' && (e.ctrlKey || e.metaKey)) {
      e.preventDefault();
      this.send();
    }
  }

  /** 輸入框跟著字數長高（最多約 6 行） */
  protected grow(el: HTMLTextAreaElement): void {
    el.style.height = 'auto';
    el.style.height = `${Math.min(el.scrollHeight, 160)}px`;
  }

  /** 範例問題，點了填進輸入框 */
  protected readonly examples = [
    '我的持股裡，哪一檔最需要注意？為什麼？',
    '2330 現在可以加碼嗎？要在哪個價位？',
    '今天外資的動向對我的持股有什麼影響？',
  ];

  protected useExample(q: string): void {
    this.draft = q;
  }

  private load(): void {
    this.api.analystChat().subscribe({
      next: (list) => {
        const first = this.messages() === null;
        const wasWaiting = this.waiting();
        this.messages.set(list);
        this.schedulePoll();
        // 第一次載入、或剛等到回答：捲到最下面
        if (first || (wasWaiting && !this.waiting())) setTimeout(() => this.scrollToEnd());
      },
      error: () => this.error.set('讀取對話失敗，請稍後再試'),
    });
  }

  private schedulePoll(): void {
    this.stopPolling();
    if (this.waiting()) this.timer = setTimeout(() => this.load(), POLL_MS);
  }

  private stopPolling(): void {
    if (this.timer) clearTimeout(this.timer);
    this.timer = null;
  }

  private scrollToEnd(): void {
    const el = this.host.nativeElement.querySelector('.thread-end');
    // 測試環境（jsdom）沒有 scrollIntoView
    if (el && typeof el.scrollIntoView === 'function') el.scrollIntoView({ behavior: 'smooth', block: 'end' });
  }
}
