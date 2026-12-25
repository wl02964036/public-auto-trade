package com.autotrade.push;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.interfaces.ECPrivateKey;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.json.JsonWriter;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Component;

import com.autotrade.push.PushRepository.Outbox;
import com.autotrade.push.PushRepository.Subscription;

import jakarta.annotation.PostConstruct;

/**
 * 每 {@link #INTERVAL} 把 outbox 的通知送出（只在 Render 這種有網頁伺服器的程式跑，GitHub Actions 的 runner 不送）。
 * 推播服務回 404／410 代表訂閱失效，直接刪除；其他錯誤記失敗次數，連續 5 次刪除。
 */
@Component
@ConditionalOnWebApplication
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name = "app.push.sender", havingValue = "true",
        matchIfMissing = true)
public class PushSender {

    private static final Logger log = LoggerFactory.getLogger(PushSender.class);
    static final Duration INTERVAL = Duration.ofSeconds(20);
    static final int MAX_ATTEMPTS = 3;
    static final int MAX_FAILURES = 5;

    private final PushRepository repository;
    private final PushProperties properties;
    private final TaskScheduler scheduler;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    private final com.autotrade.config.DbActivity activity;

    public PushSender(PushRepository repository, PushProperties properties, TaskScheduler jobTaskScheduler,
            com.autotrade.config.DbActivity activity) {
        this.activity = activity;
        this.repository = repository;
        this.properties = properties;
        this.scheduler = jobTaskScheduler;
    }

    @PostConstruct
    void start() {
        if (!properties.configured()) {
            log.info("Push disabled: VAPID keys not set");
            return;
        }
        // 剛啟動：把部署期間累積的通知送掉
        activity.wake(Duration.ofMinutes(10));
        scheduler.scheduleWithFixedDelay(this::sendSafely, Instant.now().plusSeconds(30), INTERVAL);
    }

    /** 排程還在排隊或執行中時，每次檢查再延長這麼久（排程結束、通知送完後最多再查這麼久就停） */
    static final Duration RUN_GRACE = Duration.ofMinutes(2);

    private void sendSafely() {
        // 沒人在用、也沒有排程在跑：不碰資料庫，讓 Neon 休眠（見 DbActivity）
        if (!activity.active()) {
            return;
        }
        try {
            sendPending();
            if (repository.jobsInFlight()) {
                activity.wake(RUN_GRACE);
            }
        } catch (RuntimeException e) {
            log.warn("Push sending failed", e);
        }
    }

    /** 送出待送通知；回傳送出幾則 */
    public int sendPending() {
        List<Outbox> pending = repository.pending(20, MAX_ATTEMPTS);
        if (pending.isEmpty()) {
            return 0;
        }
        ECPrivateKey key;
        byte[] publicKey;
        try {
            key = WebPushCrypto.privateKey(WebPushCrypto.b64(properties.vapidPrivateKey()));
            publicKey = WebPushCrypto.b64(properties.vapidPublicKey());
        } catch (Exception e) {
            log.error("VAPID keys are invalid");
            return 0;
        }
        int sent = 0;
        for (Outbox o : pending) {
            List<Subscription> subs = repository.recipients(o);
            byte[] payload = payload(o);
            int ok = 0;
            int failed = 0;
            for (Subscription s : subs) {
                if (send(s, payload, key, publicKey)) {
                    ok++;
                } else {
                    failed++;
                }
            }
            String result = "送出 " + ok + "／" + subs.size() + (failed > 0 ? "，失敗 " + failed : "");
            if (failed > 0 && ok == 0 && o.attempts() + 1 < MAX_ATTEMPTS) {
                repository.markAttempt(o.id(), result);
            } else {
                repository.markSent(o.id(), result);
                sent++;
            }
        }
        return sent;
    }

    private boolean send(Subscription s, byte[] payload, ECPrivateKey key, byte[] publicKey) {
        try {
            byte[] body = WebPushCrypto.encrypt(payload, WebPushCrypto.b64(s.p256dh()), WebPushCrypto.b64(s.auth()));
            HttpRequest req = HttpRequest.newBuilder(URI.create(s.endpoint()))
                    .timeout(Duration.ofSeconds(15))
                    .header("Content-Encoding", "aes128gcm")
                    .header("Content-Type", "application/octet-stream")
                    .header("TTL", "86400")
                    .header("Urgency", "normal")
                    .header("Authorization", WebPushCrypto.vapidAuthorization(s.endpoint(), subject(), key,
                            publicKey, Instant.now().getEpochSecond()))
                    .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                    .build();
            int status = http.send(req, HttpResponse.BodyHandlers.discarding()).statusCode();
            if (status == 404 || status == 410) {
                repository.deleteSubscription(s.id());
                return false;
            }
            if (status >= 200 && status < 300) {
                repository.markSuccess(s.id());
                return true;
            }
            log.warn("Push service returned {}", status);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.warn("Push send error: {}", e.getClass().getSimpleName());
        }
        repository.markFailure(s.id(), MAX_FAILURES);
        return false;
    }

    private String subject() {
        String s = properties.subject();
        return s == null || s.isBlank() ? "https://wl02964036.github.io/automated-trading-system/" : s;
    }

    /** Angular service worker（ngsw）認得的格式：點通知打開網站的那一頁 */
    static byte[] payload(Outbox o) {
        var data = java.util.Map.of("onActionClick", java.util.Map.of("default",
                java.util.Map.of("operation", "navigateLastFocusedOrOpen", "url", o.url())));
        var notification = new java.util.LinkedHashMap<String, Object>();
        notification.put("title", o.title());
        notification.put("body", o.body());
        notification.put("icon", "icons/icon-192x192.png");
        notification.put("badge", "icons/icon-72x72.png");
        notification.put("tag", o.category() + "-" + o.id());
        notification.put("data", data);
        return JsonWriter.standard().writeToString(java.util.Map.of("notification", notification))
                .getBytes(StandardCharsets.UTF_8);
    }
}
