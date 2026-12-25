package com.autotrade.analyst;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;

class FinancialRowsTests {

    private static Map<String, Double> q(double revenue, double gross, double op, double net, double eps) {
        return Map.of("Revenue", revenue, "GrossProfit", gross, "OperatingIncome", op, "IncomeAfterTaxes", net,
                "EPS", eps);
    }

    @Test
    void marginsAndYoYFromSingleQuarters() {
        Map<LocalDate, Map<String, Double>> m = new TreeMap<>();
        // 2330 實際數字：2026 Q2 營收 12,703.8 億、毛利 8,603.1 億、EPS 27.25
        m.put(LocalDate.parse("2025-06-30"), q(9337e8, 5501e8, 4535e8, 3983e8, 15.36));
        m.put(LocalDate.parse("2026-03-31"), q(1134103440000.0, 751295421000.0, 658966142000.0, 572801304000.0, 22.08));
        m.put(LocalDate.parse("2026-06-30"), q(1270380250000.0, 860310695000.0, 766602651000.0, 706780923000.0, 27.25));
        List<Map<String, Object>> rows = DataPackService.quarterRows(m, 5);
        assertThat(rows).hasSize(3);
        Map<String, Object> r = rows.get(0);
        assertThat(r.get("quarter")).isEqualTo("2026Q2");
        assertThat(r.get("revenueYi")).isEqualTo(12703.8);
        assertThat(r.get("grossMarginPct")).isEqualTo(67.72);
        assertThat(r.get("operatingMarginPct")).isEqualTo(60.34);
        assertThat(r.get("epsYoYPct")).isEqualTo(77.41);
        assertThat(rows.get(1).get("epsYoYPct")).isNull();
    }

    @Test
    void cumulativeFourthQuarterIsTurnedIntoASingleQuarter() {
        Map<LocalDate, Map<String, Double>> m = new TreeMap<>();
        m.put(LocalDate.parse("2025-03-31"), q(100, 40, 20, 10, 1));
        m.put(LocalDate.parse("2025-06-30"), q(110, 44, 22, 11, 1.1));
        m.put(LocalDate.parse("2025-09-30"), q(120, 48, 24, 12, 1.2));
        m.put(LocalDate.parse("2025-12-31"), q(460, 184, 92, 46, 4.6)); // 全年累計
        Map<String, Object> q4 = DataPackService.quarterRows(m, 5).get(0);
        assertThat(q4.get("quarter")).isEqualTo("2025Q4");
        assertThat(q4.get("eps")).isEqualTo(1.3);
        assertThat(q4.get("grossMarginPct")).isEqualTo(40.0);
        assertThat(q4.get("q4Derived")).isEqualTo(true);

        // 單季的第 4 季（營收沒有超過前三季加總）原樣保留
        m.put(LocalDate.parse("2025-12-31"), q(130, 52, 26, 13, 1.3));
        assertThat(DataPackService.quarterRows(m, 5).get(0).get("q4Derived")).isNull();
    }
}
