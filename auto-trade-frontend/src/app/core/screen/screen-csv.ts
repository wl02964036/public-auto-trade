import { ScreenMetrics } from './screen.model';

export interface ScreenCsvRow {
  name: string | null;
  metrics: ScreenMetrics;
  methodRank: number | null;
  /** D 篩選：通過／未過／算不出來 */
  filter: 'pass' | 'fail' | 'unknown';
}

const FILTER_TEXT = { pass: '通過', fail: '未過', unknown: '' } as const;

/** 數字原樣輸出（不加千分位），沒有值留空 */
function num(v: number | null | undefined, digits = 2): string {
  return v === null || v === undefined ? '' : String(Math.round(v * 10 ** digits) / 10 ** digits);
}

/** 逗號、引號、換行要用引號包起來 */
function cell(v: string): string {
  return /[",\n]/.test(v) ? `"${v.replace(/"/g, '""')}"` : v;
}

/**
 * 選股清單匯出成 CSV（照畫面上的篩選與排序）。開頭加 BOM，Excel 打開中文才不會亂碼。
 * 漲跌、距離類欄位是 %；成交金額是億元。
 */
export function screenCsv(rows: ScreenCsvRow[], method: string): string {
  const header = [
    '熱門名次', `${method} 名次`, '代號', '名稱', '市場', '收盤', '今日%', '距季線%', '季線斜率%', '2M 漲幅%',
    '2M 超額%', '位置%', '6M 動能%', '距一年高點%', '成交金額（億）', 'D 篩選',
  ];
  const lines = rows.map((r) => {
    const m = r.metrics;
    return [
      String(m.rank), r.methodRank === null ? '' : String(r.methodRank), m.stockId, r.name ?? '',
      m.market === 'twse' ? '上市' : '上櫃', num(m.close), num(m.changePct), num(m.distQ, 1), num(m.slopeQ, 1),
      num(m.ret2m, 1), num(m.excess2m, 1), num(m.position, 0), num(m.mom6m, 1), num(m.fromHigh, 1),
      num(m.tradeValue / 1e8), FILTER_TEXT[r.filter],
    ].map(cell).join(',');
  });
  return '﻿' + [header.map(cell).join(','), ...lines].join('\r\n') + '\r\n';
}
