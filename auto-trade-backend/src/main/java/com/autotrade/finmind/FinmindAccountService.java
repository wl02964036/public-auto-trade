package com.autotrade.finmind;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** 查詢伺服器端 FinMind token（管理員排程用）的狀態與本小時用量 */
@Service
public class FinmindAccountService {

    static final String USER_INFO_URL = "https://api.web.finmindtrade.com/v2/user_info";

    /** 查用量的結果暫存一分鐘，重新整理頁面不會一直打 FinMind */
    private static final Duration CACHE_TTL = Duration.ofMinutes(1);

    private final FinmindProperties properties;
    private final FinmindGuard guard;
    private final FinmindStateStore store;
    private final RestClient restClient = RestClient.create();
    private Status cached;
    private Instant cachedAt;

    public FinmindAccountService(FinmindProperties properties, FinmindGuard guard, FinmindStateStore store) {
        this.properties = properties;
        this.guard = guard;
        this.store = store;
    }

    /**
     * @param configured 是否有設定 APP_FINMIND_TOKEN
     * @param used       本小時已用次數（查不到時為 null）
     * @param limit      每小時上限（查不到時為 null）
     * @param message    查詢失敗的原因
     * @param pausedUntil 保險絲暫停呼叫到何時（沒暫停為 null）
     * @param pauseReason 暫停原因
     */
    public record Status(boolean configured, Integer used, Integer limit, String message, Instant pausedUntil,
            String pauseReason) {

        Status(boolean configured, Integer used, Integer limit, String message) {
            this(configured, used, limit, message, null, null);
        }

        Status withPause(FinmindGuard.Pause pause) {
            return pause == null ? this
                    : new Status(configured, used, limit, message, pause.until(), pause.reason());
        }
    }

    public Status status() {
        FinmindGuard.Pause pause = guard.currentPause();
        if (!properties.hasToken()) {
            return new Status(false, null, null, "尚未設定 APP_FINMIND_TOKEN，排程使用匿名額度（每小時 300 次）")
                    .withPause(pause);
        }
        synchronized (this) {
            // 暫停中不呼叫 FinMind；沒暫停時一分鐘內重複查詢直接用暫存結果
            if (cached != null && (pause != null || Instant.now().isBefore(cachedAt.plus(CACHE_TTL)))) {
                return cached.withPause(pause);
            }
            if (pause != null) {
                return new Status(true, null, null, "暫停中，未查詢用量").withPause(pause);
            }
            cached = fetch();
            cachedAt = Instant.now();
            return cached;
        }
    }

    /** 排程開始/結束時要拿到最新數字，不用暫存 */
    public Status freshStatus() {
        synchronized (this) {
            cached = null;
        }
        return status();
    }

    private Status fetch() {
        try {
            Map<String, Object> body = restClient.get()
                    .uri(USER_INFO_URL)
                    .headers(h -> h.setBearerAuth(properties.token()))
                    .retrieve()
                    .body(new ParameterizedTypeReference<Map<String, Object>>() {
                    });
            Integer used = toInt(body == null ? null : body.get("user_count"));
            Integer limit = toInt(body == null ? null : body.get("api_request_limit"));
            if (used != null && limit != null) {
                try {
                    store.saveUsage(used, limit, Instant.now());
                } catch (RuntimeException e) {
                    // 存不進去不影響排程
                }
            }
            return new Status(true, used, limit, used == null ? "FinMind 回應格式不符" : null);
        } catch (RestClientException e) {
            return new Status(true, null, null, "無法查詢 FinMind 用量：" + e.getClass().getSimpleName());
        }
    }

    private static Integer toInt(Object v) {
        return v instanceof Number n ? n.intValue() : null;
    }
}
