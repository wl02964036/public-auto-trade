package com.autotrade.push;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * app.push.*：Web Push 的 VAPID 金鑰（只放 Render 環境變數，GitHub Actions 不需要）。
 *
 * @param vapidPublicKey  公鑰（65 bytes 未壓縮點，base64url）。環境變數 APP_PUSH_VAPID_PUBLIC_KEY
 * @param vapidPrivateKey 私鑰（32 bytes，base64url）。環境變數 APP_PUSH_VAPID_PRIVATE_KEY
 * @param subject         聯絡方式（mailto: 或網站網址），推播服務有問題時聯絡用
 */
@ConfigurationProperties(prefix = "app.push")
public record PushProperties(String vapidPublicKey, String vapidPrivateKey, String subject) {

    public boolean configured() {
        return vapidPublicKey != null && !vapidPublicKey.isBlank() && vapidPrivateKey != null
                && !vapidPrivateKey.isBlank();
    }
}
