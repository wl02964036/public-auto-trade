import { describeCron, marketLabel } from './admin.model';

describe('describeCron', () => {
  it('describes the schedules we use', () => {
    expect(describeCron('0 40 21 * * MON-FRI')).toBe('週一至週五 21:40');
    expect(describeCron('0 30 7,13,22 * * *')).toBe('每天 07:30、13:30、22:30');
    expect(describeCron('0 0 6 * * MON')).toBe('每週一 06:00');
    expect(describeCron('-')).toBe('只能手動執行');
  });

  it('falls back to the raw expression', () => {
    expect(describeCron('0 */5 * * * *')).toBe('0 */5 * * * *');
  });

  it('labels markets', () => {
    expect(marketLabel('twse')).toBe('上市');
    expect(marketLabel('tpex')).toBe('上櫃');
    expect(marketLabel(null)).toBe('—');
  });
});
