package com.autotrade.screen;

/** 呼叫官方端點失敗。blocked = 403／429，整個工作立刻停止、不重試 */
public class OfficialException extends RuntimeException {

    private final boolean blocked;

    public OfficialException(String message, boolean blocked) {
        super(message);
        this.blocked = blocked;
    }

    public boolean isBlocked() {
        return blocked;
    }
}
