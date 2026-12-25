import { StockEntry, searchStocks, toEntries } from './stock-directory';

const list: StockEntry[] = toEntries([
  { stock_id: '2330', stock_name: '台積電', type: 'twse', industry_category: '半導體業' },
  { stock_id: '2330', stock_name: '台積電', type: 'twse', industry_category: '電子工業' },
  { stock_id: '2303', stock_name: '聯電', type: 'twse', industry_category: '半導體業' },
  { stock_id: '2454', stock_name: '聯發科', type: 'twse', industry_category: '半導體業' },
  { stock_id: '6488', stock_name: '環球晶', type: 'tpex', industry_category: '半導體業' },
  { stock_id: '0050', stock_name: '元大台灣50', type: 'twse', industry_category: 'ETF' },
  { stock_id: '00878', stock_name: '國泰永續高股息', type: 'twse', industry_category: 'ETF' },
  { stock_id: '23301', stock_name: '台積電權證', type: 'twse', industry_category: '' },
  { stock_id: 'bad', stock_name: '不合法', type: 'twse', industry_category: '' },
]);

const ids = (q: string) => searchStocks(list, q).map((e) => e.id);

describe('stock search', () => {
  it('merges industries and drops invalid ids', () => {
    expect(list.find((e) => e.id === '2330')?.industry).toBe('半導體業、電子工業');
    expect(list.some((e) => e.id === 'BAD')).toBe(false);
  });

  it('finds by code first, then by name', () => {
    expect(ids('2330')).toEqual(['2330', '23301']);
    expect(ids('23')).toEqual(['2303', '2330', '23301']);
    expect(ids('台積')).toEqual(['2330', '23301']);
    expect(ids('聯')).toEqual(['2303', '2454']);
  });

  it('matches characters in order, full-width input and industries', () => {
    expect(ids('台電')).toContain('2330');
    expect(ids('２３３０')[0]).toBe('2330');
    expect(ids('高股息')).toEqual(['00878']);
    expect(ids('ETF')).toEqual(['0050', '00878']);
    expect(ids('  ')).toEqual([]);
  });
});
