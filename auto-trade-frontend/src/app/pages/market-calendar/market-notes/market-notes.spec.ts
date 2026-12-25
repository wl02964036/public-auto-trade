import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';

import { MarketNote } from '../../../core/events/market-note.model';
import { MarketNotes } from './market-notes';

const pending: MarketNote = {
  id: 2,
  query: '國安基金進場',
  eventDate: '2026-11-06',
  title: '國安基金宣布第 10 次進場護盤',
  detail: '授權視情況動用資金',
  validUntil: '2099-12-31',
  sources: [{ title: '中央社', url: 'https://www.cna.com.tw/a' }],
  status: 'PENDING',
  aiComment: null,
  createdAt: '2026-11-07T00:00:00Z',
  confirmedAt: null,
};

function setup() {
  TestBed.configureTestingModule({
    imports: [MarketNotes],
    providers: [provideHttpClient(), provideHttpClientTesting()],
  });
  const fixture = TestBed.createComponent(MarketNotes);
  const http = TestBed.inject(HttpTestingController);
  fixture.detectChanges();
  return { fixture, http, el: fixture.nativeElement as HTMLElement };
}

function clickButton(el: HTMLElement, text: string): void {
  Array.from(el.querySelectorAll<HTMLButtonElement>('button'))
    .find((b) => b.textContent?.trim() === text)!
    .click();
}

describe('MarketNotes', () => {
  it('shows AI findings as pending until confirmed', () => {
    const { fixture, http, el } = setup();
    http.expectOne('/api/admin/market-notes').flush([
      pending,
      { ...pending, id: 3, status: 'FAILED', query: '不存在的事', title: null, eventDate: null, sources: [], aiComment: '最近沒有這件事' },
    ]);
    fixture.detectChanges();
    // 頁面上只有摘要：1 件待確認；細項在彈窗
    expect(el.textContent).toContain('1 件待確認');
    expect(el.querySelector('.modal')).toBeNull();
    clickButton(el, '管理');
    fixture.detectChanges();
    expect(el.querySelector('.modal')).not.toBeNull();
    expect(el.textContent).toContain('待確認');
    expect(el.textContent).toContain('國安基金宣布第 10 次進場護盤');
    expect(el.textContent).toContain('中央社');
    expect(el.textContent).toContain('查不到');
    expect(el.textContent).toContain('最近沒有這件事');

    const confirm = Array.from(el.querySelectorAll<HTMLButtonElement>('button')).find(
      (b) => b.textContent?.trim() === '確認',
    )!;
    confirm.click();
    const req = http.expectOne('/api/admin/market-notes/2?confirm=true');
    expect(req.request.method).toBe('PUT');
    expect(req.request.body.title).toBe('國安基金宣布第 10 次進場護盤');
    req.flush({ ...pending, status: 'ACTIVE' });
    fixture.detectChanges();
    expect(el.textContent).toContain('AI 參考中');
    // 生效後細項收起來，按「看細項」才展開；摘要列顯示標題
    expect(el.querySelector('.modal')!.textContent).not.toContain('授權視情況動用資金');
    clickButton(el, '看細項');
    fixture.detectChanges();
    expect(el.querySelector('.modal')!.textContent).toContain('授權視情況動用資金');
    clickButton(el, '✕');
    fixture.detectChanges();
    expect(el.querySelector('.modal')).toBeNull();
    expect(el.querySelector('.bar-list')!.textContent).toContain('國安基金宣布第 10 次進場護盤');
    http.verify();
  });

  it('asks the AI to research a one-line event', async () => {
    const { fixture, http, el } = setup();
    http.expectOne('/api/admin/market-notes').flush([]);
    fixture.detectChanges();
    clickButton(el, '新增');
    fixture.detectChanges();
    await fixture.whenStable();
    const input = el.querySelector<HTMLInputElement>('.ask input')!;
    input.value = '國安基金進場';
    input.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    el.querySelector<HTMLFormElement>('.ask')!.dispatchEvent(new Event('submit'));
    const req = http.expectOne('/api/admin/market-notes/research');
    expect(req.request.body).toEqual({ query: '國安基金進場' });
    req.flush({ ...pending, id: 5, status: 'RESEARCHING', title: null, eventDate: null, sources: [] });
    fixture.detectChanges();
    expect(el.textContent).toContain('AI 查詢中');
    expect(el.textContent).toContain('「國安基金進場」');
  });
});
