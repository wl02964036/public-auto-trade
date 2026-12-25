import { Component, OnInit, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';

import { AdminApiService } from '../../core/admin/admin-api.service';
import {
  ACTION_LABELS,
  CallAction,
  OUTCOME_LABELS,
  ScoreRow,
  Scorecard,
} from '../../core/analyst/analyst.model';
import * as f from '../../core/market/format';

const KIND_LABELS: Record<string, string> = { POSTMARKET: '盤後', PREMARKET: '盤前' };

/**
 * AI 成績單（管理員）：AI 判斷準不準、信心有沒有意義、AI 帳戶跟 0050 比賽的結果。
 * 這頁是將來決定「要不要讓 AI 真的下單」的依據，所以樣本不夠的地方都會標出來。
 */
@Component({
  selector: 'app-analyst-scorecard',
  imports: [RouterLink],
  templateUrl: './analyst-scorecard.html',
  styleUrls: ['../market/market-page.scss', './analyst-scorecard.scss'],
})
export class AnalystScorecard implements OnInit {
  private readonly api = inject(AdminApiService);
  protected readonly f = f;
  protected readonly Math = Math;
  protected readonly actions = ACTION_LABELS;
  protected readonly outcomes = OUTCOME_LABELS;
  protected readonly kinds = KIND_LABELS;

  protected readonly data = signal<Scorecard | null>(null);
  protected readonly error = signal<string | null>(null);

  protected readonly min = computed(() => this.data()?.minSample ?? 10);

  /** 信心 1～5 都列出來（沒有判斷的也列，看得出缺哪些） */
  protected readonly confidence = computed(() => {
    const rows = this.data()?.calls.byConfidence ?? [];
    return [1, 2, 3, 4, 5].map((c) => rows.find((r) => Number(r.key) === c) ?? empty(c));
  });

  /** 信心高（4～5）跟低（1～2）的勝率比較：信心有沒有意義 */
  protected readonly calibration = computed(() => {
    const rows = this.confidence();
    const sum = (list: ScoreRow[]) =>
      list.reduce((a, r) => ({ win: a.win + r.win, loss: a.loss + r.loss }), { win: 0, loss: 0 });
    const hi = sum(rows.filter((r) => Number(r.key) >= 4));
    const lo = sum(rows.filter((r) => Number(r.key) <= 2));
    const rate = (x: { win: number; loss: number }) =>
      x.win + x.loss ? (x.win / (x.win + x.loss)) * 100 : null;
    return { hi: rate(hi), hiN: hi.win + hi.loss, lo: rate(lo), loN: lo.win + lo.loss };
  });

  protected readonly beatPct = computed(() => {
    const s = this.data()?.sim;
    return s?.comparedDays ? ((s.beatDays ?? 0) / s.comparedDays) * 100 : null;
  });

  protected readonly excess = computed(() => {
    const s = this.data()?.sim;
    return s?.returnPct != null && s.benchmarkReturnPct != null ? s.returnPct - s.benchmarkReturnPct : null;
  });

  ngOnInit(): void {
    this.api.analystScorecard().subscribe({
      next: (d) => this.data.set(d),
      error: () => this.error.set('讀取成績單失敗，請稍後再試'),
    });
  }

  protected kindLabel(key: ScoreRow['key']): string {
    return KIND_LABELS[String(key)] ?? String(key);
  }

  protected actionLabel(key: ScoreRow['key']): string {
    return this.actions[key as CallAction] ?? String(key);
  }

  protected rate(r: ScoreRow | null | undefined): string {
    return r?.winRate == null ? '—' : `${r.winRate.toFixed(0)}%`;
  }

  /** 跟 0050 比的勝率 */
  protected relRate(r: ScoreRow | null | undefined): string {
    return r?.relWinRate == null ? '—' : `${r.relWinRate.toFixed(0)}%`;
  }

  /** 5 日漲跌減同期 0050 */
  protected excessVs0050(ret5d: number | null, bench: number | null | undefined): number | null {
    return ret5d == null || bench == null ? null : Math.round((ret5d - bench) * 100) / 100;
  }

  protected horizonLabel(days: number): string {
    return days <= 60 ? '約 3 個月' : days <= 120 ? '約 6 個月' : `${days} 個交易日`;
  }

  protected groupLabel(key: string): string {
    return key === 'CORE' ? '核心（ETF）' : '衛星（個股）';
  }

  protected pctRate(v: number | null | undefined): string {
    return v == null ? '—' : `${v.toFixed(0)}%`;
  }

  /** 已定輸贏（對＋錯）少於門檻 */
  protected few(r: ScoreRow | null | undefined): boolean {
    return !r || r.win + r.loss < this.min();
  }

  protected barWidth(r: ScoreRow): number {
    return r.winRate ?? 0;
  }
}

function empty(key: number): ScoreRow {
  return {
    key,
    decided: 0,
    win: 0,
    loss: 0,
    flat: 0,
    unfilled: 0,
    pending: 0,
    winRate: null,
    avgTradeRet: null,
    avgRet5d: null,
    avgRet20d: null,
  };
}
