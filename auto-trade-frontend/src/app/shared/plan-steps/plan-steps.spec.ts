import { TestBed } from '@angular/core/testing';

import { PlanSteps } from './plan-steps';

describe('PlanSteps', () => {
  it('shows tranches, progress and the cash still reserved', () => {
    TestBed.configureTestingModule({ imports: [PlanSteps] });
    const fixture = TestBed.createComponent(PlanSteps);
    fixture.componentRef.setInput('plan', {
      stockId: '2330',
      totalShares: 21,
      stopPrice: 2340,
      since: '2026-10-16',
      tranches: [
        { shares: 7, price: 2400, condition: null, done: true },
        { shares: 7, price: 2360, condition: '回到週均線', done: false },
        { shares: 7, price: null, condition: '站回日均線', done: false },
      ],
    });
    fixture.componentRef.setInput('fallbackPrice', 2450);
    fixture.detectChanges();
    const text = (fixture.nativeElement as HTMLElement).textContent ?? '';
    expect(text).toContain('共 21 股');
    expect(text).toContain('已買 1/3 批');
    // 7 × 2360 + 7 × 2450（沒有價格用收盤估）= 33,670
    expect(text).toContain('預留約 33,670 元');
    expect(text).toContain('站回日均線');
    expect(text).toContain('停損 2,340.00');
  });
});
