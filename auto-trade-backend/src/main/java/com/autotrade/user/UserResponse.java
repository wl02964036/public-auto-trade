package com.autotrade.user;

import java.time.Instant;

/**
 * 回傳給前端的使用者資訊（不含 googleSub、密碼雜湊等內部欄位）
 *
 * @param email        Google 驗證過的 email；沒綁 Google 為 null
 * @param username     一般帳號名稱；沒設定帳號密碼為 null
 * @param hasPassword  是否可以用帳號密碼登入
 * @param googleLinked 是否可以用 Google 登入
 */
public record UserResponse(
        Long id,
        String email,
        String username,
        String displayName,
        String pictureUrl,
        Role role,
        boolean hasPassword,
        boolean googleLinked,
        Instant createdAt,
        Instant lastLoginAt) {

    public static UserResponse from(AppUser user) {
        return new UserResponse(user.getId(), user.getEmail(), user.getUsername(), user.getDisplayName(),
                user.getPictureUrl(), user.getRole(), user.hasPassword(), user.hasGoogle(), user.getCreatedAt(),
                user.getLastLoginAt());
    }
}
