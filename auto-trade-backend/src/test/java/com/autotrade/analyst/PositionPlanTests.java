package com.autotrade.analyst;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/** 分批計畫：一般個股 4 批、14 天；核心補倉（大盤 ETF）6 批、60 天 */
class PositionPlanTests {

    private static Map<String, Object> plan(int tranches, String since) {
        List<Object> list = new ArrayList<>();
        for (int i = 0; i < tranches; i++) {
            list.add(Map.of("shares", 10, "price", 100.0));
        }
        return Map.of("totalShares", 10 * tranches, "since", since, "tranches", list);
    }

    @Test
    void corePlansMayRunLongerWithMoreTranches() {
        LocalDate d = LocalDate.parse("2026-11-09");
        PositionPlan core = PositionPlan.parse("0050", plan(6, "2026-10-01"), 85.0, true, d);
        assertThat(core.tranches()).hasSize(6);
        assertThatThrownBy(() -> PositionPlan.parse("0050", plan(7, "2026-11-09"), 85.0, true, d))
                .hasMessageContaining("1～6 批");
        assertThatThrownBy(() -> PositionPlan.parse("0050", plan(2, "2026-09-01"), 85.0, true, d))
                .hasMessageContaining("60 天");
        // 一般個股照舊
        assertThatThrownBy(() -> PositionPlan.parse("2330", plan(5, "2026-11-09"), 85.0, false, d))
                .hasMessageContaining("1～4 批");
        assertThatThrownBy(() -> PositionPlan.parse("2330", plan(2, "2026-10-20"), 85.0, false, d))
                .hasMessageContaining("14 天");
    }
}
