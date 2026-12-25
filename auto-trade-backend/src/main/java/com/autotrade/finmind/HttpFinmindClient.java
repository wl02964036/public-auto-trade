package com.autotrade.finmind;

import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * 實際呼叫 FinMind 的實作
 * - token 放在 Authorization header，不放網址（避免出現在 log）
 * - 每次請求前等待 requestInterval，避免太快用完額度
 * - HTTP 錯誤或 status 不是 200 一律丟 FinmindException，不回傳部分資料
 */
@Component
public class HttpFinmindClient implements FinmindClient {

    private static final Logger log = LoggerFactory.getLogger(HttpFinmindClient.class);

    private final FinmindProperties properties;
    private final FinmindGuard guard;
    private final RestClient restClient = RestClient.create();
    private long lastRequestAt;
    private long requestCount;

    public HttpFinmindClient(FinmindProperties properties, FinmindGuard guard) {
        this.properties = properties;
        this.guard = guard;
    }

    @Override
    public synchronized List<Map<String, Object>> fetch(String dataset, Map<String, String> params) {
        guard.checkAllowed();
        throttle();
        requestCount++;
        try {
            List<Map<String, Object>> data = send(dataset, params);
            guard.recordSuccess();
            return data;
        } catch (FinmindException e) {
            guard.recordFailure(e);
            throw e;
        } catch (RestClientException e) {
            String message = "無法連線 FinMind（" + dataset + "）：" + e.getClass().getSimpleName();
            guard.recordError(message);
            throw new FinmindException(-1, message);
        }
    }

    private List<Map<String, Object>> send(String dataset, Map<String, String> params) {
        UriComponentsBuilder uri = UriComponentsBuilder.fromUriString(properties.baseUrl()).queryParam("dataset", dataset);
        params.forEach(uri::queryParam);

        FinmindResponse body = restClient.get()
                .uri(uri.build().toUri())
                .headers(h -> {
                    if (properties.hasToken()) {
                        h.setBearerAuth(properties.token());
                    }
                })
                .retrieve()
                .onStatus(HttpStatusCode::isError, (req, res) -> {
                    String detail;
                    try {
                        detail = new String(res.getBody().readNBytes(300), java.nio.charset.StandardCharsets.UTF_8);
                    } catch (java.io.IOException e) {
                        detail = "";
                    }
                    throw new FinmindException(res.getStatusCode().value(),
                            "FinMind HTTP " + res.getStatusCode().value() + " (" + dataset + ") " + detail.strip());
                })
                .body(new ParameterizedTypeReference<FinmindResponse>() {
                });

        if (body == null || body.status() != 200 || body.data() == null) {
            int status = body == null ? -1 : body.status();
            String msg = body == null ? "empty body" : body.msg();
            log.warn("FinMind {} returned status {}: {}", dataset, status, msg);
            throw new FinmindException(status, "FinMind " + dataset + " 回應異常：" + msg);
        }
        return body.data();
    }

    @Override
    public synchronized long requestCount() {
        return requestCount;
    }

    private void throttle() {
        long wait = properties.requestInterval().toMillis() - (System.currentTimeMillis() - lastRequestAt);
        if (wait > 0) {
            try {
                Thread.sleep(wait);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new FinmindException(-1, "interrupted");
            }
        }
        lastRequestAt = System.currentTimeMillis();
    }

    public record FinmindResponse(String msg, int status, List<Map<String, Object>> data) {
    }
}
