package com.autotrade.collect;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

class GapPlannerTests {

    private static LocalDate d(String s) {
        return LocalDate.parse(s);
    }

    @Test
    void nothingMissingMeansNoRequest() {
        List<LocalDate> expected = List.of(d("2026-01-05"), d("2026-01-06"));
        assertThat(GapPlanner.plan(expected, Set.copyOf(expected), 730)).isEmpty();
    }

    @Test
    void gapsAreMergedIntoOneRangeWithinTheMaxSpan() {
        List<LocalDate> expected = List.of(d("2026-01-05"), d("2026-01-06"), d("2026-01-07"), d("2026-03-02"));
        var ranges = GapPlanner.plan(expected, Set.of(d("2026-01-06")), 730);
        assertThat(ranges).hasSize(1);
        assertThat(ranges.get(0).start()).isEqualTo(d("2026-01-05"));
        assertThat(ranges.get(0).end()).isEqualTo(d("2026-03-02"));
        assertThat(ranges.get(0).missingDays()).isEqualTo(3);
    }

    @Test
    void longGapsAreSplitByTheMaxSpan() {
        List<LocalDate> expected = List.of(d("2024-01-02"), d("2024-12-30"), d("2025-01-02"), d("2026-01-05"));
        var ranges = GapPlanner.plan(expected, Set.of(), 365);
        assertThat(ranges).extracting(GapPlanner.Range::toString)
                .containsExactly("2024-01-02~2024-12-30", "2025-01-02", "2026-01-05");
    }

    @Test
    void revenueMonthsOnlyIncludeMonthsAlreadyPublished() {
        // 10/13：9 月營收在 10/10 前公布，應該要有
        List<YearMonth> months = HistoryBackfillJob.expectedRevenueMonths(d("2026-10-13"));
        assertThat(months.get(0)).isEqualTo(YearMonth.of(2024, 10));
        assertThat(months.get(months.size() - 1)).isEqualTo(YearMonth.of(2026, 9));
        // 10/05：9 月營收可能還沒公布，只期待到 8 月
        months = HistoryBackfillJob.expectedRevenueMonths(d("2026-10-05"));
        assertThat(months.get(months.size() - 1)).isEqualTo(YearMonth.of(2026, 8));
    }
}
