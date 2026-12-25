import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { ChatDraftService } from '../../core/analyst/chat-draft.service';
import { ChatDock, clampWin, resized } from './chat-dock';

function pointer(el: Element, type: string, x: number, y: number): void {
  el.dispatchEvent(new PointerEvent(type, { clientX: x, clientY: y, button: 0, bubbles: true, pointerId: 1 }));
}

describe('ChatDock', () => {
  beforeEach(() => {
    localStorage.clear();
    sessionStorage.clear();
    TestBed.configureTestingModule({
      imports: [ChatDock],
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    });
  });

  it('opens on a tap, keeps the draft and closes', async () => {
    TestBed.inject(ChatDraftService).set('2330 第二批要等多久？');
    const fixture = TestBed.createComponent(ChatDock);
    fixture.detectChanges();
    const el = fixture.nativeElement as HTMLElement;
    const fab = el.querySelector('.fab')!;
    pointer(fab, 'pointerdown', 100, 100);
    pointer(fab, 'pointerup', 101, 101);
    fixture.detectChanges();
    TestBed.inject(HttpTestingController).expectOne('/api/admin/analyst/chat').flush([]);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    expect(el.querySelector('.panel')).toBeTruthy();
    expect(el.querySelector<HTMLTextAreaElement>('.panel textarea')!.value).toBe('2330 第二批要等多久？');
    el.querySelector<HTMLButtonElement>('.close')!.click();
    fixture.detectChanges();
    expect(el.querySelector('.panel')).toBeNull();
  });

  it('drags without opening and remembers where it was put', () => {
    const fixture = TestBed.createComponent(ChatDock);
    fixture.detectChanges();
    const el = fixture.nativeElement as HTMLElement;
    const fab = el.querySelector<HTMLElement>('.fab')!;
    const before = parseInt(fab.style.right, 10);
    pointer(fab, 'pointerdown', 300, 300);
    pointer(fab, 'pointermove', 250, 280);
    pointer(fab, 'pointerup', 250, 280);
    fixture.detectChanges();
    expect(el.querySelector('.panel')).toBeNull();
    expect(parseInt(fab.style.right, 10)).toBe(before + 50);
    expect(JSON.parse(localStorage.getItem('auto-trade.chat-dock-pos')!).right).toBe(before + 50);
  });

  it('resizes from an edge keeping the opposite edge, and never below the minimum', () => {
    const w = { left: 500, top: 100, width: 420, height: 620 };
    expect(resized(w, 'w', -100, 0)).toEqual({ left: 400, top: 100, width: 520, height: 620 });
    expect(resized(w, 'se', 50, -1000).height).toBe(360);
    expect(clampWin({ left: -50, top: 2000, width: 5000, height: 300 }, 1280, 800)).toEqual({
      left: 12,
      top: 428,
      width: 1256,
      height: 360,
    });
  });

  it('moves the icon together with the window, and double-click zooms then restores', () => {
    const fixture = TestBed.createComponent(ChatDock);
    fixture.detectChanges();
    const el = fixture.nativeElement as HTMLElement;
    const fab = el.querySelector<HTMLElement>('.fab')!;
    pointer(fab, 'pointerdown', 100, 100);
    pointer(fab, 'pointerup', 100, 100);
    fixture.detectChanges();
    TestBed.inject(HttpTestingController).expectOne('/api/admin/analyst/chat').flush([]);
    fixture.detectChanges();
    const panel = el.querySelector<HTMLElement>('.panel')!;
    const header = panel.querySelector<HTMLElement>('header')!;
    const left = parseInt(panel.style.left, 10);
    const fabRight = parseInt(fab.style.right, 10);

    // 拖標題往左 100：視窗與圖標一起移動
    pointer(header, 'pointerdown', 500, 100);
    pointer(header, 'pointermove', 400, 100);
    pointer(header, 'pointerup', 400, 100);
    fixture.detectChanges();
    expect(parseInt(panel.style.left, 10)).toBe(left - 100);
    expect(parseInt(fab.style.right, 10)).toBe(fabRight + 100);

    // 連點兩下（中間有按下放開，但沒有移動）：放大，再連點兩下：還原
    const width = parseInt(panel.style.width, 10);
    const dbl = () => {
      pointer(header, 'pointerdown', 400, 100);
      pointer(header, 'pointerup', 400, 100);
      header.dispatchEvent(new MouseEvent('dblclick', { bubbles: true }));
      fixture.detectChanges();
    };
    dbl();
    expect(parseInt(panel.style.width, 10)).toBeGreaterThan(width);
    dbl();
    expect(parseInt(panel.style.width, 10)).toBe(width);
  });
});
