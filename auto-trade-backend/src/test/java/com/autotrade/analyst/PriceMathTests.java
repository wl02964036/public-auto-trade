package com.autotrade.analyst;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

class PriceMathTests {

    @Test
    void limitPricesFollowTickSizes() {
        // 環球晶 2026-10-14 收 208.5
        assertThat(PriceMath.limitUp(208.5, false)).isEqualTo(229.0);
        assertThat(PriceMath.limitDown(208.5, false)).isEqualTo(188.0);
        // 跨價位：105 漲停 115.5（0.5 跳）、跌停 94.5（0.1 跳）
        assertThat(PriceMath.limitUp(105, false)).isEqualTo(115.5);
        assertThat(PriceMath.limitDown(105, false)).isEqualTo(94.5);
        // 捨入後跨進上一價位：45.5 × 1.1 = 50.05 → 50.0
        assertThat(PriceMath.limitUp(45.5, false)).isEqualTo(50.0);
        // 千元以上 5 元一跳：995 漲停 1090（1094.5 向下取）
        assertThat(PriceMath.limitUp(995, false)).isEqualTo(1090.0);
        assertThat(PriceMath.limitDown(995, false)).isEqualTo(896.0);
    }

    @Test
    void etfsUseTheirOwnTickSizes() {
        assertThat(PriceMath.isEtf("0050")).isTrue();
        assertThat(PriceMath.limitUp(113, true)).isEqualTo(124.3);
        assertThat(PriceMath.limitDown(113, true)).isEqualTo(101.7);
        assertThat(PriceMath.limitUp(46, true)).isEqualTo(50.6);
    }

    @Test
    void netValueMatchesTheBrokerApp() {
        assertThat(SellCost.netValue("6488", 400, 208.5, 0.28, 1)).isEqualTo(83117);
        assertThat(SellCost.netValue("0050", 141, 113, 0.28, 1)).isEqualTo(15912);
        assertThat(SellCost.netValue("0050", 200, 113, 0.28, 1)).isEqualTo(22569);
    }

    @Test
    void weeklyAverageUsesTheLastCloseOfEachIsoWeek() {
        List<Levels.Day> days = new ArrayList<>();
        LocalDate d = LocalDate.of(2026, 1, 5); // 週一
        for (int w = 0; w < 25; w++) {
            for (int i = 0; i < 5; i++) {
                // 每週收盤 = 週數（週五的值），週間的值不影響週 MA
                days.add(new Levels.Day(d.plusDays(w * 7L + i), i == 4 ? w : 999, 1));
            }
        }
        // 最後 20 週 = 第 5～24 週，平均 14.5
        assertThat(Levels.weeklySma(days, 20)).isEqualTo(14.5);
        assertThat(Levels.weeklySma(days.subList(0, 50), 20)).isNull();
    }

    @Test
    void volumeZonesSplitAboveAndBelowTheLastClose() {
        List<Levels.Day> days = new ArrayList<>();
        LocalDate d = LocalDate.of(2026, 1, 1);
        days.add(new Levels.Day(d, 120, 5000)); // 上方大量 → 賣壓區
        days.add(new Levels.Day(d.plusDays(1), 90, 3000)); // 下方 → 支撐區
        days.add(new Levels.Day(d.plusDays(2), 100, 2000)); // 最新收盤
        var zones = Levels.volumeZones(days, 120, 2, 3);
        assertThat(zones.get("above")).singleElement().satisfies(z -> {
            assertThat(z.low()).isEqualTo(120.0);
            assertThat(z.share()).isEqualTo(50.0);
        });
        assertThat(zones.get("below")).singleElement().satisfies(z -> assertThat(z.share()).isEqualTo(30.0));
    }

    @Test
    void expectedRevenueMonthFollowsThePublishingDeadline() {
        assertThat(DataPackService.expectedRevenueMonth(LocalDate.of(2026, 10, 15))).isEqualTo("2026-09");
        assertThat(DataPackService.expectedRevenueMonth(LocalDate.of(2026, 10, 8))).isEqualTo("2026-08");
        assertThat(DataPackService.expectedRevenueMonth(LocalDate.of(2026, 1, 5))).isEqualTo("2025-11");
    }
}
