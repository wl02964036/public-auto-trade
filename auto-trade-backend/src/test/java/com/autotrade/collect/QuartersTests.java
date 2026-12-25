package com.autotrade.collect;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;

class QuartersTests {

    private static LocalDate d(String s) {
        return LocalDate.parse(s);
    }

    @Test
    void lastEndedQuarter() {
        assertThat(Quarters.lastEnded(d("2026-10-15"))).isEqualTo(d("2026-09-30"));
        assertThat(Quarters.lastEnded(d("2026-10-01"))).isEqualTo(d("2026-09-30"));
        assertThat(Quarters.lastEnded(d("2026-09-30"))).isEqualTo(d("2026-06-30"));
        assertThat(Quarters.lastEnded(d("2027-01-05"))).isEqualTo(d("2026-12-31"));
    }

    @Test
    void expectedQuarterFollowsTheFilingDeadlines() {
        assertThat(Quarters.expected(d("2026-10-15"))).isEqualTo(d("2026-06-30"));
        assertThat(Quarters.expected(d("2026-11-15"))).isEqualTo(d("2026-06-30"));
        assertThat(Quarters.expected(d("2026-11-16"))).isEqualTo(d("2026-09-30"));
        assertThat(Quarters.expected(d("2027-03-31"))).isEqualTo(d("2026-09-30"));
        assertThat(Quarters.expected(d("2027-04-02"))).isEqualTo(d("2026-12-31"));
        assertThat(Quarters.expected(d("2027-05-17"))).isEqualTo(d("2027-03-31"));
        assertThat(Quarters.expected(d("2027-08-16"))).isEqualTo(d("2027-06-30"));
    }

    @Test
    void labels() {
        assertThat(Quarters.label(d("2026-06-30"))).isEqualTo("2026Q2");
        assertThat(Quarters.previous(d("2026-03-31"))).isEqualTo(d("2025-12-31"));
        assertThat(Quarters.previous(d("2026-09-30"))).isEqualTo(d("2026-06-30"));
        assertThat(MarketCollector.isQuarterEnd(d("2026-06-30"))).isTrue();
        assertThat(MarketCollector.isQuarterEnd(d("2026-06-29"))).isFalse();
    }
}
