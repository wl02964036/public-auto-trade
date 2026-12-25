package com.autotrade.screen;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.autotrade.screen.StockSeries.Bar;
import com.autotrade.screen.StockSeries.Dividend;

class StockSeriesTests {

    private static Bar bar(String d, double close, Double change) {
        return new Bar(LocalDate.parse(d), close, close, close, close, change);
    }

    @Test
    void adjustsPricesBeforeTheExDividendDate() {
        // 2330 實際資料：06-10 收盤 2255；06-11 除息（參考價 2248.99），收盤 2250，FinMind 漲跌給 0
        StockSeries s = new StockSeries(List.of(
                bar("2026-06-09", 2305, 10.0),
                bar("2026-06-10", 2255, -50.0),
                bar("2026-06-11", 2250, 0.0),
                bar("2026-06-12", 2310, 60.0)),
                List.of(new Dividend(LocalDate.parse("2026-06-11"), 2255, 2248.99)));

        double factor = 2248.99 / 2255;
        assertThat(s.close(0)).isCloseTo(2305 * factor, within(1e-9));
        assertThat(s.close(1)).isCloseTo(2248.99, within(1e-9));
        assertThat(s.close(2)).isEqualTo(2250); // 除息日當天與之後不變
        assertThat(s.continuous(0, 3)).isTrue();
    }

    @Test
    void jumpsWithoutAnEventUseTheReferencePrice() {
        // 例如減資：價格腰斬、漲跌給 0 → 參考價 = 收盤 − 漲跌 = 50，係數 50 ÷ 100
        StockSeries s = new StockSeries(List.of(
                bar("2026-06-09", 100, 0.0),
                bar("2026-06-10", 50, 0.0),
                bar("2026-06-11", 51, 1.0)), List.of());
        assertThat(s.continuous(0, 2)).isTrue();
        assertThat(s.close(0)).isCloseTo(50, within(1e-9));
        assertThat(s.impliedDates()).containsExactly(LocalDate.parse("2026-06-10"));
    }

    @Test
    void parValueChangesAreAdjusted() {
        // 5904：07-29 收盤 720，停止交易後 08-10 以參考價 72 恢復交易
        StockSeries s = new StockSeries(List.of(
                bar("2026-07-29", 720, 41.0),
                bar("2026-08-10", 79.2, 7.2)),
                List.of(new Dividend(LocalDate.parse("2026-08-10"), 720, 72)), calendar("2026-07-29", "2026-07-30",
                        "2026-07-31", "2026-08-03", "2026-08-10"));
        assertThat(s.continuous(0, 1)).isTrue();
        assertThat(s.close(0)).isCloseTo(72, within(1e-9));
    }

    @Test
    void exDatesOnClosedDaysAreMatched() {
        // 2891：除息日 2026-07-10 休市，07-09 收盤 69.9 → 07-13 收盤 66.5
        StockSeries s = new StockSeries(List.of(
                bar("2026-07-09", 69.9, -1.4),
                bar("2026-07-13", 66.5, -0.9)),
                List.of(new Dividend(LocalDate.parse("2026-07-10"), 69.9, 67.39)));
        assertThat(s.continuous(0, 1)).isTrue();
        assertThat(s.close(0)).isCloseTo(67.39, within(1e-9));
    }

    @Test
    void noTradeDaysAreSkippedNotBroken() {
        // 2317：07-30 FinMind 給 0 價（不寫入），07-31 漲跌給 0
        var cal = calendar("2025-07-29", "2025-07-30", "2025-07-31");
        List<Bar> bars = List.of(bar("2025-07-29", 171.5, -4.5), bar("2025-07-31", 178, 0.0));
        StockSeries s = new StockSeries(bars, List.of(), cal);
        assertThat(s.continuous(0, 1)).isTrue();
        assertThat(s.close(0)).isEqualTo(171.5);
        assertThat(StockSeries.jumps(bars, List.of(), cal)).isEmpty();
    }

    @Test
    void missingDaysWithAMismatchedChangeBreakTheSeries() {
        // 中間缺資料、漲跌又對不上：參考價不可信，不猜
        var cal = calendar("2026-06-09", "2026-06-10", "2026-06-11");
        List<Bar> bars = List.of(bar("2026-06-09", 100, 0.0), bar("2026-06-11", 90, 3.0));
        StockSeries s = new StockSeries(bars, List.of(), cal);
        assertThat(s.continuous(0, 1)).isFalse();
        assertThat(StockSeries.jumps(bars, List.of(), cal)).singleElement()
                .satisfies(j -> assertThat(j.implied()).isFalse());
    }

    @Test
    void emergingMarketRowsAreDropped() {
        // 7769 上市前（興櫃）的資料：開盤 1302.43 不在升降單位上
        List<Bar> bars = List.of(
                new Bar(LocalDate.parse("2025-06-25"), 1302.43, 1315, 1290, 1315, 2.45),
                new Bar(LocalDate.parse("2025-07-11"), 1345, 1385, 1320, 1350, 5.0),
                new Bar(LocalDate.parse("2025-07-14"), 41.25, 41.25, 40.3, 40.7, 0.0));
        assertThat(StockSeries.listedOnly(bars)).extracting(Bar::date)
                .containsExactly(LocalDate.parse("2025-07-11"), LocalDate.parse("2025-07-14"));
    }

    private static java.util.TreeSet<LocalDate> calendar(String... days) {
        java.util.TreeSet<LocalDate> out = new java.util.TreeSet<>();
        for (String d : days) {
            out.add(LocalDate.parse(d));
        }
        return out;
    }

    @Test
    void dividendsThatDoNotMatchThePreviousCloseBreakTheSeries() {
        StockSeries s = new StockSeries(List.of(
                bar("2026-06-10", 2255, 0.0),
                bar("2026-06-11", 2250, 0.0)),
                List.of(new Dividend(LocalDate.parse("2026-06-11"), 2300, 2293)));
        assertThat(s.continuous(0, 1)).isFalse();
    }

    @Test
    void floorIndexFindsTheLastDayOnOrBefore() {
        StockSeries s = new StockSeries(List.of(bar("2026-06-10", 1, null), bar("2026-06-12", 1, null)), List.of());
        assertThat(s.floorIndex(LocalDate.parse("2026-06-11"))).isZero();
        assertThat(s.floorIndex(LocalDate.parse("2026-06-12"))).isEqualTo(1);
        assertThat(s.floorIndex(LocalDate.parse("2026-06-01"))).isEqualTo(-1);
    }
}
