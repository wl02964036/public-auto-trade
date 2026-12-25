/** 顯示用的數字格式（台股習慣：金額用「億」、股數用「張」= 1000 股） */

const n2 = (v: number, digits = 2) =>
  v.toLocaleString('zh-TW', { minimumFractionDigits: digits, maximumFractionDigits: digits });

/** 元 → 億（例：12,345,678,900 → 123.46 億） */
export function yi(value: number | null | undefined, digits = 2): string {
  return value === null || value === undefined ? '—' : `${n2(value / 1e8, digits)} 億`;
}

/** 有正負號的億 */
export function signedYi(value: number | null | undefined, digits = 2): string {
  if (value === null || value === undefined) return '—';
  return `${value > 0 ? '+' : ''}${n2(value / 1e8, digits)} 億`;
}

/** 元 → 億，只有數字（表格欄位標題已寫單位，手機比較放得下） */
export function yiNum(value: number | null | undefined, digits = 2): string {
  return value === null || value === undefined ? '—' : n2(value / 1e8, digits);
}

/** 有正負號、只有數字的億 */
export function signedYiNum(value: number | null | undefined, digits = 2): string {
  if (value === null || value === undefined) return '—';
  return `${value > 0 ? '+' : ''}${n2(value / 1e8, digits)}`;
}

/** 股 → 張 */
export function lots(shares: number | null | undefined): string {
  return shares === null || shares === undefined
    ? '—'
    : Math.round(shares / 1000).toLocaleString('zh-TW');
}

/** 有正負號的張數（股 → 張） */
export function signedLots(shares: number | null | undefined): string {
  if (shares === null || shares === undefined) return '—';
  const v = Math.round(shares / 1000);
  return `${v > 0 ? '+' : ''}${v.toLocaleString('zh-TW')}`;
}

/** 已經是張的數字加正負號 */
export function signed(v: number | null | undefined, digits = 0): string {
  if (v === null || v === undefined) return '—';
  return `${v > 0 ? '+' : ''}${n2(v, digits)}`;
}

export function price(v: number | null | undefined, digits = 2): string {
  return v === null || v === undefined ? '—' : n2(v, digits);
}

export function pct(v: number | null | undefined, digits = 2): string {
  if (v === null || v === undefined || !Number.isFinite(v)) return '—';
  return `${v > 0 ? '+' : ''}${v.toFixed(digits)}%`;
}

/** 漲跌顏色 class：up（紅）/ down（綠）/ 空字串 */
export function trend(v: number | null | undefined): string {
  if (!v) return '';
  return v > 0 ? 'up' : 'down';
}
