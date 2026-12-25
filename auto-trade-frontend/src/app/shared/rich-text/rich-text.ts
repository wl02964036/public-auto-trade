import { Component, computed, inject, input } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';

import { StockEntry, StockDirectoryService } from '../../core/market/stock-directory';

/** 一段文字切成的小塊：k 決定顏色，stock 會變成連結 */
export interface RichToken {
  k: 'text' | 'stock' | 'num' | 'up' | 'down' | 'buy' | 'sell' | 'key' | 'warn' | 'label';
  v: string;
  id?: string;
}

const BUY = '買進|加碼|站上|突破|買超|轉強';
const SELL = '賣出|減碼|停損|跌破|賣超|轉弱';
const KEY = '停利|目標價|目標區|支撐|壓力|季線|月線|年線|外資|投信|自營商|融資|融券|月營收|營收|EPS|本益比|殖利率|除權息|除息';
const WARN = '風險|注意|警訊|小心|不建議';
const UNIT = '%|元|股|張|億|萬|點|倍|檔|天|個交易日|個百分點';

function escape(s: string): string {
  return s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
}

/** 建立比對用的正規表示式（股票名稱由長到短，避免「台積」吃掉「台積電」） */
export function buildPattern(names: string[]): RegExp {
  const parts = [
    // 行首的「小標：」
    `(?<label>(?:^|(?<=\\n))[\\u4e00-\\u9fffA-Za-z（）()／/ ]{1,10}：)`,
    `(?<code>(?<![\\dA-Za-z.,])\\d{4}[A-Z]?(?![\\d.,]))`,
    `(?<spct>(?<![\\d])[+＋\\-−](?:\\d+(?:\\.\\d+)?)\\s?%)`,
    `(?<num>\\d[\\d,]*(?:\\.\\d+)?(?:\\s?(?:${UNIT}))?)`,
    `(?<buy>${BUY})`,
    `(?<sell>${SELL})`,
    `(?<key>${KEY})`,
    `(?<warn>${WARN})`,
  ];
  const sorted = names.filter((n) => n.length >= 2).sort((a, b) => b.length - a.length);
  if (sorted.length) parts.push(`(?<name>${sorted.map(escape).join('|')})`);
  return new RegExp(parts.join('|'), 'g');
}

/**
 * 把一段文字切成要上色的小塊。
 * - 股票：「代號 名稱」、單獨的名稱、或在 known 裡的代號（避免把 2400 這種價格當成股票）→ 連到個股
 * - 數字：帶正負號的 % 用漲紅跌綠，其他數字加粗
 * - 關鍵字：買進類（紅）、賣出類（綠）、指標類（藍）、風險類（橘）；行首「xx：」當小標
 */
export function tokenize(
  text: string,
  pattern: RegExp,
  byId: Map<string, StockEntry>,
  byName: Map<string, StockEntry>,
  known: Set<string>,
): RichToken[] {
  const out: RichToken[] = [];
  let last = 0;
  const push = (t: RichToken) => {
    const prev = out[out.length - 1];
    if (t.k === 'text' && prev?.k === 'text') prev.v += t.v;
    else out.push(t);
  };
  pattern.lastIndex = 0;
  let m: RegExpExecArray | null;
  while ((m = pattern.exec(text))) {
    if (!m[0]) {
      pattern.lastIndex++;
      continue;
    }
    if (m.index > last) push({ k: 'text', v: text.slice(last, m.index) });
    const g = m.groups ?? {};
    let token: RichToken;
    if (g['code']) {
      const code = g['code'];
      const entry = byId.get(code);
      const rest = text.slice(pattern.lastIndex);
      const named = entry ? new RegExp(`^\\s?${escape(entry.name)}`).exec(rest) : null;
      if (entry && named) {
        token = { k: 'stock', v: code + named[0], id: code };
        pattern.lastIndex += named[0].length;
      } else if (known.has(code)) {
        token = { k: 'stock', v: code, id: code };
      } else {
        const unit = new RegExp(`^\\s?(?:${UNIT})`).exec(rest);
        token = { k: 'num', v: code + (unit?.[0] ?? '') };
        pattern.lastIndex += unit?.[0].length ?? 0;
      }
    } else if (g['name']) {
      token = { k: 'stock', v: g['name'], id: byName.get(g['name'])?.id };
    } else if (g['spct']) {
      token = { k: /^[+＋]/.test(g['spct']) ? 'up' : 'down', v: g['spct'] };
    } else if (g['label']) {
      token = { k: 'label', v: g['label'] };
    } else {
      const k = (['num', 'buy', 'sell', 'key', 'warn'] as const).find((x) => g[x]) ?? 'num';
      token = { k, v: m[0] };
    }
    push(token);
    last = pattern.lastIndex;
  }
  if (last < text.length) push({ k: 'text', v: text.slice(last) });
  return out;
}

interface DirectoryIndex {
  byId: Map<string, StockEntry>;
  byName: Map<string, StockEntry>;
  pattern: RegExp;
}

/** 同一份股票清單＋同一組 known 只建一次（一份報告有幾十段文字） */
const indexCache = new WeakMap<StockEntry[], Map<string, DirectoryIndex>>();

/**
 * 名稱比對：3 個字以上的名稱都算；2 個字的（統一、中華、大同…常是一般用詞）只有在 known 裡才算。
 */
function indexOf(list: StockEntry[], known: Set<string>): DirectoryIndex {
  const key = [...known].sort().join(',');
  let byKnown = indexCache.get(list);
  if (!byKnown) {
    byKnown = new Map();
    indexCache.set(list, byKnown);
  }
  const hit = byKnown.get(key);
  if (hit) return hit;
  const byId = new Map(list.map((s) => [s.id, s]));
  const byName = new Map<string, StockEntry>();
  for (const s of list) {
    if ((s.name.length >= 3 || known.has(s.id)) && !byName.has(s.name)) byName.set(s.name, s);
  }
  const index = { byId, byName, pattern: buildPattern([...byName.keys()]) };
  byKnown.set(key, index);
  return index;
}

/**
 * 長文字上色（研究報告、AI 對話）：股票、數字、漲跌、關鍵字用不同顏色，股票可以點進個股頁。
 * 只切成 span，不用 innerHTML，AI 寫的內容不會被當成 HTML。
 */
@Component({
  selector: 'app-rich-text',
  imports: [RouterLink],
  template: `@for (t of tokens(); track $index) {@switch (t.k) {@case ('text') {<ng-container>{{ t.v }}</ng-container>}@case ('stock') {@if (t.id) {<a class="hl-stock" routerLink="/market/stock/overview" [queryParams]="{ stock: t.id }">{{ t.v }}</a>} @else {<span class="hl-stock">{{ t.v }}</span>}}@default {<span [class]="'hl-' + t.k">{{ t.v }}</span>}}}`,
  styles: `
    :host {
      display: inline;
    }
    .hl-stock {
      color: var(--accent);
      font-weight: 600;
      text-decoration: none;
    }
    a.hl-stock:hover {
      text-decoration: underline;
    }
    .hl-num {
      color: #ffffff;
      font-weight: 600;
      font-variant-numeric: tabular-nums;
    }
    .hl-up,
    .hl-buy {
      color: var(--price-up);
      font-weight: 600;
    }
    .hl-down,
    .hl-sell {
      color: var(--price-down);
      font-weight: 600;
    }
    .hl-key {
      color: #8ab4ff;
    }
    .hl-warn {
      color: #f2994a;
      font-weight: 600;
    }
    .hl-label {
      color: var(--text);
      font-weight: 700;
    }
  `,
})
export class RichText {
  readonly text = input<string | null | undefined>('');
  /** 這段文字前後文裡出現的股票代號（持股、報告裡的股票），單獨出現的代號才會當成股票 */
  readonly known = input<readonly string[]>([]);

  private readonly directory = toSignal(inject(StockDirectoryService).list(), {
    initialValue: [] as StockEntry[],
  });

  protected readonly tokens = computed(() => {
    const text = this.text() ?? '';
    if (!text) return [];
    const known = new Set(this.known());
    const { byId, byName, pattern } = indexOf(this.directory(), known);
    return tokenize(text, pattern, byId, byName, known);
  });
}
