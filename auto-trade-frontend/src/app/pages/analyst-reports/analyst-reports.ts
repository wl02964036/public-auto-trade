import { Component, OnInit, computed, inject, signal } from '@angular/core';
import { ActivatedRoute, RouterLink } from '@angular/router';

import { AdminApiService } from '../../core/admin/admin-api.service';
import {
  ACTION_LABELS,
  AnalystCall,
  Lesson,
  OUTCOME_LABELS,
  ReportDetail,
  ROLE_LABELS,
  ReportSummary,
  reportDate,
} from '../../core/analyst/analyst.model';
import { nextOpenSteps } from '../../core/analyst/next-open';
import * as f from '../../core/market/format';
import { ExitSteps } from '../../shared/plan-steps/exit-steps';
import { PlanSteps } from '../../shared/plan-steps/plan-steps';
import { RichText } from '../../shared/rich-text/rich-text';

const KIND_LABELS = { POSTMARKET: '盤後', PREMARKET: '盤前', WEEKLY: '週報' } as const;
const STATUS_LABELS = { PUBLISHED: '已發布', REJECTED: '驗證不過', SUPERSEDED: '已被取代' } as const;
const LESSON_STATUS = {
  ACTIVE: '使用中',
  PROPOSED: '待核准',
  APPROVED: '已核准',
  REJECTED: '已駁回',
  RETIRED: '已封存',
} as const;

/**
 * 研究報告（管理員）：AI 每次的報告、它做的判斷與之後對答案的結果，以及筆記本（規則要管理員核准才生效）。
 */
const WEEKDAYS = ['日', '一', '二', '三', '四', '五', '六'];

/** 那一週的週一（yyyy-mm-dd） */
function monday(date: string): string {
  const d = new Date(`${date}T12:00:00Z`);
  const back = (d.getUTCDay() + 6) % 7;
  d.setUTCDate(d.getUTCDate() - back);
  return d.toISOString().slice(0, 10);
}

function md(date: string): string {
  const [, m, d] = date.split('-');
  return `${Number(m)}/${Number(d)}`;
}

export function groupByWeek<T extends { dataDate: string; forDate?: string | null }>(
  list: T[],
  now: Date,
): { key: string; label: string; reports: T[] }[] {
  const today = new Date(now.getTime() + 8 * 3600_000).toISOString().slice(0, 10);
  const thisWeek = monday(today);
  const lastWeek = (() => {
    const d = new Date(`${thisWeek}T12:00:00Z`);
    d.setUTCDate(d.getUTCDate() - 7);
    return d.toISOString().slice(0, 10);
  })();
  const out: { key: string; label: string; reports: T[] }[] = [];
  for (const r of list) {
    const key = monday(r.forDate ?? r.dataDate);
    let g = out.find((x) => x.key === key);
    if (!g) {
      const fri = new Date(`${key}T12:00:00Z`);
      fri.setUTCDate(fri.getUTCDate() + 4);
      const range = `${md(key)}～${md(fri.toISOString().slice(0, 10))}`;
      const label = key === thisWeek ? `這週（${range}）` : key === lastWeek ? `上週（${range}）` : range;
      g = { key, label, reports: [] };
      out.push(g);
    }
    g.reports.push(r);
  }
  return out;
}

@Component({
  selector: 'app-analyst-reports',
  imports: [RouterLink, PlanSteps, ExitSteps, RichText],
  templateUrl: './analyst-reports.html',
  styleUrls: ['../market/market-page.scss', './analyst-reports.scss'],
})
export class AnalystReports implements OnInit {
  private readonly api = inject(AdminApiService);
  private readonly route = inject(ActivatedRoute);
  protected readonly f = f;
  protected readonly kinds = KIND_LABELS;
  protected readonly statuses = STATUS_LABELS;
  protected readonly actions = ACTION_LABELS;
  protected readonly roles = ROLE_LABELS;
  protected readonly outcomes = OUTCOME_LABELS;
  protected readonly lessonStatus = LESSON_STATUS;

  protected readonly reports = signal<ReportSummary[] | null>(null);
  protected readonly selected = signal<ReportDetail | null>(null);

  // ---------------------------------------------------------------- 報告列表：篩選、跳到某天、依週分組

  protected readonly kindFilter = signal<ReportSummary['kind'] | null>(null);
  /** 只看這天（含）以前的報告 */
  protected readonly untilDate = signal<string | null>(null);

  protected readonly visible = computed(() =>
    (this.reports() ?? []).filter(
      (r) =>
        (!this.kindFilter() || r.kind === this.kindFilter()) &&
        (!this.untilDate() || r.dataDate <= this.untilDate()!),
    ),
  );

  protected readonly newestDate = computed(() => this.reports()?.[0]?.dataDate ?? '');
  protected readonly oldestDate = computed(() => this.reports()?.at(-1)?.dataDate ?? '');

  /** 依週分組（週一開始）：這週、上週，其他寫日期區間 */
  protected readonly weeks = computed(() => groupByWeek(this.visible(), new Date()));

  protected setUntil(v: string): void {
    this.untilDate.set(v || null);
    // 跳到那天：選最接近的那份
    const first = this.visible()[0];
    if (v && first) this.open(first.id);
  }

  protected readonly reportDate = reportDate;
  /** 下次開盤要做的事（照目前選的報告） */
  protected readonly nextOpen = computed(() => nextOpenSteps(this.selected()?.calls ?? []));

  protected weekday(date: string): string {
    return WEEKDAYS[new Date(`${date}T12:00:00Z`).getUTCDay()];
  }

  /** 報告裡出現的股票代號（文字裡單獨出現的代號才會上色、可以點） */
  protected readonly knownIds = computed(() => {
    const r = this.selected();
    if (!r) return [];
    return [
      ...new Set([
        ...r.calls.map((c) => c.stockId),
        ...(r.content.stocks ?? []).map((s) => s.stockId),
        ...(r.content.simOrders ?? []).map((o) => o.stockId),
      ]),
    ];
  });
  protected readonly lessons = signal<Lesson[]>([]);
  protected readonly error = signal<string | null>(null);
  protected readonly busy = signal(false);

  protected readonly pendingRules = computed(() =>
    this.lessons().filter((l) => l.kind === 'RULE' && l.status === 'PROPOSED'),
  );

  ngOnInit(): void {
    this.api.analystReports().subscribe({
      next: (list) => {
        this.reports.set(list);
        // 從今日推薦點「完整報告」會帶 ?id=
        const wanted = Number(this.route.snapshot.queryParamMap.get('id'));
        const first =
          list.find((r) => r.id === wanted) ??
          list.find((r) => r.status === 'PUBLISHED') ??
          list[0];
        if (first) this.open(first.id);
      },
      error: () => this.error.set('讀取報告失敗，請稍後再試'),
    });
    this.loadLessons();
  }

  protected open(id: number): void {
    this.api.analystReport(id).subscribe({
      next: (r) => this.selected.set(r),
      error: () => this.error.set('讀取報告內容失敗'),
    });
  }

  protected decide(l: Lesson, status: 'APPROVED' | 'REJECTED' | 'RETIRED'): void {
    this.busy.set(true);
    this.api.decideLesson(l.id, status).subscribe({
      next: () => {
        this.busy.set(false);
        this.loadLessons();
      },
      error: () => {
        this.busy.set(false);
        this.error.set('更新筆記失敗');
      },
    });
  }

  protected outcomeClass(c: AnalystCall): string {
    // 台股紅漲綠跌，對錯不用紅綠，避免看成漲跌
    return c.outcome === 'WIN' ? 'win' : c.outcome === 'LOSS' ? 'loss' : 'muted';
  }

  protected price(v: number | null): string {
    return v === null ? '—' : f.price(v);
  }

  private loadLessons(): void {
    this.api.analystLessons().subscribe({ next: (l) => this.lessons.set(l) });
  }
}
