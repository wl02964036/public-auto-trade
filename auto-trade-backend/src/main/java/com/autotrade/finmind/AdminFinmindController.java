package com.autotrade.finmind;

import java.time.Instant;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 伺服器端（排程用）FinMind 狀態，只有管理員看得到。
 * 這裡不會呼叫 FinMind：數字是 GitHub Actions 執行排程時記下的最後一次用量，以及保險絲狀態。
 * token 本身永遠不會回傳。
 */
@RestController
@RequestMapping("/api/admin/finmind")
public class AdminFinmindController {

    private final FinmindStateStore store;
    private final FinmindGuard guard;

    public AdminFinmindController(FinmindStateStore store, FinmindGuard guard) {
        this.store = store;
        this.guard = guard;
    }

    /**
     * @param used        最後一次查到的已用次數（還沒有紀錄為 null）
     * @param limit       上限
     * @param checkedAt   查到的時間
     * @param pausedUntil 保險絲暫停到何時（沒暫停為 null）
     * @param pauseReason 暫停原因
     */
    public record ServerStatus(Integer used, Integer limit, Instant checkedAt, Instant pausedUntil,
            String pauseReason) {
    }

    @GetMapping
    public ServerStatus status() {
        FinmindStateStore.Usage usage = store.loadUsage();
        FinmindGuard.Pause saved = store.loadPause();
        FinmindGuard.Pause pause = saved != null && saved.until().isAfter(Instant.now()) ? saved : guard.currentPause();
        return new ServerStatus(usage == null ? null : usage.used(), usage == null ? null : usage.limit(),
                usage == null ? null : usage.checkedAt(), pause == null ? null : pause.until(),
                pause == null ? null : pause.reason());
    }
}
