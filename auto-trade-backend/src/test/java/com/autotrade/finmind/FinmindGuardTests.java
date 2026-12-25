package com.autotrade.finmind;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

class FinmindGuardTests {

    private static final class MutableClock extends Clock {
        Instant now = Instant.parse("2026-10-12T14:00:00Z");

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

    private final MutableClock clock = new MutableClock();
    private final FinmindGuard guard = new FinmindGuard(Duration.ofHours(1), Duration.ofMinutes(15), clock, null);

    @Test
    void quotaExceededPausesAllCallsForTheCooldown() {
        guard.recordQuotaExceeded();
        assertThatThrownBy(guard::checkAllowed)
                .isInstanceOfSatisfying(FinmindException.class, e -> assertThat(e.isPaused()).isTrue());

        clock.now = clock.now.plus(Duration.ofMinutes(59));
        assertThat(guard.currentPause()).isNotNull();
        clock.now = clock.now.plus(Duration.ofMinutes(1));
        assertThat(guard.currentPause()).isNull();
        guard.checkAllowed();
    }

    @Test
    void threeConsecutiveErrorsPauseButASuccessResetsTheCount() {
        guard.recordError("a");
        guard.recordError("b");
        guard.recordSuccess();
        guard.recordError("c");
        guard.recordError("d");
        assertThat(guard.currentPause()).isNull();
        guard.recordError("e");
        assertThat(guard.currentPause()).isNotNull();
        assertThat(guard.currentPause().until()).isEqualTo(clock.now.plus(Duration.ofMinutes(15)));
    }

    @Test
    void ipBanAndBadTokenPauseImmediately() {
        guard.recordFailure(new FinmindException(403, "FinMind HTTP 403 (TaiwanStockPrice) {\"msg\":\"ip banned\"}"));
        assertThat(guard.currentPause().until()).isEqualTo(clock.now.plus(Duration.ofMinutes(35)));

        clock.now = clock.now.plus(Duration.ofMinutes(36));
        assertThat(guard.currentPause()).isNull();
        guard.recordFailure(new FinmindException(400, "FinMind HTTP 400 (X) TokenLevelTooLow"));
        assertThat(guard.currentPause().until()).isEqualTo(clock.now.plus(Duration.ofHours(1)));
    }
}
