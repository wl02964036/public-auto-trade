package com.autotrade.auth;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** 帳號名稱與密碼規則（違反時丟 IllegalArgumentException，訊息直接給使用者看） */
public final class PasswordPolicy {

    private static final Pattern USERNAME = Pattern.compile("[a-z0-9][a-z0-9_.-]{2,29}");
    /** 容易被誤認成官方或管理員的名稱 */
    private static final Set<String> RESERVED_PREFIXES = Set.of("admin", "root", "system", "autotrade", "auto-trade",
            "support", "official", "moderator");
    /** 最常見、最容易被猜到的密碼（小寫比對） */
    private static final Set<String> COMMON = Set.of("12345678", "123456789", "1234567890", "password", "password1",
            "password123", "qwerty123", "qwertyuiop", "11111111", "00000000", "88888888", "iloveyou", "abcd1234",
            "abc12345", "a1234567", "1qaz2wsx", "zaq12wsx", "admin123", "welcome1", "aa123456", "asdf1234",
            "qwer1234", "1q2w3e4r", "taiwan123", "87654321", "12341234", "11223344", "66666666");

    private PasswordPolicy() {
    }

    /** 檢查並回傳正規化（小寫、去空白）的帳號名稱 */
    public static String normalizeUsername(String raw) {
        String u = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if (!USERNAME.matcher(u).matches()) {
            throw new IllegalArgumentException("帳號需為 3～30 個字元，只能用英文字母、數字與 _ . -，且以英文或數字開頭");
        }
        for (String prefix : RESERVED_PREFIXES) {
            if (u.startsWith(prefix)) {
                throw new IllegalArgumentException("這個帳號名稱不能使用，請換一個");
            }
        }
        return u;
    }

    public static void checkPassword(String password, String username) {
        if (password == null || password.length() < 8) {
            throw new IllegalArgumentException("密碼至少 8 個字元");
        }
        // bcrypt 只看前 72 bytes
        if (password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72) {
            throw new IllegalArgumentException("密碼太長（最多 72 個英數字元）");
        }
        String lower = password.toLowerCase(Locale.ROOT);
        if (COMMON.contains(lower) || password.chars().distinct().count() < 4) {
            throw new IllegalArgumentException("密碼太容易被猜到，請換一個");
        }
        if (username != null && lower.contains(username)) {
            throw new IllegalArgumentException("密碼不能包含帳號名稱");
        }
    }
}
