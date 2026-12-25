package com.autotrade.analyst;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

class FuturesNightPackTests {

    @Test
    void zeroChangeFromTheSourceIsTreatedAsMissing() {
        // 2026-11-27 那盤：收 39,492、資料源給的漲跌是 0.00
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("close", new BigDecimal("39492.00"));
        m.put("change", new BigDecimal("0.00"));
        m.put("changePct", new BigDecimal("0.00"));
        DataPackService.zeroChangeIsMissing(m);
        assertThat(m.get("change")).isNull();
        assertThat(m.get("changePct")).isNull();
        assertThat((String) m.get("note")).contains("無資料");

        Map<String, Object> real = new LinkedHashMap<>();
        real.put("change", new BigDecimal("-197.00"));
        real.put("changePct", new BigDecimal("-0.50"));
        DataPackService.zeroChangeIsMissing(real);
        assertThat(real.get("changePct")).isEqualTo(new BigDecimal("-0.50"));
        assertThat(real).doesNotContainKey("note");
    }
}
