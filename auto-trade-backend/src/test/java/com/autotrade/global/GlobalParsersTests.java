package com.autotrade.global;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.autotrade.global.GlobalParsers.Parsed;

class GlobalParsersTests {

    /** 美東收盤的時間戳（09:30 開盤那一刻，Yahoo 日 K 的 timestamp 就是開盤時間） */
    static long session(String date) {
        return LocalDate.parse(date).atTime(13, 30).toEpochSecond(ZoneOffset.UTC); // 09:30 EDT
    }

    static Map<String, Object> yahoo(String symbol, long[] stamps, Double[] closes, Long liveStart, Long liveEnd) {
        Map<String, Object> meta = new HashMap<>();
        meta.put("symbol", symbol);
        meta.put("gmtoffset", -14400);
        if (liveStart != null) {
            meta.put("currentTradingPeriod", Map.of("regular", Map.of("start", liveStart, "end", liveEnd)));
        }
        List<Long> ts = new ArrayList<>();
        for (long s : stamps) {
            ts.add(s);
        }
        Map<String, Object> quote = new HashMap<>();
        quote.put("close", new ArrayList<>(Arrays.asList(closes)));
        Map<String, Object> result = new HashMap<>();
        result.put("meta", meta);
        result.put("timestamp", ts);
        result.put("indicators", Map.of("quote", List.of(quote)));
        Map<String, Object> chart = new HashMap<>();
        chart.put("result", List.of(result));
        chart.put("error", null);
        return Map.of("chart", chart);
    }

    @Test
    void yahooKeepsNullClosesAsPlaceholders() {
        // 09-22 收盤是 null（Yahoo 偶發），09-23 的漲跌% 不能拿 09-21 當基準
        var p = GlobalParsers.yahoo(yahoo("^SOX",
                new long[] { session("2026-09-21"), session("2026-09-22"), session("2026-09-23") },
                new Double[] { 12000.0, null, 12300.0 }, null, null), "^SOX", Instant.now());
        assertThat(p.problem()).isNull();
        assertThat(p.bars()).hasSize(3);
        assertThat(p.bars().get(1).close()).isNull();
        assertThat(p.bars().get(2).changePct()).isNull();
    }

    @Test
    void yahooDropsTheSessionThatHasNotClosed() {
        long live = session("2026-10-14");
        var p = GlobalParsers.yahoo(yahoo("TSM",
                new long[] { session("2026-10-13"), live }, new Double[] { 300.0, 305.5 }, live, live + 23400),
                "TSM", Instant.ofEpochSecond(live + 3600));
        assertThat(p.bars()).extracting(GlobalParsers.Bar::date).containsExactly(LocalDate.parse("2026-10-13"));
    }

    @Test
    void yahooRejectsTheWrongSymbol() {
        var p = GlobalParsers.yahoo(yahoo("^IXIC", new long[] { session("2026-10-13") }, new Double[] { 1.0 }, null,
                null), "^SOX", Instant.now());
        assertThat(p.problem()).contains("代號不符");
    }

    @Test
    void fredJsonChecksTheEchoedRangeAndSkipsMissingValues() {
        LocalDate a = LocalDate.parse("2026-09-01");
        LocalDate b = LocalDate.parse("2026-09-10");
        Map<String, Object> ok = Map.of("observation_start", "2026-09-01", "observation_end", "2026-09-10",
                "observations", List.of(Map.of("date", "2026-09-04", "value", "4.10"),
                        Map.of("date", "2026-09-07", "value", "."), Map.of("date", "2026-09-08", "value", "4.141")));
        Parsed p = GlobalParsers.fredJson(ok, a, b);
        assertThat(p.problem()).isNull();
        assertThat(p.bars()).hasSize(2);
        assertThat(p.bars().get(1).close()).isEqualTo(4.14);

        Map<String, Object> wrong = Map.of("observation_start", "1776-07-04", "observation_end", "9999-12-31",
                "observations", List.of());
        assertThat(GlobalParsers.fredJson(wrong, a, b).problem()).contains("區間");
        assertThat(GlobalParsers.fredJson(Map.of("error_message", "Bad Request"), a, b).problem()).contains("Bad");
    }

    @Test
    void connectionErrorsNeverLeakTheKey() {
        Exception e = new RuntimeException("I/O error on GET request for \"https://x?series_id=A&api_key=abc123&b=1\"",
                new java.io.IOException("Connection reset; api_key=abc123"));
        assertThat(HttpGlobalClient.describe(e)).isEqualTo("IOException：Connection reset; api_key=***");
    }

    @Test
    void yahooFillsTheLastNullCloseFromMetaOnlyForTheSameDay() {
        Map<String, Object> payload = yahoo("^KS11",
                new long[] { session("2026-10-13"), session("2026-10-14") }, new Double[] { 6000.0, null }, null, null);
        @SuppressWarnings("unchecked")
        Map<String, Object> meta = (Map<String, Object>) ((List<Map<String, Object>>) ((Map<String, Object>) payload
                .get("chart")).get("result")).get(0).get("meta");
        meta.put("regularMarketPrice", 6060.0);
        meta.put("regularMarketTime", session("2026-10-14") + 6 * 3600);
        Parsed p = GlobalParsers.yahoo(payload, "^KS11", Instant.parse("2026-10-15T00:00:00Z"));
        assertThat(p.bars().get(1).close()).isEqualTo(6060.0);
        assertThat(p.bars().get(1).changePct()).isEqualTo(1.0);

        meta.put("regularMarketTime", session("2026-10-13"));
        assertThat(GlobalParsers.yahoo(payload, "^KS11", Instant.parse("2026-10-15T00:00:00Z")).bars().get(1).close())
                .isNull();
    }

    private static Map<String, Object> ecosRow(String item, String time, String value) {
        Map<String, Object> r = new HashMap<>();
        r.put("STAT_CODE", "802Y001");
        r.put("ITEM_CODE1", item);
        r.put("ITEM_NAME1", "KOSPI지수");
        r.put("TIME", time);
        r.put("DATA_VALUE", value);
        return r;
    }

    @Test
    void ecosParsesKospiAndChecksTheItem() {
        LocalDate a = LocalDate.parse("2026-10-01");
        LocalDate b = LocalDate.parse("2026-10-15");
        // 實際回應（2026-10-12～14）
        Map<String, Object> ok = Map.of("StatisticSearch", Map.of("list_total_count", 3, "row",
                List.of(ecosRow("0001000", "20261012", "6384.24"), ecosRow("0001000", "20261013", "6035.35"),
                        ecosRow("0001000", "20261014", "6008.81"))));
        Parsed p = GlobalParsers.ecos(ok, "0001000", a, b);
        assertThat(p.problem()).isNull();
        assertThat(p.bars()).hasSize(3);
        assertThat(p.bars().get(1).changePct()).isEqualTo(-5.46);
        assertThat(p.bars().get(2).close()).isEqualTo(6008.81);

        Map<String, Object> kosdaq = Map.of("StatisticSearch", Map.of("row",
                List.of(ecosRow("0089000", "20261014", "900"))));
        assertThat(GlobalParsers.ecos(kosdaq, "0001000", a, b).problem()).contains("項目");
        assertThat(GlobalParsers.ecos(Map.of("RESULT", Map.of("CODE", "INFO-200", "MESSAGE", "없음")), "0001000", a, b)
                .bars()).isEmpty();
        assertThat(GlobalParsers.ecos(Map.of("RESULT", Map.of("CODE", "ERROR-100", "MESSAGE", "key")), "0001000", a, b)
                .problem()).contains("ERROR-100");
    }

    @Test
    void ecosKeyInThePathIsMasked() {
        Exception e = new java.io.IOException("GET https://ecos.bok.or.kr/api/StatisticSearch/SECRET123/json/kr/1/10");
        assertThat(HttpGlobalClient.describe(e)).doesNotContain("SECRET123");
    }
}
