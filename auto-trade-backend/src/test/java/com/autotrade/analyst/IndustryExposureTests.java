package com.autotrade.analyst;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class IndustryExposureTests {

    @Test
    @SuppressWarnings("unchecked")
    void sumsByIndustryWithEtfSeparateAndSatelliteShare() {
        Map<String, Object> e = IndustryExposure.of(List.of(
                new IndustryExposure.Position("0050", "元大台灣50", null, 40_000),
                new IndustryExposure.Position("6488", "環球晶", "半導體業", 30_000),
                new IndustryExposure.Position("5347", "世界先進", "半導體業", 10_000),
                new IndustryExposure.Position("2059", "川湖", "電腦及週邊設備業", 10_000)), 10_000L);
        assertThat(e.get("total")).isEqualTo(100_000L);
        assertThat(e.get("cashPct")).isEqualTo(10.0);
        List<Map<String, Object>> items = (List<Map<String, Object>>) e.get("items");
        assertThat(items).extracting(m -> m.get("industry")).containsExactly("ETF", "半導體業", "電腦及週邊設備業");
        assertThat(items.get(0).get("satellitePct")).isNull();
        assertThat(items.get(1).get("pct")).isEqualTo(40.0);
        assertThat(items.get(1).get("satellitePct")).isEqualTo(80.0); // 40,000 / 非 ETF 50,000
        assertThat((List<String>) items.get(1).get("stocks")).containsExactly("6488 環球晶", "5347 世界先進");
    }

    @Test
    @SuppressWarnings("unchecked")
    void mergesTheSameIndustryWrittenDifferently() {
        assertThat(IndustryExposure.normalize("半導體業、電子工業")).isEqualTo("半導體業");
        assertThat(IndustryExposure.normalize("電子工業、電子零組件業")).isEqualTo("電子零組件業");
        assertThat(IndustryExposure.normalize("電子零組件業、電子工業")).isEqualTo("電子零組件業");
        assertThat(IndustryExposure.normalize("其他電子業、半導體業、電子工業")).isEqualTo("半導體業");
        assertThat(IndustryExposure.normalize("其他電子類")).isEqualTo("其他電子業");
        assertThat(IndustryExposure.normalize("電子工業")).isEqualTo("電子工業");
        assertThat(IndustryExposure.normalize(" ")).isEqualTo(IndustryExposure.UNKNOWN);
        Map<String, Object> e = IndustryExposure.of(List.of(
                new IndustryExposure.Position("2330", "台積電", "半導體業、電子工業", 30_000),
                new IndustryExposure.Position("6488", "環球晶", "半導體業", 20_000)), 50_000L);
        List<Map<String, Object>> items = (List<Map<String, Object>>) e.get("items");
        assertThat(items).hasSize(1);
        assertThat(items.get(0).get("industry")).isEqualTo("半導體業");
        assertThat(items.get(0).get("pct")).isEqualTo(50.0);
    }
}
