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
import {
  IChartApi,
  ISeriesApi,
  LineStyle,
  MouseEventParams,
  Time,
  createChart,
} from 'lightweight-charts';

import { baseChartOptions, canDrawCharts, priceColors } from './chart-theme';

export interface ComboSeries {
  name: string;
  color: string;
  values: (number | null)[];
  /** 左軸或右軸（不同單位放不同軸，例如張數放左、股價放右） */
  scale: 'left' | 'right';
  /** bars = 正負柱狀（正紅負綠）；line = 折線 */
  kind?: 'line' | 'bars';
  /** 虛線：例如當作參考的股價 */
  dashed?: boolean;
  /** 圖例與軸上的數字格式 */
  format?: (v: number) => string;
}

const defaultFormat = (v: number) => v.toLocaleString('zh-TW', { maximumFractionDigits: 2 });

/**
 * 同一條時間軸、左右兩個縱軸的組合圖（例如：法人累計買賣超 + 股價、外資持股比例 + 股價）。
 * 滑鼠移到某一天，上方顯示那天每條線的值；沒指向時顯示最後一天。
 */
@Component({
  selector: 'app-combo-chart',
  template: `
    <div class="legend" aria-live="polite">
      @if (shown(); as s) {
        <span class="date num">{{ s.date }}</span>
        @for (v of s.values; track v.name) {
          <span
            ><i [style.background]="v.color" [class.dashed]="v.dashed"></i>{{ v.name }}
            <b
              class="num"
              [class.up]="v.signed && v.raw! > 0"
              [class.down]="v.signed && v.raw! < 0"
              >{{ v.text }}</b
            ></span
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
    .legend .up {
      color: var(--price-up);
    }
    .legend .down {
      color: var(--price-down);
    }
    i {
      display: inline-block;
      width: 10px;
      height: 2px;
      margin-right: 4px;
      vertical-align: middle;
      border-radius: 1px;
    }
    i.dashed {
      background: repeating-linear-gradient(
        90deg,
        currentColor 0 3px,
        transparent 3px 5px
      ) !important;
    }
    .num {
      font-variant-numeric: tabular-nums;
    }
  `,
})
export class ComboChart implements OnDestroy {
  readonly dates = input.required<string[]>();
  readonly series = input.required<ComboSeries[]>();
  readonly height = input(260);
  /** 左軸畫一條 0 的參考線（累計買賣超用） */
  readonly zeroLine = input(false);

  private readonly host = viewChild.required<ElementRef<HTMLDivElement>>('host');
  private chart: IChartApi | null = null;
  private apis: (ISeriesApi<'Line'> | ISeriesApi<'Histogram'>)[] = [];
  private readonly hoverIndex = signal<number | null>(null);
  private resizeObserver: ResizeObserver | null = null;

  protected readonly shown = computed(() => {
    const dates = this.dates();
    if (!dates.length) return null;
    const i = this.hoverIndex() ?? dates.length - 1;
    return {
      date: dates[i],
      values: this.series().map((s) => {
        const raw = s.values[i] ?? null;
        return {
          name: s.name,
          color: s.color,
          dashed: !!s.dashed,
          signed: s.kind === 'bars',
          raw,
          text: raw === null ? '—' : (s.format ?? defaultFormat)(raw),
        };
      }),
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
      this.series();
      if (this.chart) this.render();
    });
  }

  ngOnDestroy(): void {
    this.resizeObserver?.disconnect();
    this.chart?.remove();
    this.chart = null;
  }

  private create(): void {
    const hasLeft = this.series().some((s) => s.scale === 'left');
    const chart = createChart(this.host().nativeElement, {
      ...baseChartOptions(this.height()),
      leftPriceScale: { visible: hasLeft, borderVisible: false },
    });
    this.apis = this.series().map((s) => {
      const fmt = s.format ?? defaultFormat;
      const common = {
        priceScaleId: s.scale,
        priceFormat: { type: 'custom' as const, formatter: (v: number) => fmt(v), minMove: 0.01 },
        priceLineVisible: false,
        lastValueVisible: false,
      };
      return s.kind === 'bars'
        ? chart.addHistogramSeries(common)
        : chart.addLineSeries({
            ...common,
            color: s.color,
            lineWidth: 2,
            lineStyle: s.dashed ? LineStyle.Dashed : LineStyle.Solid,
            crosshairMarkerVisible: false,
          });
    });
    if (this.zeroLine()) {
      const first = this.series().findIndex((s) => s.scale === 'left');
      this.apis[first]?.createPriceLine({
        price: 0,
        color: '#8c97ab',
        lineWidth: 1,
        lineStyle: LineStyle.Dashed,
        axisLabelVisible: false,
        title: '',
      });
    }
    chart.subscribeCrosshairMove((p: MouseEventParams) => {
      const idx = p.time ? this.dates().indexOf(p.time as string) : -1;
      this.hoverIndex.set(idx >= 0 ? idx : null);
    });
    this.chart = chart;
    if (typeof ResizeObserver !== 'undefined') {
      this.resizeObserver = new ResizeObserver(() => this.chart?.timeScale().fitContent());
      this.resizeObserver.observe(this.host().nativeElement);
    }
  }

  private render(): void {
    if (!this.chart) return;
    const dates = this.dates();
    const { up, down } = priceColors();
    this.series().forEach((s, k) => {
      const api = this.apis[k];
      if (!api) return;
      const data = dates.map((d, i) => {
        const v = s.values[i];
        if (v === null || v === undefined) return { time: d as Time };
        return s.kind === 'bars'
          ? { time: d as Time, value: v, color: v >= 0 ? up : down }
          : { time: d as Time, value: v };
      });
      (api as ISeriesApi<'Line'>).setData(data);
    });
    this.chart.timeScale().fitContent();
  }
}
