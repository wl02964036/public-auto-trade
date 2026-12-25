package com.autotrade.global;

import java.util.Map;

import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * 實際呼叫 Yahoo、FRED。每個請求間隔 1 秒；收到 403／429 之後的請求一律直接失敗（不重試、不換來源）。
 * 例外訊息只放 HTTP 狀態與例外型別，不放網址（將來有金鑰的來源，金鑰會在網址裡）。
 */
@Component
public class HttpGlobalClient implements GlobalClient {

    private static final long INTERVAL_MS = 1000;
    // 用 HTTP/1.1：FRED 的 HTTP/2 會回 RST_STREAM（Internal error），Python requests 本來就是 1.1
    private final RestClient restClient = RestClient.builder()
            .requestFactory(requestFactory())
            .defaultHeader("User-Agent", "Mozilla/5.0 (auto-trade research)")
            .build();

    private static org.springframework.http.client.JdkClientHttpRequestFactory requestFactory() {
        java.net.http.HttpClient http = java.net.http.HttpClient.newBuilder()
                .version(java.net.http.HttpClient.Version.HTTP_1_1)
                .connectTimeout(java.time.Duration.ofSeconds(15))
                .followRedirects(java.net.http.HttpClient.Redirect.NORMAL)
                .build();
        org.springframework.http.client.JdkClientHttpRequestFactory f =
                new org.springframework.http.client.JdkClientHttpRequestFactory(http);
        f.setReadTimeout(java.time.Duration.ofSeconds(30));
        return f;
    }
    private long lastRequestAt;
    private boolean blocked;

    @Override
    public synchronized Map<String, Object> json(String url) {
        before();
        try {
            return restClient.get().uri(java.net.URI.create(url)).retrieve().onStatus(HttpStatusCode::isError, (req, res) -> fail(
                    res.getStatusCode().value())).body(new ParameterizedTypeReference<Map<String, Object>>() {
                    });
        } catch (RestClientException e) {
            throw new GlobalException("無法連線：" + describe(e), false);
        }
    }

    @Override
    public synchronized String text(String url) {
        before();
        try {
            return restClient.get().uri(java.net.URI.create(url)).retrieve()
                    .onStatus(HttpStatusCode::isError, (req, res) -> fail(res.getStatusCode().value()))
                    .body(String.class);
        } catch (RestClientException e) {
            throw new GlobalException("無法連線：" + describe(e), false);
        }
    }

    /** 最底層原因（例如 Connection reset、TLS 錯誤），去掉網址裡的金鑰 */
    static String describe(Throwable e) {
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        String msg = root.getMessage() == null ? "" : "：" + root.getMessage();
        msg = msg.replaceAll("(?i)(api_key|token|key)=[^&\\s\"]+", "$1=***");
        msg = msg.replaceAll("(/api/[A-Za-z]+/)[^/\\s\"]+/", "$1***/"); // ECOS 金鑰在路徑裡
        if (msg.length() > 200) {
            msg = msg.substring(0, 200) + "…";
        }
        return root.getClass().getSimpleName() + msg;
    }

    private void fail(int code) {
        if (code == 403 || code == 429) {
            blocked = true;
        }
        throw new GlobalException("HTTP " + code, blocked);
    }

    private void before() {
        if (blocked) {
            throw new GlobalException("來源已拒絕請求（403／429），本次不再送出", true);
        }
        long wait = lastRequestAt + INTERVAL_MS - System.currentTimeMillis();
        if (wait > 0) {
            try {
                Thread.sleep(wait);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new GlobalException("等待間隔時被中斷", false);
            }
        }
        lastRequestAt = System.currentTimeMillis();
    }
}
