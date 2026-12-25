import { HttpErrorResponse } from '@angular/common/http';
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { of, throwError } from 'rxjs';

import { AuthService } from '../../core/auth/auth.service';
import { MarketDataService } from '../../core/market/market-data.service';
import { CATHAY, Trade, UserStock } from '../../core/mystock/my-stock.model';
import { MyStockService } from '../../core/mystock/my-stock.service';
import { MarketWatchlist } from './market-watchlist';

const stock = (shares: number, cost: number): UserStock =>
  ({
    stockId: '2379',
    note: null,
    createdAt: '2026-10-01T00:00:00Z',
    lots: shares ? [{ kind: 'NORMAL', shares, cost }] : [],
    dca: null,
  }) as UserStock;

const wrongBuy = {
  id: 31,
  stockId: '2379',
  kind: 'NORMAL',
  side: 'BUY',
  tradeDate: '2026-12-22',
  shares: 52,
  amount: 10530,
  fee: 4,
  tax: 0,
  status: 'CONFIRMED',
  planPeriod: null,
  realized: null,
} as unknown as Trade;

describe('MarketWatchlist 刪除交易', () => {
  function setup(deleteTrade: ReturnType<typeof vi.fn>) {
    const list = vi
      .fn()
      .mockReturnValueOnce(of([stock(104, 20534)]))
      .mockReturnValue(of([stock(52, 10000)]));
    TestBed.configureTestingModule({
      imports: [MarketWatchlist],
      providers: [
        provideRouter([]),
        {
          provide: MyStockService,
          useValue: {
            list,
            trades: () => of([wrongBuy]),
            dividends: () => of([]),
            broker: () => of(CATHAY),
            budget: () => of({ amount: null }),
            deleteTrade,
          },
        },
        {
          provide: AuthService,
          useValue: { isAdmin: signal(false), session: signal(null), user: signal(null) },
        },
        {
          provide: MarketDataService,
          useValue: {
            canUseFinmind: () => false,
            defaultSource: () => 'finmind',
            hasToken: signal(false),
            raw: () => of([]),
            bars: () => of([]),
            daily: () => of([]),
          },
        },
      ],
    });
    const fixture = TestBed.createComponent(MarketWatchlist);
    fixture.detectChanges();
    (fixture.componentInstance as unknown as { manage(s: UserStock): void }).manage(
      stock(104, 20534),
    );
    fixture.detectChanges();
    const el = fixture.nativeElement as HTMLElement;
    const click = (text: string) => {
      const b = Array.from(el.querySelectorAll('button')).find(
        (x) => x.textContent?.trim() === text,
      );
      expect(b, text).toBeTruthy();
      b!.click();
      fixture.detectChanges();
    };
    return { el, click };
  }

  it('刪除後重新讀持股，畫面顯示還原後的股數', () => {
    const del = vi.fn().mockReturnValue(of(undefined));
    const { el, click } = setup(del);
    expect(el.textContent).toContain('104');
    click('刪除');
    expect(del).toHaveBeenCalledWith(31, false);
    expect(el.textContent).toContain('持股已還原');
    expect(el.textContent).not.toContain('104');
  });

  it('不能還原時說明原因，可以選只刪紀錄', () => {
    const del = vi
      .fn()
      .mockReturnValueOnce(
        throwError(
          () => new HttpErrorResponse({ status: 409, error: { detail: '請從最新的一筆開始刪' } }),
        ),
      )
      .mockReturnValue(of(undefined));
    const { el, click } = setup(del);
    click('刪除');
    expect(el.textContent).toContain('請從最新的一筆開始刪');
    click('只刪紀錄');
    expect(del).toHaveBeenLastCalledWith(31, true);
    expect(el.textContent).toContain('持股沒有變動');
  });
});

describe('MarketWatchlist 賣完移出', () => {
  it('賣到 0 股會問要不要移出，移出後紀錄留在「已移出的股票」', () => {
    const sell = { ...wrongBuy, id: 32, side: 'SELL', tax: 31, realized: 495 } as Trade;
    const remove = vi.fn().mockReturnValue(of(undefined));
    TestBed.configureTestingModule({
      imports: [MarketWatchlist],
      providers: [
        provideRouter([]),
        {
          provide: MyStockService,
          useValue: {
            list: vi
              .fn()
              .mockReturnValueOnce(of([stock(52, 10000)]))
              .mockReturnValue(of([stock(0, 0)])),
            trades: () => of([]),
            dividends: () => of([]),
            broker: () => of(CATHAY),
            budget: () => of({ amount: null }),
            addTrade: () => of(sell),
            save: () => of(stock(0, 0)),
            remove,
          },
        },
        {
          provide: AuthService,
          useValue: { isAdmin: signal(false), session: signal(null), user: signal(null) },
        },
        {
          provide: MarketDataService,
          useValue: {
            canUseFinmind: () => false,
            defaultSource: () => 'finmind',
            hasToken: signal(false),
            raw: () => of([]),
          },
        },
      ],
    });
    const fixture = TestBed.createComponent(MarketWatchlist);
    fixture.detectChanges();
    const c = fixture.componentInstance as unknown as {
      manage(s: UserStock): void;
      addTrade(s: UserStock): void;
      tradeDraft: object;
    };
    c.manage(stock(52, 10000));
    c.tradeDraft = {
      kind: 'NORMAL',
      side: 'SELL',
      tradeDate: '2026-12-22',
      shares: 52,
      price: 202.5,
      amount: 10530,
      fee: 4,
      tax: 31,
    };
    c.addTrade(stock(52, 10000));
    fixture.detectChanges();
    const el = fixture.nativeElement as HTMLElement;
    const click = (text: string) => {
      Array.from(el.querySelectorAll('button'))
        .find((x) => x.textContent?.trim() === text)!
        .click();
      fixture.detectChanges();
    };
    expect(el.textContent).toContain('已全部賣出');
    expect(el.textContent).toContain('已賣完');
    click('移出自選股');
    expect(remove).toHaveBeenCalledWith('2379');
    expect(el.textContent).toContain('已移出的股票');
    expect(el.textContent).toContain('+495');
    click('加回');
    expect(el.textContent).not.toContain('已移出的股票');
  });
});
