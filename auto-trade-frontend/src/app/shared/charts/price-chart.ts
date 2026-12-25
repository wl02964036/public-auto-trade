import {
  Component,
  ElementRef,
  OnDestroy,
  afterNextRender,
  computed,
  effect,
  input,
  output,
  signal,
  viewChild,
} from '@angular/core';
import {
  IChartApi,
  ISeriesApi,
  LineStyle,
  LogicalRange,
  MouseEventParams,
  Time,
  createChart,
} from 'lightweight-charts';

import { DailyBar } from '../../core/market/market.model';
import { sma } from '../../core/market/indicators';
import { MA_COLORS, baseChartOptions, canDrawCharts, priceColors } from './chart-theme';

/**
 * K 線 + 均線 + 成交量（同一張圖下方 20% 高度）。
 * 滑鼠移到某一天，左上角顯示那天的開高低收、漲跌與均線值；沒指向時顯示最後一天。
 */
@Component({
  selector: 'app-price-chart',
  template: `
    <div class="legend" aria-live="polite">
      @if (shown(); as s) {
        <span class="date num">{{ s.bar.date }}</span>
        <span
          >開 <b class="num">{{ fmt(s.bar.open) }}</b></span
        >
        <span
          >高 <b class="num">{{ fmt(s.bar.high) }}</b></span
        >
        <span
          >低 <b class="num">{{ fmt(s.bar.low) }}</b></span
        >
        <span
          >收
          <b class="num" [class.up]="s.pct > 0" [class.down]="s.pct < 0">{{ fmt(s.bar.close) }}</b>
          <b class="num pct" [class.up]="s.pct > 0" [class.down]="s.pct < 0"
            >{{ s.pct > 0 ? '+' : '' }}{{ s.pct.toFixed(2) }}%</b
          ></span
        >
        @for (m of s.mas; track m.period) {
          <span class="ma"
            ><i [style.background]="m.color"></i>MA{{ m.period }}
            <b class="num">{{ m.value === null ? '—' : fmt(m.value) }}</b></span
          >
        }
      }
    </div>
    <div class="chart" #host [style.height.px]="height()"></div>
  `,
  styles: `
    :host {
      display: block;
      position: relative;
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
    .legend .pct {
      margin-left: 6px;
    }
    .legend .up {
      color: var(--price-up);
    }
    .legend .down {
      color: var(--price-down);
    }
    .ma i {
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
export class PriceChart implements OnDestroy {
  readonly bars = input.required<DailyBar[]>();
  readonly periods = input<number[]>([5, 20, 60]);
  readonly height = input(360);
  /** 成交量欄位：個股看成交股數（張），指數看成交金額 */
  readonly volumeField = input<'volume' | 'value'>('volume');
  readonly digits = input(2);
  /** 預設顯示最近幾根 K 棒（可以拖曳、縮放看更早） */
  readonly visibleBars = input(130);
  /** 可見範圍改變（拖曳、縮放）：副圖用來對齊 */
  readonly rangeChange = output<LogicalRange | null>();
  /** 滑鼠指到第幾根（null = 沒指向）：副圖用來顯示同一天的值 */
  readonly hoverChange = output<number | null>();

  private readonly host = viewChild.required<ElementRef<HTMLDivElement>>('host');
  private chart: IChartApi | null = null;
  private candles: ISeriesApi<'Candlestick'> | null = null;
  private volume: ISeriesApi<'Histogram'> | null = null;
  private maSeries: ISeriesApi<'Line'>[] = [];
  private readonly hoverIndex = signal<number | null>(null);

  private readonly maValues = computed(() => {
    const closes = this.bars().map((b) => b.close);
    return this.periods().map((p, i) => ({
      period: p,
      color: MA_COLORS[i % MA_COLORS.length],
      values: sma(closes, p),
    }));
  });

  protected readonly shown = computed(() => {
    const bars = this.bars();
    if (!bars.length) return null;
    const i = this.hoverIndex() ?? bars.length - 1;
    const bar = bars[i];
    const prev = i > 0 ? bars[i - 1].close : null;
    const pct = prev ? ((bar.close - prev) / prev) * 100 : 0;
    return {
      bar,
      pct,
      mas: this.maValues().map((m) => ({ period: m.period, color: m.color, value: m.values[i] })),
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
      this.bars();
      this.maValues();
      this.visibleBars();
      if (this.chart) this.render();
    });
  }

  ngOnDestroy(): void {
    this.chart?.remove();
    this.chart = null;
  }

  protected fmt(v: number): string {
    return v.toLocaleString('zh-TW', {
      minimumFractionDigits: this.digits(),
      maximumFractionDigits: this.digits(),
    });
  }

  private create(): void {
    const { up, down } = priceColors();
    const chart = createChart(this.host().nativeElement, baseChartOptions(this.height()));
    this.candles = chart.addCandlestickSeries({
      upColor: up,
      downColor: down,
      borderUpColor: up,
      borderDownColor: down,
      wickUpColor: up,
      wickDownColor: down,
      priceLineVisible: false,
    });
    this.candles.priceScale().applyOptions({ scaleMargins: { top: 0.06, bottom: 0.24 } });
    this.volume = chart.addHistogramSeries({
      priceScaleId: 'volume',
      priceFormat: { type: 'volume' },
      lastValueVisible: false,
      priceLineVisible: false,
    });
    chart
      .priceScale('volume')
      .applyOptions({ scaleMargins: { top: 0.8, bottom: 0 }, visible: false });
    this.maSeries = this.periods().map((_, i) =>
      chart.addLineSeries({
        color: MA_COLORS[i % MA_COLORS.length],
        lineWidth: 2,
        lineStyle: LineStyle.Solid,
        priceLineVisible: false,
        lastValueVisible: false,
        crosshairMarkerVisible: false,
      }),
    );
    chart.subscribeCrosshairMove((p: MouseEventParams) => {
      const idx = p.time ? this.bars().findIndex((b) => b.date === (p.time as string)) : -1;
      this.hoverIndex.set(idx >= 0 ? idx : null);
      this.hoverChange.emit(idx >= 0 ? idx : null);
    });
    chart.timeScale().subscribeVisibleLogicalRangeChange((r) => this.rangeChange.emit(r));
    this.chart = chart;
  }

  private render(): void {
    if (!this.chart || !this.candles || !this.volume) return;
    const { up, down } = priceColors();
    const bars = this.bars();
    this.candles.setData(
      bars.map((b) => ({
        time: b.date as Time,
        open: b.open,
        high: b.high,
        low: b.low,
        close: b.close,
      })),
    );
    const field = this.volumeField();
    this.volume.setData(
      bars.map((b, i) => ({
        time: b.date as Time,
        value: (field === 'value' ? b.value : b.volume) ?? 0,
        color: `${b.close >= (i > 0 ? bars[i - 1].close : b.open) ? up : down}66`,
      })),
    );
    this.maValues().forEach((m, i) => {
      this.maSeries[i]?.setData(
        bars.flatMap((b, j) =>
          m.values[j] === null ? [] : [{ time: b.date as Time, value: m.values[j]! }],
        ),
      );
    });
    // 預設顯示最近 visibleBars 根，可以拖曳、縮放看更早
    const n = this.visibleBars();
    if (bars.length > n) {
      this.chart.timeScale().setVisibleLogicalRange({ from: bars.length - n, to: bars.length - 1 });
    } else {
      this.chart.timeScale().fitContent();
    }
  }
}
