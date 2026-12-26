import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';

import { environment } from '../../../environments/environment';
import { DataStatus, Job, JobRun, ServerFinmindStatus, WatchStock, WatchTier } from './admin.model';
import { ScreenBacktest, ScreenToday } from '../screen/screen.model';
import { EventsResponse } from '../events/events.model';
import { MarketNote, MarketNoteInput } from '../events/market-note.model';
import {
  AnalystPack,
  AnalystOverview,
  AnalystToday,
  SimAccount,
  Scorecard,
  ChatMessage,
  DebateDetail,
  DebateSummary,
  Lesson,
  ReportDetail,
  ReportSummary,
} from '../analyst/analyst.model';

/** 管理員專用 API（後端 /api/admin/**，只有管理員能呼叫） */
@Injectable({ providedIn: 'root' })
export class AdminApiService {
  private readonly http = inject(HttpClient);
  private readonly base = `${environment.apiBaseUrl}/api/admin`;

  jobs(): Observable<Job[]> {
    return this.http.get<Job[]>(`${this.base}/jobs`);
  }

  updateJob(key: string, change: { enabled?: boolean; cron?: string }): Observable<Job> {
    return this.http.patch<Job>(`${this.base}/jobs/${key}`, change);
  }

  runJob(key: string): Observable<{ runId: number }> {
    return this.http.post<{ runId: number }>(`${this.base}/jobs/${key}/run`, {});
  }

  runs(jobKey: string | null, limit = 50): Observable<JobRun[]> {
    const params: Record<string, string> = { limit: String(limit) };
    if (jobKey) params['jobKey'] = jobKey;
    return this.http.get<JobRun[]>(`${this.base}/jobs/runs`, { params });
  }

  /** AI 分析師的資料包（管理員自己的自選股、持股、預算＋排程收集的資料） */
  analystPack(): Observable<AnalystPack> {
    return this.http.get<AnalystPack>(`${this.base}/analyst/pack`);
  }

  analystChat(): Observable<ChatMessage[]> {
    return this.http.get<ChatMessage[]>(`${this.base}/analyst/chat`);
  }

  askAnalyst(question: string): Observable<ChatMessage> {
    return this.http.post<ChatMessage>(`${this.base}/analyst/chat`, { question });
  }

  resetSimAccount(): Observable<SimAccount> {
    return this.http.post<SimAccount>(`${this.base}/analyst/sim/reset`, {});
  }

  analystOverview(): Observable<AnalystOverview> {
    return this.http.get<AnalystOverview>(`${this.base}/analyst/overview`);
  }

  /** 市場大事 */
  marketNotes(): Observable<MarketNote[]> {
    return this.http.get<MarketNote[]>(`${this.base}/market-notes`);
  }

  researchMarketNote(query: string): Observable<MarketNote> {
    return this.http.post<MarketNote>(`${this.base}/market-notes/research`, { query });
  }

  createMarketNote(body: MarketNoteInput): Observable<MarketNote> {
    return this.http.post<MarketNote>(`${this.base}/market-notes`, body);
  }

  updateMarketNote(id: number, body: MarketNoteInput, confirm = false): Observable<MarketNote> {
    return this.http.put<MarketNote>(`${this.base}/market-notes/${id}?confirm=${confirm}`, body);
  }

  deleteMarketNote(id: number): Observable<void> {
    return this.http.delete<void>(`${this.base}/market-notes/${id}`);
  }

  events(from?: string, to?: string): Observable<EventsResponse> {
    const params: Record<string, string> = {};
    if (from) params['from'] = from;
    if (to) params['to'] = to;
    return this.http.get<EventsResponse>(`${this.base}/events`, { params });
  }

  analystScorecard(): Observable<Scorecard> {
    return this.http.get<Scorecard>(`${this.base}/analyst/scorecard`);
  }

  simAccount(): Observable<SimAccount> {
    return this.http.get<SimAccount>(`${this.base}/analyst/sim`);
  }

  /** 多空辯論（最近 60 篇） */
  debates(): Observable<DebateSummary[]> {
    return this.http.get<DebateSummary[]>(`${this.base}/debates`);
  }

  debate(id: number): Observable<DebateDetail> {
    return this.http.get<DebateDetail>(`${this.base}/debates/${id}`);
  }

  /** 辯論帳戶（還沒開戶時只有 opened: false） */
  debateAccount(): Observable<SimAccount> {
    return this.http.get<SimAccount>(`${this.base}/debates/account`);
  }

  analystToday(): Observable<AnalystToday> {
    return this.http.get<AnalystToday>(`${this.base}/analyst/today`);
  }

  analystReports(): Observable<ReportSummary[]> {
    return this.http.get<ReportSummary[]>(`${this.base}/analyst/reports`);
  }

  analystReport(id: number): Observable<ReportDetail> {
    return this.http.get<ReportDetail>(`${this.base}/analyst/reports/${id}`);
  }

  analystLessons(): Observable<Lesson[]> {
    return this.http.get<Lesson[]>(`${this.base}/analyst/lessons`);
  }

  decideLesson(id: number, status: 'APPROVED' | 'REJECTED' | 'RETIRED'): Observable<void> {
    return this.http.put<void>(`${this.base}/analyst/lessons/${id}`, { status });
  }

  screenToday(): Observable<ScreenToday> {
    return this.http.get<ScreenToday>(`${this.base}/screen/today`);
  }

  screenBacktest(horizon: number): Observable<ScreenBacktest> {
    return this.http.get<ScreenBacktest>(`${this.base}/screen/backtest`, {
      params: { horizon: String(horizon) },
    });
  }

  dataStatus(): Observable<DataStatus[]> {
    return this.http.get<DataStatus[]>(`${this.base}/data-status`);
  }

  finmindStatus(): Observable<ServerFinmindStatus> {
    return this.http.get<ServerFinmindStatus>(`${this.base}/finmind`);
  }

  watchlist(): Observable<WatchStock[]> {
    return this.http.get<WatchStock[]>(`${this.base}/watchlist`);
  }

  addWatch(stockId: string, tier: WatchTier, note: string | null): Observable<WatchStock> {
    return this.http.post<WatchStock>(`${this.base}/watchlist`, { stockId, tier, note });
  }

  updateWatch(stockId: string, tier: WatchTier, note: string | null): Observable<WatchStock> {
    return this.http.patch<WatchStock>(`${this.base}/watchlist/${stockId}`, { tier, note });
  }

  removeWatch(stockId: string): Observable<void> {
    return this.http.delete<void>(`${this.base}/watchlist/${stockId}`);
  }
}
