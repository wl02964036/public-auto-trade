import { Injectable, signal } from '@angular/core';

const KEY = 'auto-trade.chat-draft';

/**
 * AI 對話打到一半的字：切換頁面、關掉浮動視窗都保留，重新整理也還在（存在這個分頁的 sessionStorage）。
 * 送出成功後清掉。
 */
@Injectable({ providedIn: 'root' })
export class ChatDraftService {
  readonly text = signal(read());

  set(value: string): void {
    this.text.set(value);
    try {
      if (value) sessionStorage.setItem(KEY, value);
      else sessionStorage.removeItem(KEY);
    } catch {
      // 不能存就只留在記憶體
    }
  }

  clear(): void {
    this.set('');
  }
}

function read(): string {
  try {
    return sessionStorage.getItem(KEY) ?? '';
  } catch {
    return '';
  }
}
