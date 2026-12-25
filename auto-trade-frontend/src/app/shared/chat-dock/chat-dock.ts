import { Component, ElementRef, HostListener, computed, inject, signal } from '@angular/core';

import { AnalystChat } from '../../pages/analyst-chat/analyst-chat';

const POS_KEY = 'auto-trade.chat-dock-pos';
const WIN_KEY = 'auto-trade.chat-dock-window';
const DEFAULT_W = 420;
const DEFAULT_H = 620;
const MIN_W = 320;
const MIN_H = 360;
/** 連點兩下標題放大的倍數（不超過視窗） */
const ZOOM = 1.5;
const SIZE = 56;
const MARGIN = 12;
/** 移動超過這個距離才算拖曳，不然算點一下 */
const DRAG_THRESHOLD = 6;

/** 對話視窗的位置與大小（電腦版） */
export interface Win {
  left: number;
  top: number;
  width: number;
  height: number;
}

type Handle = 'n' | 's' | 'e' | 'w' | 'ne' | 'nw' | 'se' | 'sw';

interface Pos {
  /** 距離右邊、下面的距離（px），視窗大小改變時位置比較穩 */
  right: number;
  bottom: number;
}

/**
 * AI 對話浮動圖標（管理員）：像一般 App 的客服按鈕，可以拖到任何位置（位置會記住），
 * 點一下打開對話視窗（手機是從底部滑出的面板）。打到一半的字由 ChatDraftService 保留。
 */
@Component({
  selector: 'app-chat-dock',
  imports: [AnalystChat],
  template: `
    @if (open()) {
      <div class="backdrop" (click)="open.set(false)"></div>
      <section
        class="panel"
        role="dialog"
        aria-label="AI 對話"
        [class.moving]="!!gesture"
        [style.left.px]="win().left"
        [style.top.px]="win().top"
        [style.width.px]="win().width"
        [style.height.px]="win().height"
      >
        <header
          (pointerdown)="startMove($event)"
          (pointermove)="onGesture($event)"
          (pointerup)="endGesture($event)"
          (pointercancel)="endGesture($event)"
          (dblclick)="toggleZoom($event)"
          title="拖曳移動・連點兩下放大／還原"
        >
          <b>AI 分析師</b>
          <button type="button" class="close" aria-label="關閉對話" (click)="open.set(false)">
            <svg viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true"><path d="M6 6l12 12M18 6L6 18" /></svg>
          </button>
        </header>
        <div class="body">
          <app-analyst-chat />
        </div>
        @for (h of handles; track h) {
          <span
            class="handle {{ h }}"
            aria-hidden="true"
            (pointerdown)="startResize($event, h)"
            (pointermove)="onGesture($event)"
            (pointerup)="endGesture($event)"
            (pointercancel)="endGesture($event)"
          ></span>
        }
      </section>
    }
    <button
      type="button"
      class="fab"
      [class.dragging]="dragging()"
      [class.hidden]="open()"
      [style.right.px]="pos().right"
      [style.bottom.px]="pos().bottom"
      [attr.aria-expanded]="open()"
      aria-label="AI 對話（可拖曳）"
      (pointerdown)="down($event)"
      (pointermove)="move($event)"
      (pointerup)="up($event)"
      (pointercancel)="cancel()"
      (keydown.enter)="toggle()"
      (keydown.space)="$event.preventDefault(); toggle()"
    >
      <svg viewBox="0 0 24 24" width="26" height="26" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linejoin="round" aria-hidden="true">
        <path d="M12 3l2.2 4.8L19 10l-4.8 2.2L12 17l-2.2-4.8L5 10l4.8-2.2z" />
        <path d="M18.5 15.5l.9 2 2 .9-2 .9-.9 2-.9-2-2-.9 2-.9z" />
      </svg>
    </button>
  `,
  styles: `
    .fab {
      position: fixed;
      z-index: 35;
      width: 56px;
      height: 56px;
      display: flex;
      align-items: center;
      justify-content: center;
      border: none;
      border-radius: 50%;
      background: var(--accent);
      color: var(--ink);
      box-shadow: 0 8px 24px rgba(0, 0, 0, 0.45);
      cursor: grab;
      touch-action: none;
      user-select: none;
    }
    /* 電腦版：對話視窗打開時圖標先藏起來（視窗自己可以拖、有關閉鈕） */
    @media (min-width: 768px) {
      .fab.hidden {
        display: none;
      }
    }
    .fab.dragging {
      cursor: grabbing;
      opacity: 0.9;
    }
    .fab:focus-visible {
      outline: 3px solid var(--text);
      outline-offset: 3px;
    }
    /* 電腦版是一般視窗（不擋後面的畫面）；手機版才有半透明背景 */
    .backdrop {
      display: none;
      position: fixed;
      inset: 0;
      z-index: 36;
      background: rgba(5, 8, 14, 0.45);
    }
    .panel {
      position: fixed;
      z-index: 37;
      display: flex;
      flex-direction: column;
      background: var(--ink);
      border: 1px solid var(--line);
      border-radius: var(--radius-lg);
      box-shadow: 0 16px 40px rgba(0, 0, 0, 0.5);
      overflow: hidden;
    }
    header {
      display: flex;
      align-items: center;
      justify-content: space-between;
      padding: 8px 8px 8px 16px;
      border-bottom: 1px solid var(--line);
      background: var(--panel);
      cursor: move;
      user-select: none;
      touch-action: none;
    }
    .panel.moving {
      user-select: none;
    }
    /* 調整大小：四邊與四個角 */
    .handle {
      position: absolute;
      z-index: 2;
      touch-action: none;
    }
    .handle.n,
    .handle.s {
      left: 10px;
      right: 10px;
      height: 8px;
      cursor: ns-resize;
    }
    .handle.e,
    .handle.w {
      top: 10px;
      bottom: 10px;
      width: 8px;
      cursor: ew-resize;
    }
    .handle.n { top: -4px; }
    .handle.s { bottom: -4px; }
    .handle.e { right: -4px; }
    .handle.w { left: -4px; }
    .handle.ne,
    .handle.nw,
    .handle.se,
    .handle.sw {
      width: 14px;
      height: 14px;
    }
    .handle.ne { top: -4px; right: -4px; cursor: nesw-resize; }
    .handle.sw { bottom: -4px; left: -4px; cursor: nesw-resize; }
    .handle.nw { top: -4px; left: -4px; cursor: nwse-resize; }
    .handle.se { bottom: -4px; right: -4px; cursor: nwse-resize; }
    .close {
      width: 44px;
      height: 44px;
      display: flex;
      align-items: center;
      justify-content: center;
      border: none;
      border-radius: var(--radius);
      background: transparent;
      color: var(--text-muted);
      cursor: pointer;
    }
    .body {
      flex: 1;
      overflow-y: auto;
      padding: 12px 14px;
    }
    @media (max-width: 767.98px) {
      .backdrop {
        display: block;
      }
      .panel {
        left: 0 !important;
        right: 0 !important;
        top: auto !important;
        bottom: 0 !important;
        width: 100% !important;
        height: 85vh !important;
        border-radius: 18px 18px 0 0;
      }
      header {
        cursor: default;
      }
      .handle {
        display: none;
      }
      .body {
        padding-bottom: calc(12px + env(safe-area-inset-bottom));
      }
    }
  `,
})
export class ChatDock {
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  protected readonly open = signal(false);
  protected readonly dragging = signal(false);
  /** 第一次：右下角；手機放在底部導覽列上面 */
  protected readonly pos = signal<Pos>(readPos() ?? { right: 20, bottom: isMobile() ? 88 : 24 });

  private start: { x: number; y: number; right: number; bottom: number } | null = null;

  /** 對話視窗：電腦版可以拖曳標題移動、拉四邊調整大小（會記住）；手機版固定是底部面板 */
  protected readonly win = signal<Win>(this.initialWin());
  /** 放大前的樣子（連點兩下標題還原用） */
  private zoomedFrom: Win | null = null;
  protected readonly handles: Handle[] = ['n', 's', 'e', 'w', 'ne', 'nw', 'se', 'sw'];
  protected gesture: {
    kind: 'move' | Handle;
    x: number;
    y: number;
    from: Win;
    fab: Pos;
    changed: boolean;
  } | null = null;

  /**
   * 視窗跟圖標是一組的：打開時開在圖標旁邊（上方或下方，看哪邊空間大），大小用上次調整的；
   * 打開時圖標先藏起來，拖視窗等於拖圖標，關掉後圖標出現在視窗移過去的地方。
   */
  private initialWin(): Win {
    return this.besideFab();
  }

  private besideFab(): Win {
    const p = this.pos();
    const vw = viewW();
    const vh = viewH();
    const saved = readWin();
    const width = Math.min(saved?.width ?? DEFAULT_W, vw - 2 * MARGIN);
    const height = Math.min(saved?.height ?? DEFAULT_H, vh - 2 * MARGIN);
    const right = Math.max(MARGIN, p.right);
    const above = vh - p.bottom - SIZE > vh / 2;
    const left = vw - right - width;
    const top = above ? vh - (p.bottom + SIZE + 12) - height : vh - p.bottom + 12;
    return clampWin({ left, top, width, height });
  }

  protected startMove(e: PointerEvent): void {
    if (e.button !== 0 || (e.target as HTMLElement).closest('.close')) return;
    this.begin(e, 'move');
  }

  protected startResize(e: PointerEvent, h: Handle): void {
    if (e.button !== 0) return;
    e.stopPropagation();
    this.begin(e, h);
  }

  private begin(e: PointerEvent, kind: 'move' | Handle): void {
    if (isMobile()) return;
    this.gesture = { kind, x: e.clientX, y: e.clientY, from: this.win(), fab: this.pos(), changed: false };
    (e.currentTarget as HTMLElement).setPointerCapture?.(e.pointerId);
  }

  protected onGesture(e: PointerEvent): void {
    const g = this.gesture;
    if (!g) return;
    const dx = e.clientX - g.x;
    const dy = e.clientY - g.y;
    // 連點兩下時滑鼠會有一點點移動，不算拖曳
    if (!g.changed && Math.hypot(dx, dy) < DRAG_THRESHOLD) return;
    g.changed = true;
    if (g.kind === 'move') {
      const w = moved(g.from, dx, dy);
      this.win.set(w);
      // 圖標跟著視窗走
      this.pos.set(
        this.clamp({ right: g.fab.right - (w.left - g.from.left), bottom: g.fab.bottom - (w.top - g.from.top) }),
      );
    } else {
      this.win.set(resized(g.from, g.kind, dx, dy));
    }
  }

  protected endGesture(e: PointerEvent): void {
    const g = this.gesture;
    if (!g) return;
    (e.currentTarget as HTMLElement).releasePointerCapture?.(e.pointerId);
    this.gesture = null;
    if (!g.changed) return;
    // 手動拖過或拉過大小：放大狀態取消，記住新的大小與圖標位置
    this.zoomedFrom = null;
    writeWin(this.win());
    writePos(this.pos());
  }

  /** 連點兩下標題：放大 1.5 倍（以中心為準、不超過畫面），再連點兩下還原 */
  protected toggleZoom(e: MouseEvent): void {
    if ((e.target as HTMLElement).closest('.close')) return;
    if (this.zoomedFrom) {
      this.win.set(clampWin(this.zoomedFrom));
      this.zoomedFrom = null;
    } else {
      const w = this.win();
      this.zoomedFrom = w;
      const width = Math.min(Math.round(w.width * ZOOM), viewW() - 2 * MARGIN);
      const height = Math.min(Math.round(w.height * ZOOM), viewH() - 2 * MARGIN);
      this.win.set(
        clampWin({ left: w.left - (width - w.width) / 2, top: w.top - (height - w.height) / 2, width, height }),
      );
    }
    writeWin(this.zoomedFrom ?? this.win());
  }

  protected toggle(): void {
    if (!this.open()) {
      this.zoomedFrom = null;
      this.win.set(this.besideFab());
    }
    this.open.update((v) => !v);
  }

  protected down(e: PointerEvent): void {
    if (e.button !== 0) return;
    this.start = { x: e.clientX, y: e.clientY, ...this.pos() };
    (e.currentTarget as HTMLElement).setPointerCapture?.(e.pointerId);
  }

  protected move(e: PointerEvent): void {
    if (!this.start) return;
    const dx = e.clientX - this.start.x;
    const dy = e.clientY - this.start.y;
    if (!this.dragging() && Math.hypot(dx, dy) < DRAG_THRESHOLD) return;
    this.dragging.set(true);
    this.pos.set(this.clamp({ right: this.start.right - dx, bottom: this.start.bottom - dy }));
  }

  protected up(e: PointerEvent): void {
    (e.currentTarget as HTMLElement).releasePointerCapture?.(e.pointerId);
    if (this.dragging()) {
      writePos(this.pos());
    } else if (this.start) {
      this.toggle();
    }
    this.start = null;
    this.dragging.set(false);
  }

  protected cancel(): void {
    this.start = null;
    this.dragging.set(false);
  }

  @HostListener('window:resize')
  protected onResize(): void {
    this.pos.set(this.clamp(this.pos()));
    this.win.set(clampWin(this.win()));
  }

  @HostListener('document:keydown.escape')
  protected onEscape(): void {
    if (this.open()) {
      this.open.set(false);
      this.host.nativeElement.querySelector<HTMLButtonElement>('.fab')?.focus();
    }
  }

  private clamp(p: Pos): Pos {
    const w = typeof window === 'undefined' ? 1024 : window.innerWidth;
    const h = typeof window === 'undefined' ? 768 : window.innerHeight;
    return {
      right: Math.min(Math.max(MARGIN, p.right), w - SIZE - MARGIN),
      bottom: Math.min(Math.max(MARGIN, p.bottom), h - SIZE - MARGIN),
    };
  }
}

function viewW(): number {
  return typeof window === 'undefined' ? 1024 : window.innerWidth;
}

function viewH(): number {
  return typeof window === 'undefined' ? 768 : window.innerHeight;
}

/** 不能小於最小尺寸、不能超出畫面 */
export function clampWin(w: Win, vw = viewW(), vh = viewH()): Win {
  const width = Math.min(Math.max(MIN_W, w.width), vw - 2 * MARGIN);
  const height = Math.min(Math.max(MIN_H, w.height), vh - 2 * MARGIN);
  return {
    width,
    height,
    left: Math.min(Math.max(MARGIN, w.left), vw - width - MARGIN),
    top: Math.min(Math.max(MARGIN, w.top), vh - height - MARGIN),
  };
}

export function moved(w: Win, dx: number, dy: number): Win {
  return clampWin({ ...w, left: w.left + dx, top: w.top + dy });
}

/** 拉某一邊或某個角：對邊固定不動 */
export function resized(w: Win, h: Handle, dx: number, dy: number): Win {
  let { left, top, width, height } = w;
  if (h.includes('e')) width = Math.max(MIN_W, w.width + dx);
  if (h.includes('s')) height = Math.max(MIN_H, w.height + dy);
  if (h.includes('w')) {
    width = Math.max(MIN_W, w.width - dx);
    left = w.left + (w.width - width);
  }
  if (h.includes('n')) {
    height = Math.max(MIN_H, w.height - dy);
    top = w.top + (w.height - height);
  }
  return clampWin({ left, top, width, height });
}

function readWin(): Win | null {
  try {
    const v = JSON.parse(localStorage.getItem(WIN_KEY) ?? 'null');
    return v && ['left', 'top', 'width', 'height'].every((k) => typeof v[k] === 'number') ? v : null;
  } catch {
    return null;
  }
}

function writeWin(w: Win): void {
  try {
    localStorage.setItem(WIN_KEY, JSON.stringify(w));
  } catch {
    // 不能存就算了
  }
}

function isMobile(): boolean {
  return typeof window !== 'undefined' && !!window.matchMedia?.('(max-width: 767.98px)').matches;
}

function readPos(): Pos | null {
  try {
    const v = JSON.parse(localStorage.getItem(POS_KEY) ?? 'null');
    return v && typeof v.right === 'number' && typeof v.bottom === 'number' ? v : null;
  } catch {
    return null;
  }
}

function writePos(p: Pos): void {
  try {
    localStorage.setItem(POS_KEY, JSON.stringify(p));
  } catch {
    // 不能存就算了
  }
}
