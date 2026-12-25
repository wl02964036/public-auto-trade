package com.autotrade.auth;

import java.util.Set;

import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * 驗證前端從 Google 拿到的 ID Token（credential）。
 *
 * 檢查項目：
 * 1. 簽章：用 Google 公開的金鑰驗證，確保 token 真的是 Google 發的
 * 2. 有效期限 (exp)
 * 3. 發行者 (iss) 是 Google
 * 4. 對象 (aud) 是我們自己的 Client ID，避免別的網站拿到的 token 被拿來冒用
 * 5. email 已經過 Google 驗證
 */
@Component
public class GoogleIdTokenVerifier {

    private static final String GOOGLE_JWK_SET_URI = "https://www.googleapis.com/oauth2/v3/certs";
    private static final Set<String> GOOGLE_ISSUERS = Set.of("https://accounts.google.com", "accounts.google.com");

    private final AuthProperties properties;
    private final NimbusJwtDecoder decoder;

    public GoogleIdTokenVerifier(AuthProperties properties) {
        this.properties = properties;
        this.decoder = NimbusJwtDecoder.withJwkSetUri(GOOGLE_JWK_SET_URI).build();
        this.decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefault(), this::validateIssuer, this::validateAudience));
    }

    /**
     * @throws InvalidGoogleTokenException token 無效、過期或不是發給我們的
     */
    public GoogleUser verify(String idToken) {
        if (!StringUtils.hasText(properties.googleClientId())) {
            throw new IllegalStateException("app.auth.google-client-id 尚未設定");
        }
        Jwt jwt;
        try {
            jwt = decoder.decode(idToken);
        } catch (JwtException e) {
            throw new InvalidGoogleTokenException("Google 登入憑證無效", e);
        }
        if (!Boolean.TRUE.equals(jwt.getClaimAsBoolean("email_verified"))) {
            throw new InvalidGoogleTokenException("Google 帳號的 email 尚未驗證", null);
        }
        return new GoogleUser(
                jwt.getSubject(),
                jwt.getClaimAsString("email"),
                jwt.getClaimAsString("name"),
                jwt.getClaimAsString("picture"));
    }

    private OAuth2TokenValidatorResult validateIssuer(Jwt jwt) {
        String issuer = jwt.getClaimAsString("iss");
        return GOOGLE_ISSUERS.contains(issuer)
                ? OAuth2TokenValidatorResult.success()
                : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", "issuer 不是 Google", null));
    }

    private OAuth2TokenValidatorResult validateAudience(Jwt jwt) {
        return jwt.getAudience() != null && jwt.getAudience().contains(properties.googleClientId())
                ? OAuth2TokenValidatorResult.success()
                : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", "audience 不符", null));
    }
}
