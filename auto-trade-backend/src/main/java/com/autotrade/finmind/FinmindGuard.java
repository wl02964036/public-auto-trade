package com.autotrade.finmind;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * FinMind 呼叫的保險絲：確定打不通後就先停手，避免一直呼叫被 FinMind 判定為濫用而封鎖 IP。
 * 依 FinMind「IP 封鎖政策」：短時間大量 4xx 會被封鎖 30 分鐘（回 403 ip banned），
 * 解除後若持續送錯誤請求會再被封鎖；402 要等下個計費週期；token 無效不要重試。
 * - 402 額度用完：暫停 quotaCooldown（預設 1 小時）
 * - 403（IP 被封鎖）：暫停 35 分鐘（比 FinMind 的 30 分鐘多留 5 分鐘）
 * - token 無效或等級不足（TokenIllegal / TokenLevelTooLow）：暫停 1 小時，需管理員處理
 * - 其他錯誤（HTTP 錯誤、連線失敗、回應異常）連續 3 次：暫停 errorCooldown（預設 15 分鐘）
 * - 暫停期間所有 FinMind 請求（含查用量）都不送出，直接回報暫停中
 */
@Component
public class FinmindGuard {

    static final int MAX_CONSECUTIVE_ERRORS = 3;
    private static final Logger log = LoggerFactory.getLogger(FinmindGuard.class);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm")
            .withZone(ZoneId.of("Asia/Taipei"));

    private final Duration quotaCooldown;
    private final Duration errorCooldown;
    private final Clock clock;
    /** 暫停狀態存在資料庫，GitHub Actions 每次執行都是新的程式，要靠它延續暫停 */
    private final FinmindStateStore store;
    private boolean loaded;
    private Instant pausedUntil;
    private String pauseReason;
    private int consecutiveErrors;

    @Autowired
    public FinmindGuard(FinmindProperties properties, FinmindStateStore store) {
        this(properties.quotaCooldown(), properties.errorCooldown(), Clock.systemUTC(), store);
    }

    FinmindGuard(Duration quotaCooldown, Duration errorCooldown, Clock clock, FinmindStateStore store) {
        this.quotaCooldown = quotaCooldown;
        this.errorCooldown = errorCooldown;
        this.clock = clock;
        this.store = store;
    }

    public record Pause(Instant until, String reason) {
    }

    /** 目前是否暫停中；沒有暫停時回傳 null */
    public synchronized Pause currentPause() {
        if (!loaded && store != null) {
            loaded = true;
            try {
                Pause saved = store.loadPause();
                if (saved != null) {
                    pausedUntil = saved.until();
                    pauseReason = saved.reason();
                }
            } catch (RuntimeException e) {
                log.warn("Cannot load FinMind pause state", e);
            }
        }
        if (pausedUntil == null) {
            return null;
        }
        if (!clock.instant().isBefore(pausedUntil)) {
            pausedUntil = null;
            pauseReason = null;
            return null;
        }
        return new Pause(pausedUntil, pauseReason);
    }

    /** 送出請求前呼叫；暫停中直接丟例外，不送出 */
    public void checkAllowed() {
        Pause pause = currentPause();
        if (pause != null) {
            throw new FinmindException(FinmindException.PAUSED,
                    "已暫停呼叫 FinMind 至 " + TIME.format(pause.until()) + "（" + pause.reason() + "）");
        }
    }

    public synchronized void recordSuccess() {
        consecutiveErrors = 0;
    }

    static final Duration BAN_COOLDOWN = Duration.ofMinutes(35);
    static final Duration TOKEN_COOLDOWN = Duration.ofHours(1);

    /** 依錯誤種類決定要不要暫停 */
    public synchronized void recordFailure(FinmindException e) {
        String msg = e.getMessage() == null ? "" : e.getMessage();
        if (e.isQuotaExceeded()) {
            recordQuotaExceeded();
        } else if (e.status() == 403) {
            consecutiveErrors = 0;
            pause(BAN_COOLDOWN, "FinMind 回應 403（可能 IP 被暫時封鎖）");
        } else if (msg.contains("TokenIllegal") || msg.contains("TokenLevelTooLow")) {
            consecutiveErrors = 0;
            pause(TOKEN_COOLDOWN, "token 無效或方案等級不足，請檢查 APP_FINMIND_TOKEN");
        } else {
            recordError(msg);
        }
    }

    public synchronized void recordQuotaExceeded() {
        consecutiveErrors = 0;
        pause(quotaCooldown, "額度已用完");
    }

    public synchronized void recordError(String message) {
        consecutiveErrors++;
        if (consecutiveErrors >= MAX_CONSECUTIVE_ERRORS) {
            consecutiveErrors = 0;
            pause(errorCooldown, "連續 " + MAX_CONSECUTIVE_ERRORS + " 次錯誤：" + message);
        }
    }

    private void pause(Duration duration, String reason) {
        pausedUntil = clock.instant().plus(duration);
        pauseReason = reason;
        log.warn("FinMind calls paused until {}: {}", pausedUntil, reason);
        if (store != null) {
            try {
                store.savePause(new Pause(pausedUntil, reason));
            } catch (RuntimeException e) {
                log.warn("Cannot save FinMind pause state", e);
            }
        }
    }
}
