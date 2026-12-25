package com.autotrade.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;

import javax.net.ssl.SSLHandshakeException;

import org.junit.jupiter.api.Test;

class HttpMopsFetcherTests {

    @Test
    void handshakeFailuresAreRetriedButOtherErrorsAreNot() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        // 前兩次握手失敗、第三次成功
        String ok = HttpMopsFetcher.withHandshakeRetry(() -> {
            if (calls.incrementAndGet() < 3) {
                throw new SSLHandshakeException("Received fatal alert: handshake_failure");
            }
            return "ok";
        }, 3, 1);
        assertThat(ok).isEqualTo("ok");
        assertThat(calls).hasValue(3);

        // 一直握手失敗：試滿 3 次就放棄
        AtomicInteger always = new AtomicInteger();
        assertThatThrownBy(() -> HttpMopsFetcher.withHandshakeRetry(() -> {
            always.incrementAndGet();
            throw new SSLHandshakeException("handshake_failure");
        }, 3, 1)).isInstanceOf(SSLHandshakeException.class);
        assertThat(always).hasValue(3);

        // 其他連線錯誤不重試
        AtomicInteger other = new AtomicInteger();
        assertThatThrownBy(() -> HttpMopsFetcher.withHandshakeRetry(() -> {
            other.incrementAndGet();
            throw new IOException("connection reset");
        }, 3, 1)).isInstanceOf(IOException.class);
        assertThat(other).hasValue(1);
    }
}
