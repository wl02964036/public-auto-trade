package com.autotrade.config;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

import org.springframework.stereotype.Component;

/**
 * 「最近有人在用資料庫」的旗標，給會定時查資料庫的背景工作（推播送信）判斷要不要查。
 * <p>
 * Neon 免費方案的運算時數是「資料庫醒著多久」：5 分鐘沒有查詢才會休眠。背景工作每 20 秒查一次，
 * 資料庫就永遠不會休眠（2026-10 實測：一天固定吃 6 CU-hrs，一個月 180，超過免費的 100）。
 * 所以只在這些時候查：Render 剛啟動排程（GitHub Actions 執行中會寫推播）、有人在用網站（API 請求），
 * 以及還有排程在排隊或執行中。其餘時間不碰資料庫，讓 Neon 休眠。
 */
@Component
public class DbActivity {

    private final AtomicLong activeUntil = new AtomicLong();
    private final Clock clock;

    public DbActivity() {
        this(Clock.systemUTC());
    }

    DbActivity(Clock clock) {
        this.clock = clock;
    }

    /** 接下來這段時間內，背景工作可以查資料庫 */
    public void wake(Duration duration) {
        long until = clock.millis() + duration.toMillis();
        activeUntil.accumulateAndGet(until, Math::max);
    }

    public boolean active() {
        return clock.millis() < activeUntil.get();
    }
}
