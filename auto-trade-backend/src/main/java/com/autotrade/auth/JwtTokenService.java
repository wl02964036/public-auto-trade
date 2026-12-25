package com.autotrade.auth;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;

import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

import com.autotrade.user.AppUser;

/** 簽發我們自己的登入憑證 */
@Service
public class JwtTokenService {

    static final String ISSUER = "auto-trade-backend";
    public static final String ROLES_CLAIM = "roles";

    private final JwtEncoder encoder;
    private final AuthProperties properties;

    public JwtTokenService(JwtEncoder encoder, AuthProperties properties) {
        this.encoder = encoder;
        this.properties = properties;
    }

    /** 這次登入用的方式：google / password（變更密碼時，用 Google 登入的人不需要輸入目前密碼） */
    public static final String METHOD_CLAIM = "login_method";

    public IssuedToken issue(AppUser user) {
        return issue(user, "google");
    }

    public IssuedToken issue(AppUser user, String loginMethod) {
        Instant now = Instant.now();
        Instant expiresAt = expiryFor(now, properties.tokenTtl(), properties.dailyLogoutTime(), properties.timeZone());
        JwtClaimsSet.Builder builder = JwtClaimsSet.builder()
                .issuer(ISSUER)
                .subject(String.valueOf(user.getId()))
                .issuedAt(now)
                .expiresAt(expiresAt)
                .claim(ROLES_CLAIM, List.of(user.getRole().name()))
                .claim(METHOD_CLAIM, loginMethod);
        // 沒綁 Google 的帳號沒有 email
        if (user.getEmail() != null) {
            builder.claim("email", user.getEmail());
        }
        if (user.getUsername() != null) {
            builder.claim("username", user.getUsername());
        }
        JwtClaimsSet claims = builder.build();
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        String token = encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
        return new IssuedToken(token, expiresAt);
    }

    /**
     * 登入憑證的到期時間 = 「登入時間 + 最長有效時間」與「下一次每日強制登出時間」兩者取早的。
     * 例：每日 04:00 強制登出、最長 24 小時
     *   - 晚上 21:00 登入 → 隔天 04:00 到期
     *   - 早上 05:00 登入 → 隔天 04:00 到期（23 小時）
     */
    static Instant expiryFor(Instant now, Duration maxTtl, LocalTime dailyLogoutTime, ZoneId zone) {
        ZonedDateTime localNow = now.atZone(zone);
        ZonedDateTime nextLogout = localNow.with(dailyLogoutTime);
        if (!nextLogout.isAfter(localNow)) {
            nextLogout = nextLogout.plusDays(1);
        }
        Instant byTtl = now.plus(maxTtl);
        Instant byDaily = nextLogout.toInstant();
        return byTtl.isBefore(byDaily) ? byTtl : byDaily;
    }

    public record IssuedToken(String token, Instant expiresAt) {
    }
}
