package com.autotrade.global;

import java.util.Map;

/** 海外行情來源（Yahoo chart API、FRED CSV）；測試時換成假的 */
public interface GlobalClient {

    /** 回 JSON（Yahoo） */
    Map<String, Object> json(String url);

    /** 回純文字（FRED CSV） */
    String text(String url);

    /** 來源拒絕（403／429）後丟出，帶 blocked 旗標，排程看到就停 */
    class GlobalException extends RuntimeException {
        private final boolean blocked;

        public GlobalException(String message, boolean blocked) {
            super(message);
            this.blocked = blocked;
        }

        public boolean isBlocked() {
            return blocked;
        }
    }
}
