import { RichToken, buildPattern, tokenize } from './rich-text';
import { StockEntry } from '../../core/market/stock-directory';

const list: StockEntry[] = [
  { id: '2330', name: '台積電', market: 'twse', industry: null },
  { id: '6488', name: '環球晶', market: 'tpex', industry: null },
  { id: '1216', name: '統一', market: 'twse', industry: null },
];

function run(text: string, known: string[] = []): RichToken[] {
  const byId = new Map(list.map((s) => [s.id, s]));
  const byName = new Map(
    list.filter((s) => s.name.length >= 3 || known.includes(s.id)).map((s) => [s.name, s]),
  );
  return tokenize(text, buildPattern([...byName.keys()]), byId, byName, new Set(known));
}

describe('tokenize', () => {
  it('marks stocks, numbers, signed percents and keywords', () => {
    const t = run('2330 台積電今天 +2.3%，外資買超，跌破 2400 元就停損；環球晶 -1.5%');
    expect(t).toEqual([
      { k: 'stock', v: '2330 台積電', id: '2330' },
      { k: 'text', v: '今天 ' },
      { k: 'up', v: '+2.3%' },
      { k: 'text', v: '，' },
      { k: 'key', v: '外資' },
      { k: 'buy', v: '買超' },
      { k: 'text', v: '，' },
      { k: 'sell', v: '跌破' },
      { k: 'text', v: ' ' },
      { k: 'num', v: '2400 元' },
      { k: 'text', v: '就' },
      { k: 'sell', v: '停損' },
      { k: 'text', v: '；' },
      { k: 'stock', v: '環球晶', id: '6488' },
      { k: 'text', v: ' ' },
      { k: 'down', v: '-1.5%' },
    ]);
  });

  it('keeps the original text when joined', () => {
    const text = '結論：\n6488 可以續抱，目標 239～245（約 8%），風險是 176 支撐。';
    expect(
      run(text)
        .map((x) => x.v)
        .join(''),
    ).toBe(text);
  });

  it('treats bare codes as numbers unless they are known, and skips two-letter names', () => {
    expect(run('6488 在 2330 附近').filter((x) => x.k === 'stock')).toEqual([]);
    expect(run('6488 續抱', ['6488'])[0]).toEqual({ k: 'stock', v: '6488', id: '6488' });
    expect(run('統一套用').some((x) => x.k === 'stock')).toBe(false);
    expect(run('統一套用', ['1216'])[0]).toEqual({ k: 'stock', v: '統一', id: '1216' });
  });

  it('bolds a leading label', () => {
    expect(run('風險：外資連賣')[0]).toEqual({ k: 'label', v: '風險：' });
    expect(run('第一段\n理由：營收成長')[1]).toEqual({ k: 'label', v: '理由：' });
  });
});
