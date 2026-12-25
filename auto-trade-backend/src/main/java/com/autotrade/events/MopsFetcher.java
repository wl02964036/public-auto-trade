package com.autotrade.events;

/** 對公開資訊觀測站送一次 POST（測試時換成假的，不對外連線） */
@FunctionalInterface
public interface MopsFetcher {

    /**
     * @return 回應內容（HTML）
     * @throws MopsException 非 200（403／429 代表被擋，這次不要再打）
     */
    String post(String url, String form);

    class MopsException extends RuntimeException {
        private final int status;

        public MopsException(int status, String message) {
            super(message);
            this.status = status;
        }

        public int status() {
            return status;
        }

        /** 被擋或太頻繁：這次排程不要再打觀測站 */
        public boolean blocked() {
            return status == 403 || status == 429;
        }
    }
}
