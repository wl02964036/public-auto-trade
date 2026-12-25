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

import { MA_COLORS, baseChartOptions, canDrawCharts, priceColors } from './chart-theme';

export interface SeriesPoint {
  date: string;
  value: number;
}

/**
 * 單一數列的時間圖：
 * - bars：正負柱狀（買超紅、賣超綠），例如法人買賣超
 * - line：折線，例如融資餘額
 * 滑鼠移到某一天，上方顯示那天的值；沒指向時顯示最後一天。
 */
@Component({
  selector: 'app-series-chart',
  template: `
    <div class="legend">
      @if (shown(); as s) {
        <span class="date num">{{ s.date }}</span>
        <b
          class="num"
          [class.up]="kind() === 'bars' && s.value > 0"
          [class.down]="kind() === 'bars' && s.value < 0"
          >{{ format()(s.value) }}</b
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
      gap: 10px;
      min-height: 20px;
      margin-bottom: 4px;
      font-size: 0.8125rem;
      color: var(--text-muted);
    }
    .legend b {
      color: var(--text);
    }
    .legend .up {
      color: var(--price-up);
    }
    .legend .down {
      color: var(--price-down);
    }
    .num {
      font-variant-numeric: tabular-nums;
    }
  `,
})
export class SeriesChart implements OnDestroy {
  readonly points = input.required<SeriesPoint[]>();
  readonly kind = input<'bars' | 'line'>('line');
  readonly height = input(180);
  readonly format = input<(v: number) => string>((v) => v.toLocaleString('zh-TW'));

  private readonly host = viewChild.required<ElementRef<HTMLDivElement>>('host');
  private chart: IChartApi | null = null;
  private series: ISeriesApi<'Histogram'> | ISeriesApi<'Line'> | null = null;
  private readonly hoverIndex = signal<number | null>(null);
  private resizeObserver: ResizeObserver | null = null;

  protected readonly shown = computed(() => {
    const pts = this.points();
    if (!pts.length) return null;
    return pts[this.hoverIndex() ?? pts.length - 1];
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
      this.points();
      if (this.chart) this.render();
    });
  }

  ngOnDestroy(): void {
    this.resizeObserver?.disconnect();
    this.chart?.remove();
    this.chart = null;
  }

  private create(): void {
    const chart = createChart(this.host().nativeElement, baseChartOptions(this.height()));
    const fmt = this.format();
    const priceFormat = {
      type: 'custom' as const,
      formatter: (v: number) => fmt(v),
      minMove: 0.01,
    };
    this.series =
      this.kind() === 'bars'
        ? chart.addHistogramSeries({
            priceFormat,
            priceLineVisible: false,
            lastValueVisible: false,
          })
        : chart.addLineSeries({
            color: MA_COLORS[0],
            lineWidth: 2,
            priceFormat,
            priceLineVisible: false,
          });
    chart.subscribeCrosshairMove((p: MouseEventParams) => {
      const idx = p.time ? this.points().findIndex((x) => x.date === (p.time as string)) : -1;
      this.hoverIndex.set(idx >= 0 ? idx : null);
    });
    this.chart = chart;
    // 第一次畫的時候容器寬度可能還沒確定（手機特別明顯），寬度變了就重新撐滿
    if (typeof ResizeObserver !== 'undefined') {
      this.resizeObserver = new ResizeObserver(() => this.chart?.timeScale().fitContent());
      this.resizeObserver.observe(this.host().nativeElement);
    }
  }

  private render(): void {
    if (!this.chart || !this.series) return;
    const { up, down } = priceColors();
    const pts = this.points();
    if (this.kind() === 'bars') {
      (this.series as ISeriesApi<'Histogram'>).setData(
        pts.map((p) => ({ time: p.date as Time, value: p.value, color: p.value >= 0 ? up : down })),
      );
    } else {
      (this.series as ISeriesApi<'Line'>).setData(
        pts.map((p) => ({ time: p.date as Time, value: p.value })),
      );
    }
    this.chart.timeScale().fitContent();
  }
}
