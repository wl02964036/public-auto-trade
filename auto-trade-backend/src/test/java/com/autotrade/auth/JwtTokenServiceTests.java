package com.autotrade.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import org.junit.jupiter.api.Test;

/** 登入憑證到期時間：最長 24 小時，且每天台灣時間 04:00 一律到期 */
class JwtTokenServiceTests {

    private static final ZoneId TAIPEI = ZoneId.of("Asia/Taipei");
    private static final Duration DAY = Duration.ofHours(24);
    private static final LocalTime FOUR_AM = LocalTime.of(4, 0);

    private static Instant taipei(int day, int hour, int minute) {
        return ZonedDateTime.of(2026, 10, day, hour, minute, 0, 0, TAIPEI).toInstant();
    }

    @Test
    void eveningLoginExpiresAtNextFourAm() {
        assertThat(JwtTokenService.expiryFor(taipei(11, 21, 0), DAY, FOUR_AM, TAIPEI)).isEqualTo(taipei(12, 4, 0));
    }

    @Test
    void earlyMorningLoginExpiresSameDayFourAm() {
        assertThat(JwtTokenService.expiryFor(taipei(12, 2, 30), DAY, FOUR_AM, TAIPEI)).isEqualTo(taipei(12, 4, 0));
    }

    @Test
    void loginRightAtFourAmLastsUntilNextDay() {
        assertThat(JwtTokenService.expiryFor(taipei(12, 4, 0), DAY, FOUR_AM, TAIPEI)).isEqualTo(taipei(13, 4, 0));
    }

    @Test
    void shorterMaxTtlWins() {
        assertThat(JwtTokenService.expiryFor(taipei(11, 21, 0), Duration.ofHours(2), FOUR_AM, TAIPEI))
                .isEqualTo(taipei(11, 23, 0));
    }
}
