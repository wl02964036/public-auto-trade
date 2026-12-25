import { DatePipe } from '@angular/common';
import { Component, OnDestroy, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute } from '@angular/router';

import { Job, JobRun } from '../../core/admin/admin.model';
import { AdminApiService } from '../../core/admin/admin-api.service';

/** 排程執行紀錄（管理員）：可依排程篩選，點開看詳細紀錄 */
@Component({
  selector: 'app-admin-job-runs',
  imports: [DatePipe, FormsModule],
  template: `
    <div class="toolbar">
      <label for="job-filter">排程</label>
      <select id="job-filter" [(ngModel)]="jobKey" (ngModelChange)="load()">
        <option [ngValue]="null">全部</option>
        @for (j of jobs(); track j.key) {
          <option [ngValue]="j.key">{{ j.name }}</option>
        }
      </select>
      <button type="button" class="ghost" (click)="load()">重新整理</button>
    </div>

    @if (runs().length === 0) {
      <p class="hint">還沒有執行紀錄。</p>
    }
    <ul class="runs">
      @for (r of runs(); track r.id) {
        <li class="run">
          <button
            type="button"
            class="run-head"
            (click)="toggle(r.id)"
            [attr.aria-expanded]="openId() === r.id"
          >
            <span
              class="pill"
              [class.ok]="r.status === 'SUCCESS'"
              [class.fail]="r.status === 'FAILED'"
              [class.running]="r.status === 'RUNNING' || r.status === 'QUEUED'"
            >
              {{ statusLabel[r.status] }}
            </span>
            <span class="name">{{ r.jobName }}</span>
            <span class="meta num">{{ r.startedAt | date: 'MM-dd HH:mm:ss' }}</span>
            <span class="meta">{{ r.triggerType === 'MANUAL' ? '手動' : '排程' }}</span>
            @if (r.runner === 'github-actions') {
              <span class="meta">GitHub</span>
            }
            <span class="meta num">{{ duration(r) }}</span>
          </button>
          @if (openId() === r.id) {
            <div class="log-wrap">
              <button
                type="button"
                class="copy"
                (click)="copy(r)"
                [attr.aria-label]="copiedId() === r.id ? '已複製' : '複製這次的執行紀錄'"
                title="複製這次的執行紀錄"
              >
                @if (copiedId() === r.id) {
                  <svg viewBox="0 0 24 24" aria-hidden="true">
                    <path d="M5 12.5l4.5 4.5L19 7.5" />
                  </svg>
                  已複製
                } @else {
                  <svg viewBox="0 0 24 24" aria-hidden="true">
                    <rect x="8" y="8" width="12" height="12" rx="2" />
                    <path d="M16 8V6a2 2 0 0 0-2-2H6a2 2 0 0 0-2 2v8a2 2 0 0 0 2 2h2" />
                  </svg>
                  複製
                }
              </button>
              <pre class="log">{{ r.message || '（沒有紀錄）' }}</pre>
            </div>
          }
        </li>
      }
    </ul>
  `,
  styles: `
    .toolbar {
      display: flex;
      align-items: center;
      gap: 8px;
      margin-bottom: 12px;
    }
    select {
      padding: 6px 10px;
      border: 1px solid var(--line);
      border-radius: var(--radius);
      background: var(--raised);
      color: var(--text);
      font: inherit;
    }
    .ghost {
      padding: 6px 12px;
      border: 1px solid var(--line);
      border-radius: var(--radius);
      background: var(--raised);
      color: var(--text);
      font: inherit;
      cursor: pointer;
    }
    .hint {
      color: var(--text-muted);
    }
    .runs {
      max-width: 900px;
      margin: 0;
      padding: 0;
      list-style: none;
      background: var(--panel);
      border: 1px solid var(--line);
      border-radius: var(--radius-lg);
    }
    .run + .run {
      border-top: 1px solid var(--line);
    }
    .run-head {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 6px 14px;
      width: 100%;
      padding: 12px 16px;
      border: none;
      background: none;
      color: var(--text);
      font: inherit;
      text-align: left;
      cursor: pointer;
    }
    .run-head:hover {
      background: var(--raised);
    }
    .name {
      flex: 1;
      min-width: 120px;
      font-weight: 500;
    }
    .meta {
      color: var(--text-muted);
      font-size: 0.8125rem;
    }
    .pill {
      padding: 1px 8px;
      border-radius: 999px;
      background: var(--raised);
      font-size: 0.75rem;
    }
    .pill.ok {
      color: var(--ok);
    }
    .pill.fail {
      color: var(--danger);
    }
    .pill.running {
      color: var(--accent);
    }
    .log-wrap {
      position: relative;
    }
    .copy {
      position: absolute;
      top: 8px;
      right: 12px;
      display: inline-flex;
      align-items: center;
      gap: 4px;
      padding: 4px 10px;
      border: 1px solid var(--line);
      border-radius: var(--radius);
      background: var(--raised);
      color: var(--text);
      font: inherit;
      font-size: 0.75rem;
      cursor: pointer;
    }
    .copy:hover {
      border-color: var(--accent);
      color: var(--accent);
    }
    .copy svg {
      width: 14px;
      height: 14px;
      fill: none;
      stroke: currentColor;
      stroke-width: 2;
      stroke-linecap: round;
      stroke-linejoin: round;
    }
    .log {
      margin: 0;
      padding-right: 96px;
      padding: 12px 16px;
      max-height: 420px;
      overflow: auto;
      background: var(--ink);
      color: var(--text-muted);
      font-size: 0.8125rem;
      line-height: 1.6;
      white-space: pre-wrap;
      word-break: break-word;
    }
  `,
})
export class AdminJobRuns implements OnInit, OnDestroy {
  private readonly api = inject(AdminApiService);
  private readonly route = inject(ActivatedRoute);

  protected readonly jobs = signal<Job[]>([]);
  protected readonly runs = signal<JobRun[]>([]);
  protected readonly openId = signal<number | null>(null);
  /** 剛剛複製的紀錄（顯示「已複製」2 秒） */
  protected readonly copiedId = signal<number | null>(null);
  private copiedTimer: ReturnType<typeof setTimeout> | undefined;
  protected jobKey: string | null = null;
  protected readonly statusLabel: Record<JobRun['status'], string> = {
    QUEUED: '排隊中',
    RUNNING: '執行中',
    SUCCESS: '成功',
    FAILED: '失敗',
  };

  private timer: ReturnType<typeof setInterval> | undefined;

  ngOnInit(): void {
    this.jobKey = this.route.snapshot.queryParamMap.get('job');
    this.api.jobs().subscribe((jobs) => this.jobs.set(jobs));
    this.load();
    // 有執行中的排程時，每 3 秒更新紀錄
    this.timer = setInterval(() => {
      if (this.runs().some((r) => r.status === 'RUNNING' || r.status === 'QUEUED')) this.load();
    }, 3000);
  }

  ngOnDestroy(): void {
    clearInterval(this.timer);
    clearTimeout(this.copiedTimer);
  }

  /** 複製一次執行的紀錄（第一行加上排程名稱、開始時間、狀態，貼到別處也看得懂） */
  protected async copy(r: JobRun): Promise<void> {
    const started = r.startedAt
      ? new Date(r.startedAt).toLocaleString('zh-TW', { hour12: false })
      : '';
    const text = `${r.jobName}｜${started}｜${this.statusLabel[r.status]}\n${r.message ?? ''}`;
    let ok = false;
    try {
      await navigator.clipboard.writeText(text);
      ok = true;
    } catch {
      ok = legacyCopy(text);
    }
    if (!ok) return;
    this.copiedId.set(r.id);
    clearTimeout(this.copiedTimer);
    this.copiedTimer = setTimeout(() => this.copiedId.set(null), 2000);
  }

  load(): void {
    this.api.runs(this.jobKey).subscribe((runs) => {
      this.runs.set(runs);
      if (this.openId() === null && runs[0]?.status === 'RUNNING') this.openId.set(runs[0].id);
    });
  }

  toggle(id: number): void {
    this.openId.set(this.openId() === id ? null : id);
  }

  duration(r: JobRun): string {
    const end = r.finishedAt ? new Date(r.finishedAt).getTime() : Date.now();
    const sec = Math.max(0, Math.round((end - new Date(r.startedAt).getTime()) / 1000));
    return sec < 60 ? `${sec} 秒` : `${Math.floor(sec / 60)} 分 ${sec % 60} 秒`;
  }
}

/** 瀏覽器不允許 Clipboard API 時（例如非 https）的備用複製方式 */
function legacyCopy(text: string): boolean {
  const area = document.createElement('textarea');
  area.value = text;
  area.setAttribute('readonly', '');
  area.style.position = 'fixed';
  area.style.opacity = '0';
  document.body.appendChild(area);
  area.select();
  try {
    return document.execCommand('copy');
  } catch {
    return false;
  } finally {
    area.remove();
  }
}
