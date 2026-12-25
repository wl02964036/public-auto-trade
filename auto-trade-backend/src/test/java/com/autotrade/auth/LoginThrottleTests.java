package com.autotrade.auth;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.mock.web.MockHttpServletRequest;

class LoginThrottleTests {

    @Test
    void registrationsHaveASiteWideCapEvenFromManyIps() {
        LoginThrottle throttle = new LoginThrottle();
        for (int i = 0; i < LoginThrottle.MAX_REGISTRATIONS_TOTAL; i++) {
            assertThat(throttle.tooManyRegistrations("10.0.0." + i)).isFalse();
            throttle.recordRegistration("10.0.0." + i);
        }
        assertThat(throttle.tooManyRegistrations("10.9.9.9")).isTrue();
    }

    @Test
    void manyFakeIpsDoNotResetOtherCounters() {
        LoginThrottle throttle = new LoginThrottle();
        for (int i = 0; i < LoginThrottle.MAX_FAILURES_PER_IP; i++) {
            throttle.recordFailure("1.1.1.1");
        }
        for (int i = 0; i < LoginThrottle.MAX_TRACKED + 10; i++) {
            throttle.recordFailure("fake-" + i);
        }
        assertThat(throttle.tooManyFailures("1.1.1.1")).isTrue();
    }

    @Test
    void ignoresTrueClientIpAndLimitsLength() {
        MockHttpServletRequest r = new MockHttpServletRequest();
        r.setRemoteAddr("9.9.9.9");
        r.addHeader("True-Client-IP", "1.2.3.4");
        assertThat(ClientIp.of(r)).isEqualTo("9.9.9.9");

        MockHttpServletRequest cf = new MockHttpServletRequest();
        cf.addHeader("CF-Connecting-IP", "5.6.7.8");
        cf.addHeader("X-Forwarded-For", "1.1.1.1, 5.6.7.8");
        assertThat(ClientIp.of(cf)).isEqualTo("5.6.7.8");

        MockHttpServletRequest xff = new MockHttpServletRequest();
        xff.addHeader("X-Forwarded-For", "6.6.6.6, 7.7.7.7");
        assertThat(ClientIp.of(xff)).isEqualTo("7.7.7.7");

        HttpServletRequest longHeader = new MockHttpServletRequest() {
            {
                addHeader("CF-Connecting-IP", "x".repeat(500));
            }
        };
        assertThat(ClientIp.of(longHeader)).hasSize(64);
    }
}
