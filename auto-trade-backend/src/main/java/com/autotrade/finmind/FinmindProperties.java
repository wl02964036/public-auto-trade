package com.autotrade.finmind;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 對應 application.yml 的 app.finmind.*
 *
 * @param token           管理員自己的 FinMind token（環境變數 APP_FINMIND_TOKEN），沒有時用匿名額度（每小時 300 次）
 * @param baseUrl         FinMind API 網址
 * @param requestInterval 每次請求之間的間隔，避免太快用完額度
 * @param quotaCooldown   額度用完（402）後暫停呼叫多久
 * @param errorCooldown   連續錯誤後暫停呼叫多久
 */
@ConfigurationProperties(prefix = "app.finmind")
public record FinmindProperties(String token, String baseUrl, Duration requestInterval, Duration quotaCooldown,
        Duration errorCooldown) {

    public FinmindProperties {
        baseUrl = baseUrl == null || baseUrl.isBlank() ? "https://api.finmindtrade.com/api/v4/data" : baseUrl;
        requestInterval = requestInterval == null ? Duration.ofMillis(1000) : requestInterval;
        quotaCooldown = quotaCooldown == null ? Duration.ofHours(1) : quotaCooldown;
        errorCooldown = errorCooldown == null ? Duration.ofMinutes(15) : errorCooldown;
    }

    public boolean hasToken() {
        return token != null && !token.isBlank();
    }
}
