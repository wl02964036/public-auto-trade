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

import { MA_COLORS, baseChartOptions, canDrawCharts } from './chart-theme';

export interface ComparePoint {
  date: string;
  a: number;
  b: number | null;
  /** 第三條線（選用） */
  c?: number | null;
}

/**
 * 兩條線比較（例如 AI 帳戶 vs 0050 的報酬率）。
 * 上方顯示滑鼠指到那天的兩個值；沒指向時顯示最後一天。
 */
@Component({
  selector: 'app-compare-chart',
  template: `
    <div class="legend">
      @if (shown(); as s) {
        <span class="num">{{ s.date }}</span>
        <span><i class="dot" [style.background]="colors[0]"></i>{{ labelA() }} <b class="num">{{ format()(s.a) }}</b></span>
        @if (s.b !== null) {
          <span><i class="dot" [style.background]="colors[1]"></i>{{ labelB() }} <b class="num">{{ format()(s.b) }}</b></span>
        }
        @if (labelC() && s.c !== null && s.c !== undefined) {
          <span><i class="dot" [style.background]="colors[2]"></i>{{ labelC() }} <b class="num">{{ format()(s.c) }}</b></span>
        }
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
      margin-bottom: 4px;
      font-size: 0.8125rem;
      color: var(--text-muted);
    }
    .legend b {
      color: var(--text);
    }
    .dot {
      display: inline-block;
      width: 8px;
      height: 8px;
      margin-right: 5px;
      border-radius: 50%;
    }
    .num {
      font-variant-numeric: tabular-nums;
    }
  `,
})
export class CompareChart implements OnDestroy {
  readonly points = input.required<ComparePoint[]>();
  readonly labelA = input('A');
  readonly labelB = input('B');
  /** 第三條線的名稱（沒給就不畫） */
  readonly labelC = input<string | null>(null);
  readonly height = input(200);
  readonly format = input<(v: number) => string>((v) => v.toLocaleString('zh-TW'));

  protected readonly colors = [MA_COLORS[0], MA_COLORS[1], MA_COLORS[2]];
  private readonly host = viewChild.required<ElementRef<HTMLDivElement>>('host');
  private chart: IChartApi | null = null;
  private seriesA: ISeriesApi<'Line'> | null = null;
  private seriesB: ISeriesApi<'Line'> | null = null;
  private seriesC: ISeriesApi<'Line'> | null = null;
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
    const priceFormat = { type: 'custom' as const, formatter: (v: number) => fmt(v), minMove: 0.01 };
    this.seriesA = chart.addLineSeries({ color: this.colors[0], lineWidth: 2, priceFormat, priceLineVisible: false });
    this.seriesB = chart.addLineSeries({
      color: this.colors[1],
      lineWidth: 2,
      lineStyle: 2,
      priceFormat,
      priceLineVisible: false,
    });
    if (this.labelC()) {
      this.seriesC = chart.addLineSeries({
        color: this.colors[2],
        lineWidth: 2,
        lineStyle: 1,
        priceFormat,
        priceLineVisible: false,
      });
    }
    chart.subscribeCrosshairMove((p: MouseEventParams) => {
      const idx = p.time ? this.points().findIndex((x) => x.date === (p.time as string)) : -1;
      this.hoverIndex.set(idx >= 0 ? idx : null);
    });
    this.chart = chart;
    if (typeof ResizeObserver !== 'undefined') {
      this.resizeObserver = new ResizeObserver(() => this.chart?.timeScale().fitContent());
      this.resizeObserver.observe(this.host().nativeElement);
    }
  }

  private render(): void {
    if (!this.chart || !this.seriesA || !this.seriesB) return;
    const pts = this.points();
    this.seriesA.setData(pts.map((p) => ({ time: p.date as Time, value: p.a })));
    this.seriesB.setData(
      pts.filter((p) => p.b !== null).map((p) => ({ time: p.date as Time, value: p.b as number })),
    );
    this.seriesC?.setData(
      pts
        .filter((p) => p.c !== null && p.c !== undefined)
        .map((p) => ({ time: p.date as Time, value: p.c as number })),
    );
    this.chart.timeScale().fitContent();
  }
}
