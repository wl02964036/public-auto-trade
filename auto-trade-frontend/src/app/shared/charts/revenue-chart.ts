import {
  Component,
  ElementRef,
  OnDestroy,
  afterNextRender,
  computed,
  effect,
  input,
  signal,
  viewChild,
} from '@angular/core';
import { IChartApi, ISeriesApi, MouseEventParams, Time, createChart } from 'lightweight-charts';

import { RevenueRow } from '../../core/market/fundamental';
import { MA_COLORS, baseChartOptions, canDrawCharts } from './chart-theme';

/** 一般月份的柱子、創 36 個月新高的柱子、年增率線 */
const BAR = `${MA_COLORS[0]}aa`;
const HIGH = MA_COLORS[1];
const YOY = MA_COLORS[2];

/**
 * 月營收：柱狀是營收（億，右軸），折線是年增率（%，左軸）。
 * 創 36 個月新高的月份用另一個顏色標出來。
 */
@Component({
  selector: 'app-revenue-chart',
  template: `
    <div class="legend" aria-live="polite">
      @if (shown(); as s) {
        <span class="date num">{{ s.label }}</span>
        <span
          ><i [style.background]="s.high36 ? high : bar"></i>營收
          <b class="num">{{ (s.revenue / 1e8).toFixed(2) }} 億</b>
          @if (s.high36) {
            <span class="tag">36 個月新高</span>
          }
        </span>
        <span
          ><i [style.background]="yoy"></i>年增率
          <b class="num">{{
            s.yoy === null ? '—' : (s.yoy > 0 ? '+' : '') + s.yoy.toFixed(1) + '%'
          }}</b></span
        >
      }
    </div>
    <div class="chart" #host [style.height.px]="height()"></div>
  `,
  styles: `
    :host {
      display: block;
    }
    .legend {
      display: flex;
      flex-wrap: wrap;
      gap: 4px 14px;
      min-height: 20px;
      margin-bottom: 6px;
      font-size: 0.8125rem;
      color: var(--text-muted);
    }
    .legend b {
      color: var(--text);
      font-weight: 600;
    }
    .tag {
      margin-left: 6px;
      font-size: 0.75rem;
      color: ${HIGH};
    }
    i {
      display: inline-block;
      width: 10px;
      height: 8px;
      margin-right: 4px;
      vertical-align: middle;
      border-radius: 1px;
    }
    .num {
      font-variant-numeric: tabular-nums;
    }
  `,
})
export class RevenueChart implements OnDestroy {
  readonly rows = input.required<RevenueRow[]>();
  readonly height = input(260);
  protected readonly bar = BAR;
  protected readonly high = HIGH;
  protected readonly yoy = YOY;

  private readonly host = viewChild.required<ElementRef<HTMLDivElement>>('host');
  private chart: IChartApi | null = null;
  private bars: ISeriesApi<'Histogram'> | null = null;
  private line: ISeriesApi<'Line'> | null = null;
  private readonly hoverIndex = signal<number | null>(null);

  private readonly times = computed(() =>
    this.rows().map((r) => `${r.year}-${String(r.month).padStart(2, '0')}-01`),
  );

  protected readonly shown = computed(() => {
    const rows = this.rows();
    if (!rows.length) return null;
    const r = rows[this.hoverIndex() ?? rows.length - 1];
    return { ...r, label: `${r.year}-${String(r.month).padStart(2, '0')}` };
  });

  constructor() {
    afterNextRender(() => {
      if (!canDrawCharts()) return;
      try {
        this.create();
        this.render();
      } catch {
        this.chart = null;
      }
    });
    effect(() => {
      this.rows();
      if (this.chart) this.render();
    });
  }

  ngOnDestroy(): void {
    this.chart?.remove();
    this.chart = null;
  }

  private create(): void {
    const base = baseChartOptions(this.height());
    const chart = createChart(this.host().nativeElement, {
      ...base,
      leftPriceScale: { visible: true, borderVisible: false },
      localization: { ...base.localization, dateFormat: 'yyyy-MM' },
    });
    this.bars = chart.addHistogramSeries({
      priceFormat: {
        type: 'custom',
        formatter: (v: number) => `${(v / 1e8).toFixed(0)} 億`,
        minMove: 1,
      },
      priceLineVisible: false,
      lastValueVisible: false,
    });
    this.line = chart.addLineSeries({
      priceScaleId: 'left',
      color: YOY,
      lineWidth: 2,
      priceFormat: { type: 'custom', formatter: (v: number) => `${v.toFixed(0)}%`, minMove: 0.1 },
      priceLineVisible: false,
      lastValueVisible: false,
    });
    chart.subscribeCrosshairMove((p: MouseEventParams) => {
      const idx = p.time ? this.times().indexOf(p.time as string) : -1;
      this.hoverIndex.set(idx >= 0 ? idx : null);
    });
    this.chart = chart;
  }

  private render(): void {
    if (!this.chart || !this.bars || !this.line) return;
    const rows = this.rows();
    const times = this.times();
    this.bars.setData(
      rows.map((r, i) => ({
        time: times[i] as Time,
        value: r.revenue,
        color: r.high36 ? HIGH : BAR,
      })),
    );
    this.line.setData(
      rows.map((r, i) =>
        r.yoy === null ? { time: times[i] as Time } : { time: times[i] as Time, value: r.yoy },
      ),
    );
    this.chart.timeScale().fitContent();
  }
}
