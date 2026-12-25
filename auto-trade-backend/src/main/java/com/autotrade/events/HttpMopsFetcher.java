package com.autotrade.events;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import org.springframework.stereotype.Component;

/**
 * 真的連到公開資訊觀測站（只有排程用；連線 15 秒、整個回應 120 秒逾時：上市一整年的法說會約 4.6 MB，
 * 觀測站傳得慢，2026-12-02 用 30 秒會在收到約 1.2 MB 時被切斷）。
 * <p>
 * 握手失敗的根本原因是觀測站有幾台主機只支援 TLS_RSA_*（Temurin 17.0.21 預設停用），collect.yml 只在行事曆工作放行。
 * <p>
 * TLS 握手失敗會再試（最多 3 次、間隔 3、6 秒）：2026-12-01 起觀測站偶爾回 handshake_failure，
 * 實測同一台機器連 3 次有 1 次失敗（像是負載平衡後面有一台設定不同）。HTTP 狀態錯誤（403／429）不重試。
 */
@Component
public class HttpMopsFetcher implements MopsFetcher {

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15))
            .followRedirects(HttpClient.Redirect.NORMAL).build();

    @Override
    public String post(String url, String form) {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(120))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Referer", MopsConferences.PAGE_URL)
                .header("User-Agent", "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140 Safari/537.36")
                .POST(HttpRequest.BodyPublishers.ofString(form, StandardCharsets.UTF_8)).build();
        try {
            HttpResponse<byte[]> res = withHandshakeRetry(() -> http.send(req, HttpResponse.BodyHandlers.ofByteArray()),
                    HANDSHAKE_TRIES, 3000);
            if (res.statusCode() != 200) {
                throw new MopsException(res.statusCode(), "公開資訊觀測站回應 " + res.statusCode());
            }
            return decode(res.body(), res.headers().firstValue("Content-Type").orElse(""));
        } catch (IOException e) {
            throw new MopsException(0, "連不到公開資訊觀測站：" + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MopsException(0, "中斷");
        }
    }

    static final int HANDSHAKE_TRIES = 3;

    interface Send<T> {
        T send() throws IOException, InterruptedException;
    }

    /** 只有 TLS 握手失敗才重試；第 n 次失敗後等 n × waitMs 再試 */
    static <T> T withHandshakeRetry(Send<T> send, int tries, long waitMs) throws IOException, InterruptedException {
        for (int i = 1;; i++) {
            try {
                return send.send();
            } catch (javax.net.ssl.SSLHandshakeException e) {
                if (i >= tries) {
                    throw e;
                }
                Thread.sleep(waitMs * i);
            }
        }
    }

    /** 編碼：依回應標頭或 HTML 的 meta charset（舊頁面可能是 Big5），預設 UTF-8 */
    static String decode(byte[] body, String contentType) {
        String head = new String(body, 0, Math.min(body.length, 2048), StandardCharsets.ISO_8859_1).toLowerCase();
        String ct = contentType.toLowerCase();
        String charset = null;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("charset=[\"']?([a-z0-9_-]+)").matcher(ct);
        if (m.find()) {
            charset = m.group(1);
        } else {
            m = java.util.regex.Pattern.compile("charset=[\"']?([a-z0-9_-]+)").matcher(head);
            if (m.find()) {
                charset = m.group(1);
            }
        }
        java.nio.charset.Charset cs = StandardCharsets.UTF_8;
        if (charset != null) {
            try {
                cs = java.nio.charset.Charset.forName(charset.equals("big5") ? "Big5-HKSCS" : charset);
            } catch (RuntimeException e) {
                cs = StandardCharsets.UTF_8;
            }
        }
        return new String(body, cs);
    }
}
