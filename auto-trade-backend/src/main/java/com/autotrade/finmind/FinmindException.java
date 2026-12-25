package com.autotrade.finmind;

/** FinMind 回應錯誤。status 402 = 本小時額度用完 */
public class FinmindException extends RuntimeException {

    /** 保險絲暫停中，請求沒有送出 */
    public static final int PAUSED = -2;

    private final int status;

    public FinmindException(int status, String message) {
        super(message);
        this.status = status;
    }

    public int status() {
        return status;
    }

    public boolean isQuotaExceeded() {
        return status == 402;
    }

    public boolean isPaused() {
        return status == PAUSED;
    }

    /** 額度用完或暫停中：整個排程應該停止，不要再試下一項 */
    public boolean shouldStopRun() {
        return isQuotaExceeded() || isPaused();
    }
}
