import { DestroyRef, WritableSignal, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Observable } from 'rxjs';

import { MarketDataError, MarketErrorKind } from './market-data.service';

/** 一個區塊的載入狀態 */
export interface Loadable<T> {
  loading: boolean;
  data: T | null;
  error: string | null;
  errorKind: MarketErrorKind | null;
}

export function loadable<T>(): WritableSignal<Loadable<T>> {
  return signal<Loadable<T>>({ loading: false, data: null, error: null, errorKind: null });
}

/** 訂閱 obs，把結果與錯誤寫進 target；元件銷毀時自動取消 */
export function loadInto<T>(
  target: WritableSignal<Loadable<T>>,
  obs: Observable<T>,
  destroyRef: DestroyRef,
): void {
  target.set({ loading: true, data: null, error: null, errorKind: null });
  obs.pipe(takeUntilDestroyed(destroyRef)).subscribe({
    next: (data) => target.set({ loading: false, data, error: null, errorKind: null }),
    error: (e: unknown) =>
      target.set({
        loading: false,
        data: null,
        error: e instanceof Error ? e.message : String(e),
        errorKind: e instanceof MarketDataError ? e.kind : 'other',
      }),
  });
}
