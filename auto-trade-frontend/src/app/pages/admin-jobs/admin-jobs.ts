import { DatePipe, DecimalPipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { Component, OnDestroy, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { forkJoin } from 'rxjs';

import { DATASET_LABELS, DataStatus, Job, describeCron } from '../../core/admin/admin.model';
import { AdminApiService } from '../../core/admin/admin-api.service';

/** 排程列表（管理員）：資料狀態、每個排程的時間、啟用、立即執行 */
@Component({
  selector: 'app-admin-jobs',
  imports: [DatePipe, DecimalPipe, FormsModule, RouterLink],
  templateUrl: './admin-jobs.html',
  styleUrl: './admin-jobs.scss',
})
export class AdminJobs implements OnInit, OnDestroy {
  private readonly api = inject(AdminApiService);

  protected readonly jobs = signal<Job[]>([]);
  protected readonly status = signal<DataStatus[]>([]);
  protected readonly error = signal('');
  protected readonly confirmKey = signal<string | null>(null);
  /** 按了「重新整理」正在讀 */
  protected readonly refreshing = signal(false);
  protected readonly refreshedAt = signal<Date | null>(null);
  /** 按了「立即執行」、還在送出的那一個 */
  protected readonly starting = signal<string | null>(null);
  protected readonly editingKey = signal<string | null>(null);
  protected cronDraft = '';
  protected readonly describeCron = describeCron;
  protected readonly datasetLabels = DATASET_LABELS;

  private timer: ReturnType<typeof setInterval> | undefined;

  ngOnInit(): void {
    this.load();
    // 有排程在執行時，每 5 秒更新一次狀態
    this.timer = setInterval(() => {
      if (this.jobs().some((j) => j.running)) this.load();
    }, 5000);
  }

  ngOnDestroy(): void {
    clearInterval(this.timer);
  }

  load(): void {
    this.api
      .jobs()
      .subscribe({ next: (jobs) => this.jobs.set(jobs), error: (e) => this.showError(e) });
    this.api
      .dataStatus()
      .subscribe({ next: (s) => this.status.set(s), error: (e) => this.showError(e) });
  }

  /** 「重新整理」按鈕：按下去顯示整理中，好了顯示更新時間 */
  refresh(): void {
    if (this.refreshing()) return;
    this.refreshing.set(true);
    forkJoin({ jobs: this.api.jobs(), status: this.api.dataStatus() }).subscribe({
      next: ({ jobs, status }) => {
        this.jobs.set(jobs);
        this.status.set(status);
        this.refreshing.set(false);
        this.refreshedAt.set(new Date());
      },
      error: (e) => {
        this.refreshing.set(false);
        this.showError(e);
      },
    });
  }

  /** 歷史回補比較久，需要按兩次確認 */
  run(job: Job): void {
    if (job.key === 'history-backfill' && this.confirmKey() !== job.key) {
      this.confirmKey.set(job.key);
      return;
    }
    this.confirmKey.set(null);
    this.error.set('');
    this.starting.set(job.key);
    this.api.runJob(job.key).subscribe({
      next: () => {
        this.starting.set(null);
        this.load();
      },
      error: (e) => {
        this.starting.set(null);
        this.showError(e);
      },
    });
  }

  toggle(job: Job): void {
    this.api.updateJob(job.key, { enabled: !job.enabled }).subscribe({
      next: (updated) => this.replace(updated),
      error: (e) => this.showError(e),
    });
  }

  startEdit(job: Job): void {
    this.editingKey.set(job.key);
    this.cronDraft = job.cron;
  }

  saveCron(job: Job): void {
    this.api.updateJob(job.key, { cron: this.cronDraft }).subscribe({
      next: (updated) => {
        this.replace(updated);
        this.editingKey.set(null);
      },
      error: (e) => this.showError(e),
    });
  }

  private replace(updated: Job): void {
    this.jobs.update((list) => list.map((j) => (j.key === updated.key ? updated : j)));
  }

  private showError(e: HttpErrorResponse): void {
    this.error.set(e.error?.detail ?? e.error?.message ?? `操作失敗（HTTP ${e.status}）`);
  }
}
