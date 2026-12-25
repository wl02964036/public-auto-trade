package com.autotrade.screen;

import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * 實際呼叫官方端點。每個請求前至少間隔 interval（預設 3 秒，官方對太快的請求會擋）；
 * 一旦收到 403／429，之後的請求一律直接失敗，不再送出。
 */
@Component
public class HttpOfficialClient implements OfficialClient {

    private final RestClient restClient = RestClient.builder()
            .defaultHeader("User-Agent", "Mozilla/5.0 (auto-trade research)")
            .defaultHeader("Accept", "application/json")
            .build();
    private final long intervalMs;
    private long lastRequestAt;
    private boolean blocked;

    public HttpOfficialClient(@Value("${app.official.interval-ms:3000}") long intervalMs) {
        this.intervalMs = intervalMs;
    }

    @Override
    public synchronized Map<String, Object> get(String url) {
        if (blocked) {
            throw new OfficialException("官方端點已拒絕請求（403／429），本次不再送出", true);
        }
        throttle();
        try {
            return restClient.get().uri(url).retrieve()
                    .onStatus(HttpStatusCode::isError, (req, res) -> {
                        int code = res.getStatusCode().value();
                        if (code == 403 || code == 429) {
                            blocked = true;
                        }
                        throw new OfficialException("官方端點 HTTP " + code, blocked);
                    })
                    .body(new ParameterizedTypeReference<Map<String, Object>>() {
                    });
        } catch (RestClientException e) {
            throw new OfficialException("無法連線官方端點：" + e.getClass().getSimpleName(), false);
        }
    }

    private void throttle() {
        long wait = lastRequestAt + intervalMs - System.currentTimeMillis();
        if (wait > 0) {
            try {
                Thread.sleep(wait);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new OfficialException("等待間隔時被中斷", false);
            }
        }
        lastRequestAt = System.currentTimeMillis();
    }
}
