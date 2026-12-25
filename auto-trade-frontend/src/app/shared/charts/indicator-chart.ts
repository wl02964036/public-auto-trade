import {
  Component,
  ElementRef,
  OnDestroy,
  afterNextRender,
  computed,
  effect,
  input,
  viewChild,
} from '@angular/core';
import {
  AutoscaleInfo,
  IChartApi,
  ISeriesApi,
  LineStyle,
  LogicalRange,
  SeriesMarker,
  Time,
  createChart,
} from 'lightweight-charts';

import { baseChartOptions, canDrawCharts, priceColors } from './chart-theme';

export interface IndicatorLine {
  name: string;
  color: string;
  values: (number | null)[];
}

export interface IndicatorMarker {
  index: number;
  dir: 'golden' | 'death';
}

/**
 * K 線下方的副圖（KD、MACD…）。
 * 跟著主圖的可見範圍與滑鼠位置走（主圖把 range、hoverIndex 傳進來），自己不能拖曳縮放，
 * 這樣兩張圖的日期永遠對齊。
 * dates 必須跟主圖的 K 棒一一對應；數值為 null 的位置放空白點，不補值。
 */
@Component({
  selector: 'app-indicator-chart',
  template: `
    <div class="legend">
      <span class="title">{{ title() }}</span>
      @for (l of shown(); track l.name) {
        <span
          ><i [style.background]="l.color"></i>{{ l.name }}
          <b
            class="num"
            [class.up]="l.signed && l.value! > 0"
            [class.down]="l.signed && l.value! < 0"
            >{{ l.value === null ? '—' : l.value.toFixed(digits()) }}</b
          ></span
        >
      }
    </div>
    <div class="chart" #host [style.height.px]="height()"></div>
  `,
  styles: `
    :host {
      display: block;
      margin-top: 6px;
    }
    .legend {
      display: flex;
      flex-wrap: wrap;
      gap: 2px 14px;
      min-height: 20px;
      margin-bottom: 2px;
      font-size: 0.8125rem;
      color: var(--text-muted);
    }
    .legend .title {
      color: var(--text);
      font-weight: 600;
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
    .num {
      font-variant-numeric: tabular-nums;
    }
  `,
})
export class IndicatorChart implements OnDestroy {
  readonly title = input('');
  readonly dates = input.required<string[]>();
  readonly lines = input<IndicatorLine[]>([]);
  /** 正負柱狀（例如 MACD 的 OSC），正紅負綠 */
  readonly histogram = input<{ name: string; values: (number | null)[] } | null>(null);
  /** 水平參考線，例如 KD 的 20、80 */
  readonly guides = input<number[]>([]);
  /** 交叉標記，畫在第一條線上 */
  readonly markers = input<IndicatorMarker[]>([]);
  readonly height = input(120);
  /** 固定的縱軸範圍，例如 KD 永遠 0～100；null = 自動 */
  readonly bounds = input<[number, number] | null>(null);
  readonly digits = input(2);
  /** 主圖的可見範圍（logical index），跟著同步 */
  readonly range = input<LogicalRange | null>(null);
  /** 主圖滑鼠指到第幾根；null = 最後一根 */
  readonly hoverIndex = input<number | null>(null);

  private readonly host = viewChild.required<ElementRef<HTMLDivElement>>('host');
  private chart: IChartApi | null = null;
  private lineSeries: ISeriesApi<'Line'>[] = [];
  private histSeries: ISeriesApi<'Histogram'> | null = null;

  protected readonly shown = computed(() => {
    const n = this.dates().length;
    if (!n) return [];
    const i = this.hoverIndex() ?? n - 1;
    const h = this.histogram();
    return [
      ...this.lines().map((l) => ({
        name: l.name,
        color: l.color,
        value: l.values[i] ?? null,
        signed: false,
      })),
      ...(h
        ? [{ name: h.name, color: 'transparent', value: h.values[i] ?? null, signed: true }]
        : []),
    ];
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
      this.lines();
      this.histogram();
      this.markers();
      if (this.chart) this.render();
    });
    effect(() => {
      const r = this.range();
      if (this.chart && r) this.chart.timeScale().setVisibleLogicalRange(r);
    });
    effect(() => {
      const i = this.hoverIndex();
      const first = this.lineSeries[0];
      if (!this.chart || !first) return;
      const date = i === null ? null : this.dates()[i];
      const v = i === null ? null : this.lines()[0]?.values[i];
      if (date && v !== null && v !== undefined) {
        this.chart.setCrosshairPosition(v, date as Time, first);
      } else {
        this.chart.clearCrosshairPosition();
      }
    });
  }

  ngOnDestroy(): void {
    this.chart?.remove();
    this.chart = null;
  }

  private create(): void {
    const chart = createChart(this.host().nativeElement, {
      ...baseChartOptions(this.height()),
      handleScroll: false,
      handleScale: false,
    });
    const digits = this.digits();
    const priceFormat = {
      type: 'price' as const,
      precision: digits,
      minMove: 1 / 10 ** digits,
    };
    if (this.histogram()) {
      this.histSeries = chart.addHistogramSeries({
        priceFormat,
        priceLineVisible: false,
        lastValueVisible: false,
      });
    }
    const bounds = this.bounds();
    this.lineSeries = this.lines().map((l) =>
      chart.addLineSeries({
        color: l.color,
        lineWidth: 2,
        priceFormat,
        // 不讓交叉箭頭把縱軸撐大（副圖很矮，撐大後線會被壓扁）
        autoscaleInfoProvider: (original: () => AutoscaleInfo | null) => {
          if (bounds) return { priceRange: { minValue: bounds[0], maxValue: bounds[1] } };
          const r = original();
          return r ? { priceRange: r.priceRange } : null;
        },
        priceLineVisible: false,
        lastValueVisible: false,
        crosshairMarkerVisible: false,
      }),
    );
    const anchor = this.lineSeries[0] ?? this.histSeries;
    for (const g of this.guides()) {
      anchor?.createPriceLine({
        price: g,
        color: '#8c97ab',
        lineWidth: 1,
        lineStyle: LineStyle.Dashed,
        axisLabelVisible: true,
        title: '',
      });
    }
    this.chart = chart;
  }

  private render(): void {
    if (!this.chart) return;
    const dates = this.dates();
    // 空白點：沒有值的日期也要佔位，跟主圖的 logical index 才會對齊
    const toData = (values: (number | null)[]) =>
      dates.map((d, i) =>
        values[i] === null || values[i] === undefined
          ? { time: d as Time }
          : { time: d as Time, value: values[i]! },
      );
    this.lines().forEach((l, i) => this.lineSeries[i]?.setData(toData(l.values)));
    const h = this.histogram();
    if (h && this.histSeries) {
      const { up, down } = priceColors();
      this.histSeries.setData(
        dates.map((d, i) => {
          const v = h.values[i];
          return v === null || v === undefined
            ? { time: d as Time }
            : { time: d as Time, value: v, color: `${v >= 0 ? up : down}99` };
        }),
      );
    }
    const first = this.lineSeries[0];
    if (first) {
      const { up, down } = priceColors();
      const marks: SeriesMarker<Time>[] = this.markers()
        .filter((m) => m.index < dates.length)
        .map((m) => ({
          time: dates[m.index] as Time,
          position: m.dir === 'golden' ? 'belowBar' : 'aboveBar',
          shape: m.dir === 'golden' ? 'arrowUp' : 'arrowDown',
          color: m.dir === 'golden' ? up : down,
          size: 0.6,
        }));
      first.setMarkers(marks);
    }
    const r = this.range();
    if (r) this.chart.timeScale().setVisibleLogicalRange(r);
    else this.chart.timeScale().fitContent();
  }
}
