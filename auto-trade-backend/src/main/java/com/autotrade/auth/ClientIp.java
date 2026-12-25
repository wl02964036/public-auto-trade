package com.autotrade.auth;

import jakarta.servlet.http.HttpServletRequest;

/**
 * 取得使用者的來源 IP（Render 前面有 Cloudflare 代理）。
 * 只用來限制登入失敗與註冊次數，不拿來判斷身分。
 * <p>
 * 不看 True-Client-IP：Cloudflare 沒開這個功能時，使用者自己送的值會原樣傳到後端，可以偽造。
 * 回傳值最多 64 字，避免超長的 header 塞爆計數用的表。
 */
final class ClientIp {

    private static final int MAX_LENGTH = 64;

    private ClientIp() {
    }

    static String of(HttpServletRequest request) {
        return limit(resolve(request));
    }

    private static String limit(String ip) {
        return ip == null ? "unknown" : ip.length() > MAX_LENGTH ? ip.substring(0, MAX_LENGTH) : ip;
    }

    private static String resolve(HttpServletRequest request) {
        String cf = request.getHeader("CF-Connecting-IP");
        if (cf != null && !cf.isBlank()) {
            return cf.trim();
        }
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            // 最右邊是最後一個代理加上的，使用者自己偽造的會在左邊
            String[] parts = forwarded.split(",");
            return parts[parts.length - 1].trim();
        }
        return request.getRemoteAddr();
    }
}
