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

import { baseChartOptions, canDrawCharts, cssVar } from './chart-theme';

/**
 * 河流圖帶的顏色：同一個藍色由暗到亮（便宜 → 貴）。
 * 刻意不用紅綠（台股紅綠代表漲跌），股價線用文字色，最醒目。
 */
export const BAND_COLORS = ['#24508a', '#2f6db3', '#3987e5', '#6fa6ec', '#a7c8f4'] as const;

/**
 * 河流圖：股價線 + 幾條「每股盈餘 × 倍數」的帶。
 * 滑鼠移到某一天，上方顯示那天的股價與各帶的價位。
 */
@Component({
  selector: 'app-band-chart',
  template: `
    <div class="legend" aria-live="polite">
      @if (shown(); as s) {
        <span class="date num">{{ s.date }}</span>
        <span
          ><i class="close"></i>股價 <b class="num">{{ fmt(s.close) }}</b></span
        >
        @for (b of s.bands; track b.label) {
          <span
            ><i [style.background]="b.color"></i>{{ b.label }}
            <b class="num">{{ b.value === null ? '—' : fmt(b.value) }}</b></span
          >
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
      margin-bottom: 6px;
      font-size: 0.8125rem;
      color: var(--text-muted);
    }
    .legend b {
      color: var(--text);
      font-weight: 600;
    }
    i {
      display: inline-block;
      width: 10px;
      height: 2px;
      margin-right: 4px;
      vertical-align: middle;
      border-radius: 1px;
    }
    i.close {
      height: 3px;
      background: var(--text);
    }
    .num {
      font-variant-numeric: tabular-nums;
    }
  `,
})
export class BandChart implements OnDestroy {
  readonly dates = input.required<string[]>();
  readonly close = input.required<number[]>();
  readonly bands = input.required<(number | null)[][]>();
  /** 每條帶的名稱，例如「12.3 倍」 */
  readonly labels = input.required<string[]>();
  readonly height = input(380);

  private readonly host = viewChild.required<ElementRef<HTMLDivElement>>('host');
  private chart: IChartApi | null = null;
  private closeSeries: ISeriesApi<'Line'> | null = null;
  private bandSeries: ISeriesApi<'Line'>[] = [];
  private readonly hoverIndex = signal<number | null>(null);

  protected readonly shown = computed(() => {
    const dates = this.dates();
    if (!dates.length) return null;
    const i = this.hoverIndex() ?? dates.length - 1;
    const labels = this.labels();
    return {
      date: dates[i],
      close: this.close()[i],
      // 由貴到便宜排，跟圖上由上到下一致
      bands: this.bands()
        .map((b, k) => ({ label: labels[k], color: BAND_COLORS[k], value: b[i] }))
        .reverse(),
    };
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
      this.dates();
      this.bands();
      if (this.chart) this.render();
    });
  }

  ngOnDestroy(): void {
    this.chart?.remove();
    this.chart = null;
  }

  protected fmt(v: number): string {
    return v.toLocaleString('zh-TW', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
  }

  private create(): void {
    const chart = createChart(this.host().nativeElement, baseChartOptions(this.height()));
    this.bandSeries = BAND_COLORS.map((color) =>
      chart.addLineSeries({
        color,
        lineWidth: 2,
        priceLineVisible: false,
        lastValueVisible: true,
        crosshairMarkerVisible: false,
      }),
    );
    this.closeSeries = chart.addLineSeries({
      color: cssVar('--text', '#e6ebf5'),
      lineWidth: 2,
      priceLineVisible: false,
    });
    chart.subscribeCrosshairMove((p: MouseEventParams) => {
      const idx = p.time ? this.dates().indexOf(p.time as string) : -1;
      this.hoverIndex.set(idx >= 0 ? idx : null);
    });
    this.chart = chart;
  }

  private render(): void {
    if (!this.chart || !this.closeSeries) return;
    const dates = this.dates();
    const close = this.close();
    this.closeSeries.setData(dates.map((d, i) => ({ time: d as Time, value: close[i] })));
    const labels = this.labels();
    this.bands().forEach((band, k) => {
      const s = this.bandSeries[k];
      if (!s) return;
      s.applyOptions({ title: labels[k] ?? '' });
      s.setData(
        dates.map((d, i) =>
          band[i] === null ? { time: d as Time } : { time: d as Time, value: band[i]! },
        ),
      );
    });
    this.chart.timeScale().fitContent();
  }
}
