package com.autotrade.push;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import com.autotrade.push.PushRepository.Preferences;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** 本人的推播設定：訂閱這台裝置、選要收哪些通知、送測試通知 */
@RestController
@RequestMapping("/api/me/push")
public class PushController {

    /** 只接受各大瀏覽器的推播服務網址（避免被拿來打任意網址） */
    static final Set<String> PUSH_HOSTS = Set.of("fcm.googleapis.com", "android.googleapis.com",
            "updates.push.services.mozilla.com");
    static final List<String> PUSH_HOST_SUFFIXES = List.of(".push.apple.com", ".notify.windows.com",
            ".push.services.mozilla.com");

    static final int MAX_DEVICES = 10;

    private final PushRepository repository;
    private final PushProperties properties;
    private final Notifier notifier;

    public PushController(PushRepository repository, PushProperties properties, Notifier notifier) {
        this.repository = repository;
        this.properties = properties;
        this.notifier = notifier;
    }

    /** endpoint：目前這台裝置的訂閱網址（有的話回傳是否已訂閱） */
    @GetMapping
    public Map<String, Object> status(@AuthenticationPrincipal Jwt jwt,
            @RequestParam(required = false) String endpoint) {
        long userId = userId(jwt);
        return Map.of("enabled", properties.configured(),
                "publicKey", properties.configured() ? properties.vapidPublicKey().strip() : "",
                "preferences", repository.preferences(userId),
                "devices", repository.devices(userId),
                "subscribed", endpoint != null && repository.subscribed(userId, endpoint));
    }

    public record Keys(@NotBlank @Size(max = 200) String p256dh, @NotBlank @Size(max = 100) String auth) {
    }

    public record SubscribeRequest(@NotBlank @Size(max = 1000) String endpoint, @NotNull @Valid Keys keys,
            @Size(max = 200) String device) {
    }

    @PostMapping("/subscriptions")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void subscribe(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody SubscribeRequest r) {
        if (!properties.configured()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "伺服器還沒設定推播金鑰");
        }
        checkEndpoint(r.endpoint());
        try {
            if (WebPushCrypto.b64(r.keys().p256dh()).length != 65 || WebPushCrypto.b64(r.keys().auth()).length != 16) {
                throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "訂閱金鑰格式不對");
        }
        long userId = userId(jwt);
        // 每人最多 MAX_DEVICES 台裝置；超過就換掉最久沒收到通知的那台
        if (!repository.subscribed(userId, r.endpoint()) && repository.subscriptionCount(userId) >= MAX_DEVICES) {
            repository.deleteOldestSubscription(userId);
        }
        repository.saveSubscription(userId, r.endpoint(), r.keys().p256dh(), r.keys().auth(), r.device());
    }

    @DeleteMapping("/subscriptions")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unsubscribe(@AuthenticationPrincipal Jwt jwt, @RequestParam String endpoint) {
        repository.deleteSubscription(userId(jwt), endpoint);
    }

    @PutMapping("/preferences")
    public Preferences savePreferences(@AuthenticationPrincipal Jwt jwt, @RequestBody Preferences p) {
        repository.savePreferences(userId(jwt), p);
        return repository.preferences(userId(jwt));
    }

    @PostMapping("/test")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void test(@AuthenticationPrincipal Jwt jwt) {
        // 一分鐘一次，上一則還沒送出也不再排
        if (repository.recentTest(userId(jwt), 60)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "剛送過測試通知，請一分鐘後再試");
        }
        notifier.test(userId(jwt));
    }

    static void checkEndpoint(String endpoint) {
        URI u;
        try {
            u = URI.create(endpoint);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "訂閱網址格式不對");
        }
        String host = u.getHost() == null ? "" : u.getHost().toLowerCase();
        boolean known = PUSH_HOSTS.contains(host) || PUSH_HOST_SUFFIXES.stream().anyMatch(host::endsWith);
        if (!"https".equals(u.getScheme()) || !known || u.getUserInfo() != null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "不支援的推播服務");
        }
    }

    private static long userId(Jwt jwt) {
        return Long.parseLong(jwt.getSubject());
    }
}
