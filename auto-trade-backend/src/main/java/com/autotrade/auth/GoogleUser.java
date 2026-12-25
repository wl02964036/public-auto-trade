package com.autotrade.auth;

/** 從 Google ID Token 解析出來、已驗證過的使用者資訊 */
public record GoogleUser(String subject, String email, String name, String pictureUrl) {
}
