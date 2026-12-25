import { groupByWeek } from './analyst-reports';

describe('groupByWeek', () => {
  it('groups reports by Monday-based weeks with this/last week labels', () => {
    const now = new Date('2026-10-17T02:00:00Z'); // 台北 10/17（六）
    const g = groupByWeek(
      [{ dataDate: '2026-10-16' }, { dataDate: '2026-10-12' }, { dataDate: '2026-10-09' }, { dataDate: '2026-09-30' }],
      now,
    );
    expect(g.map((x) => x.label)).toEqual(['這週（10/12～10/16）', '上週（10/5～10/9）', '9/28～10/2']);
    expect(g[0].reports.length).toBe(2);
  });

  it('puts a premarket report written on Friday night under the Monday it is for', () => {
    const now = new Date('2026-10-19T00:00:00Z'); // 台北 10/19（一）08:00
    const g = groupByWeek(
      [{ dataDate: '2026-10-16', forDate: '2026-10-19' }, { dataDate: '2026-10-16', forDate: null }],
      now,
    );
    expect(g.map((x) => [x.label, x.reports.length])).toEqual([
      ['這週（10/19～10/23）', 1],
      ['上週（10/12～10/16）', 1],
    ]);
  });
});
