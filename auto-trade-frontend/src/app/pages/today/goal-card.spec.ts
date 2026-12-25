import { monthsToGoal } from './goal-card';

describe('monthsToGoal', () => {
  it('counts months with monthly contributions and compounding', () => {
    // 0% 報酬：(1,000,000 − 200,000) ÷ 5,000 = 160 個月
    expect(monthsToGoal(200_000, 5_000, 0)).toBe(160);
    // 8% 年報酬約 7.7 年
    const m = monthsToGoal(200_000, 5_000, 8)!;
    expect(m).toBeGreaterThan(85);
    expect(m).toBeLessThan(98);
    // 多投或報酬好都會更快
    expect(monthsToGoal(200_000, 6_000, 8)!).toBeLessThan(m);
    expect(monthsToGoal(200_000, 5_000, 9)!).toBeLessThan(m);
  });

  it('handles reached and unreachable goals', () => {
    expect(monthsToGoal(1_200_000, 0, 0)).toBe(0);
    expect(monthsToGoal(100_000, 0, 0)).toBeNull();
    expect(monthsToGoal(100_000, 0, 8)).toBeGreaterThan(0);
  });
});
