import { AnalystCall } from './analyst.model';

/**
 * 「下次開盤要做什麼」：把一份報告的判斷整理成照做就好的清單。
 * 只用報告存下來的欄位（動作、價格、股數、分批計畫、分批賣出、寫報告時的均價），不另外算判斷。
 */
export type StepTone = 'sell' | 'buy' | 'hold';

export interface NextOpenStep {
  stockId: string;
  name: string | null;
  tone: StepTone;
  /** 每行一個動作 */
  lines: string[];
}

export interface NextOpenList {
  steps: NextOpenStep[];
  /** 觀察／避開：不用動作，只列名字 */
  watching: string[];
}

const TONE_ORDER: Record<StepTone, number> = { sell: 0, buy: 1, hold: 2 };

function money(v: number): string {
  return v.toLocaleString('zh-TW', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
}

function shares(n: number): string {
  return n.toLocaleString('zh-TW');
}

/** 「比均價 +3.7%」；沒有均價就空字串 */
export function vsAvg(price: number | null | undefined, avg: number | null | undefined): string {
  if (price == null || avg == null || avg <= 0) return '';
  const pct = ((price - avg) / avg) * 100;
  const sign = pct > 0 ? '+' : pct < 0 ? '−' : '';
  return `比均價 ${sign}${Math.abs(pct).toFixed(1)}%`;
}

function withAvg(text: string, price: number | null | undefined, avg: number | null | undefined): string {
  const v = vsAvg(price, avg);
  return v ? `${text}（${v}）` : text;
}

function buyLines(c: AnalystCall): string[] {
  const plan = c.plan;
  if (plan && plan.tranches.length) {
    const n = plan.tranches.length;
    const i = plan.tranches.findIndex((t) => !t.done);
    if (i < 0) return ['分批計畫都買完了，不用動'];
    const t = plan.tranches[i];
    const which = n > 1 ? `第 ${i + 1}/${n} 批` : '';
    const lines = [
      t.price !== null
        ? `掛限價買 ${shares(t.shares)} 股 @ ${money(t.price)}${which ? `（${which}）` : ''}`
        : `${which ? which + '：' : ''}等條件成立再買 ${shares(t.shares)} 股（${t.condition ?? '見理由'}）`,
    ];
    if (plan.stopPrice) {
      lines.push(
        c.role === 'CORE'
          ? `收盤跌破 ${money(plan.stopPrice)} → 暫停加碼，已買的照規則不賣`
          : `收盤跌破 ${money(plan.stopPrice)} → 整筆停損、不再買`,
      );
    }
    return lines;
  }
  if (c.entryPrice !== null && c.shares !== null) {
    return [`掛限價買 ${shares(c.shares)} 股 @ ${money(c.entryPrice)}`];
  }
  return ['見理由'];
}

function sellLines(c: AnalystCall, verb: string): string[] {
  const n = c.shares ?? (c.action === 'SELL' ? (c.heldShares ?? null) : null);
  const qty = n !== null ? ` ${shares(n)} 股` : c.action === 'SELL' ? '全部' : '';
  if (c.entryPrice !== null) {
    return [withAvg(`掛限價${verb}${qty} @ ${money(c.entryPrice)}`, c.entryPrice, c.avgCost)];
  }
  const v = vsAvg(c.baseClose, c.avgCost);
  return [`開盤附近${verb}${qty}` + (v ? `（以收盤 ${money(c.baseClose)} 估，${v}）` : '')];
}

function holdLines(c: AnalystCall): string[] {
  const lines: string[] = [];
  const e = c.exit;
  if (e && e.targetPrice !== null && e.targetShares !== null) {
    const below = c.avgCost != null && e.targetPrice < c.avgCost;
    lines.push(
      withAvg(
        `可預掛限價賣 ${shares(e.targetShares)} 股 @ ${money(e.targetPrice)}（${below ? '反彈減碼' : '停利'}）`,
        e.targetPrice,
        c.avgCost,
      ),
    );
  }
  if (c.stopPrice !== null) {
    lines.push(
      c.role === 'CORE'
        ? `收盤跌破 ${money(c.stopPrice)} → 暫停加碼，已買的照規則不賣`
        : withAvg(`收盤跌破 ${money(c.stopPrice)} → 隔天開盤全部賣出`, c.stopPrice, c.avgCost),
    );
  }
  return lines.length ? lines : ['不用動'];
}

export function nextOpenSteps(calls: AnalystCall[]): NextOpenList {
  const steps: NextOpenStep[] = [];
  const watching: string[] = [];
  for (const c of calls) {
    if (!c.active) continue;
    const name = c.name ?? null;
    switch (c.action) {
      case 'BUY':
      case 'ADD':
        steps.push({ stockId: c.stockId, name, tone: 'buy', lines: buyLines(c) });
        break;
      case 'SELL':
        steps.push({ stockId: c.stockId, name, tone: 'sell', lines: sellLines(c, '賣出') });
        break;
      case 'REDUCE':
        steps.push({
          stockId: c.stockId,
          name,
          tone: 'sell',
          lines: [...sellLines(c, '減碼賣'), ...holdLines(c).filter((l) => l !== '不用動')],
        });
        break;
      case 'HOLD':
        steps.push({ stockId: c.stockId, name, tone: 'hold', lines: holdLines(c) });
        break;
      default:
        watching.push(`${c.stockId}${name ? ' ' + name : ''}`);
    }
  }
  steps.sort((a, b) => TONE_ORDER[a.tone] - TONE_ORDER[b.tone]);
  return { steps, watching };
}
