import { ChartOptions, ColorType, CrosshairMode, DeepPartial } from 'lightweight-charts';

/** 從 CSS 變數讀顏色，圖表跟網站主題一致 */
export function cssVar(name: string, fallback: string): string {
  if (typeof document === 'undefined') return fallback;
  const v = getComputedStyle(document.documentElement).getPropertyValue(name).trim();
  return v || fallback;
}

/** 台股慣例：漲紅、跌綠 */
export function priceColors() {
  return {
    up: cssVar('--price-up', '#f0505a'),
    down: cssVar('--price-down', '#2fbf71'),
  };
}

/**
 * 均線顏色（深色背景驗證過：亮度、彩度、色盲區分、對比都通過）。
 * 刻意避開紅、綠，因為紅綠在台股代表漲跌。
 */
export const MA_COLORS = ['#3987e5', '#c98500', '#9085e9'] as const;

export function baseChartOptions(height: number): DeepPartial<ChartOptions> {
  const muted = cssVar('--text-muted', '#8c97ab');
  const line = cssVar('--line', '#2a3650');
  return {
    autoSize: true,
    height,
    layout: {
      background: { type: ColorType.Solid, color: 'transparent' },
      textColor: muted,
      fontSize: 11,
      fontFamily: 'inherit',
      // 不在圖上放 TradingView 標誌，改在頁面下方附上授權要求的出處說明與連結
      attributionLogo: false,
    },
    grid: {
      vertLines: { visible: false },
      horzLines: { color: `${line}80` },
    },
    // 固定最小寬度：K 線與副圖的價格軸一樣寬，日期才會上下對齊
    rightPriceScale: { borderVisible: false, minimumWidth: 64 },
    timeScale: {
      borderVisible: false,
      rightOffset: 0,
      minBarSpacing: 2,
      // 不能拖到第一根之前、最後一根之後的空白處，縮小也最多剛好放下全部資料
      fixLeftEdge: true,
      fixRightEdge: true,
    },
    crosshair: { mode: CrosshairMode.Magnet },
    localization: { locale: 'zh-TW', dateFormat: 'yyyy-MM-dd' },
    handleScale: { axisPressedMouseMove: false },
  };
}

/** 測試環境（jsdom）沒有 canvas，圖表建立失敗時不讓整頁壞掉 */
export function canDrawCharts(): boolean {
  return (
    typeof window !== 'undefined' &&
    typeof window.matchMedia === 'function' &&
    typeof HTMLCanvasElement !== 'undefined' &&
    !!document.createElement('canvas').getContext
  );
}
