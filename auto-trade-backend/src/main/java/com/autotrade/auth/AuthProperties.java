package com.autotrade.auth;

import java.time.Duration;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 對應 application.yml 的 app.auth.*
 */
@ConfigurationProperties(prefix = "app.auth")
public record AuthProperties(
        String googleClientId,
        List<String> adminEmails,
        String jwtSecret,
        Duration tokenTtl,
        LocalTime dailyLogoutTime,
        ZoneId timeZone) {

    public AuthProperties {
        adminEmails = adminEmails == null ? List.of()
                : adminEmails.stream()
                        .map(String::trim)
                        .filter(e -> !e.isEmpty())
                        .map(e -> e.toLowerCase(Locale.ROOT))
                        .toList();
        tokenTtl = tokenTtl == null ? Duration.ofHours(24) : tokenTtl;
        dailyLogoutTime = dailyLogoutTime == null ? LocalTime.of(4, 0) : dailyLogoutTime;
        timeZone = timeZone == null ? ZoneId.of("Asia/Taipei") : timeZone;
    }

    public boolean isAdminEmail(String email) {
        return email != null && adminEmails.contains(email.toLowerCase(Locale.ROOT));
    }
}
