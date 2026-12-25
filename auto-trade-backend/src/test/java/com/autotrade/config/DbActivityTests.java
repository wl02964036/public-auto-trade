package com.autotrade.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class DbActivityTests {

    /** 可以撥的時鐘 */
    static final class TestClock extends Clock {
        Instant now = Instant.parse("2026-10-20T00:00:00Z");

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    @Test
    void staysActiveForTheLongestWindowThenSleeps() {
        TestClock clock = new TestClock();
        DbActivity a = new DbActivity(clock);
        assertThat(a.active()).isFalse();
        a.wake(Duration.ofMinutes(10));
        a.wake(Duration.ofMinutes(2)); // 比較短的不會縮短
        clock.now = clock.now.plus(Duration.ofMinutes(9));
        assertThat(a.active()).isTrue();
        clock.now = clock.now.plus(Duration.ofMinutes(2));
        assertThat(a.active()).isFalse();
    }

    @Test
    void uptimePingDoesNotWakeButApiRequestsDo() throws Exception {
        TestClock clock = new TestClock();
        DbActivity a = new DbActivity(clock);
        DbActivityFilter f = new DbActivityFilter(a);
        f.doFilter(new MockHttpServletRequest("GET", "/api/health"), new MockHttpServletResponse(), new MockFilterChain());
        f.doFilter(new MockHttpServletRequest("OPTIONS", "/api/admin/jobs"), new MockHttpServletResponse(),
                new MockFilterChain());
        assertThat(a.active()).isFalse();
        f.doFilter(new MockHttpServletRequest("GET", "/api/admin/jobs"), new MockHttpServletResponse(),
                new MockFilterChain());
        assertThat(a.active()).isTrue();
    }
}
