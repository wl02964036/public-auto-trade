import { Component, OnInit, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';

import { AdminApiService } from '../../core/admin/admin-api.service';
import { DebateDetail, DebateItem, DebateSummary } from '../../core/analyst/analyst.model';
import * as f from '../../core/market/format';

const STANCES: Record<DebateItem['stance'], string> = {
  BUY: '買進',
  HOLD: '續抱',
  SELL: '賣出',
  WAIT: '先不買',
};

const GROUPS: { key: DebateItem['group']; title: string; hint: string }[] = [
  { key: 'SIM', title: '0050 與辯論帳戶的持股', hint: '' },
  { key: 'MINE', title: '你的持股', hint: '只給意見、不計分，辯論帳戶不會照這裡操作。' },
  { key: 'CANDIDATE', title: '候選', hint: '主持人從選股清單挑的，最多 5 檔。' },
];

const WEEKDAYS = ['日', '一', '二', '三', '四', '五', '六'];

/**
 * 多空辯論（管理員）：正方、反方各自看同一份資料寫理由，主持人裁決。
 * 裁決放最上面；每檔一張卡片，先寫裁決與「什麼情況代表看錯」，正反方說法收合。
 */
@Component({
  selector: 'app-analyst-debate',
  imports: [RouterLink],
  templateUrl: './analyst-debate.html',
  styleUrls: ['../market/market-page.scss', './analyst-debate.scss'],
})
export class AnalystDebate implements OnInit {
  private readonly api = inject(AdminApiService);
  protected readonly f = f;
  protected readonly stances = STANCES;

  protected readonly list = signal<DebateSummary[] | null>(null);
  protected readonly selected = signal<DebateDetail | null>(null);
  protected readonly error = signal<string | null>(null);
  /** 最後點的那篇（慢回來的舊請求不要蓋掉） */
  private wanted = 0;

  protected readonly groups = computed(() => {
    const items = this.selected()?.content.items ?? [];
    return GROUPS.map((g) => ({ ...g, items: items.filter((i) => i.group === g.key) })).filter(
      (g) => g.items.length,
    );
  });

  ngOnInit(): void {
    this.api.debates().subscribe({
      next: (list) => {
        this.list.set(list);
        if (list.length) this.open(list[0].id);
      },
      error: () => this.error.set('讀取辯論失敗，請稍後再試'),
    });
  }

  protected open(id: number): void {
    this.wanted = id;
    this.error.set(null);
    this.api.debate(id).subscribe({
      next: (d) => id === this.wanted && this.selected.set(d),
      error: () => id === this.wanted && this.error.set('讀取這篇辯論失敗，請稍後再試'),
    });
  }

  protected dateLabel(date: string): string {
    const [, m, d] = date.split('-');
    return `${Number(m)}/${Number(d)}（${WEEKDAYS[new Date(`${date}T12:00:00Z`).getUTCDay()]}）`;
  }

  protected label(id: string, name: string | null): string {
    return name ? `${id} ${name}` : id;
  }

  protected jump(id: string): void {
    document.getElementById(`debate-${id}`)?.scrollIntoView({ behavior: 'smooth', block: 'start' });
  }
}
