package com.autotrade.analyst;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import com.autotrade.collect.FakeFinmindConfig;

/** AI 成績單（需要 PostgreSQL，CI 會提供） */
@SpringBootTest
@Import(FakeFinmindConfig.class)
class ScorecardServiceTests {

    @Autowired
    private ScorecardService service;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM ai_report");
        long r = jdbc.queryForObject("""
                INSERT INTO ai_report (kind, data_date, status, content, validation)
                VALUES ('POSTMARKET', DATE '2026-09-01', 'PUBLISHED', '{}'::jsonb, '[]'::jsonb) RETURNING id
                """, Long.class);
        Object[][] calls = {
                // action, confidence, outcome, trade_ret, active, pick
                { "BUY", 4, "WIN", 5.0, true, true },
                { "BUY", 4, "LOSS", -3.0, true, false },
                { "BUY", 2, "LOSS", -4.0, true, false },
                { "SELL", 3, "WIN", null, true, false },
                { "HOLD", 3, "FLAT", null, true, false },
                { "BUY", 5, "PENDING", null, true, false },
                { "BUY", 5, "WIN", 9.0, false, false }, // 被取代，不算
                { "WATCH", 3, "NA", null, true, false }, // 觀察不計分
        };
        int n = 0;
        for (Object[] c : calls) {
            // 每筆不同股票，避免被當成「連續相同的判斷」
            jdbc.update("""
                    INSERT INTO ai_call (report_id, stock_id, action, pick, data_date, base_close, horizon_days, confidence,
                        rationale, outcome, trade_ret, active)
                    VALUES (?, ?, ?, ?, DATE '2026-09-01', 100, 10, ?, '理由', ?, ?, ?)
                    """, r, "90" + (10 + n++), c[0], c[5], c[1], c[2], c[3], c[4]);
        }
    }

    private void call(String stock, String date, String action, String outcome) {
        long r = jdbc.queryForObject("""
                INSERT INTO ai_report (kind, data_date, status, content, validation)
                VALUES ('POSTMARKET', ?::date, 'PUBLISHED', '{}'::jsonb, '[]'::jsonb) RETURNING id
                """, Long.class, date);
        jdbc.update("""
                INSERT INTO ai_call (report_id, stock_id, action, pick, data_date, base_close, horizon_days, confidence,
                    rationale, outcome, active)
                VALUES (?, ?, ?, false, ?::date, 100, 5, 3, '理由', ?, true)
                """, r, stock, action, date, outcome);
    }

    @Test
    @SuppressWarnings("unchecked")
    void repeatedSameCallsCountOnceIncludingRepricedBuys() {
        jdbc.update("DELETE FROM ai_report");
        // 環球晶每天都說賣出：只算第一次；中間換成續抱再改回賣出，算新的一次；隔超過 10 天也算新的一次
        call("6488", "2026-11-02", "SELL", "WIN");
        call("6488", "2026-11-03", "SELL", "WIN");
        call("6488", "2026-11-04", "SELL", "LOSS");
        call("6488", "2026-11-05", "HOLD", "LOSS");
        call("6488", "2026-11-06", "SELL", "LOSS");
        call("6488", "2026-11-20", "SELL", "WIN");
        // 同一批補倉換價重掛：只算第一次；中間換成續抱再買，算新的一批
        call("0050", "2026-11-02", "BUY", "WIN");
        call("0050", "2026-11-03", "BUY", "LOSS");
        call("0050", "2026-11-04", "HOLD", "FLAT");
        call("0050", "2026-11-05", "BUY", "LOSS");
        Map<String, Object> calls = (Map<String, Object>) service.scorecard(-1).get("calls");
        Map<String, Object> total = (Map<String, Object>) calls.get("total");
        assertThat(((Number) total.get("decided")).intValue()).isEqualTo(7);
        List<Map<String, Object>> byAction = (List<Map<String, Object>>) calls.get("byAction");
        assertThat(byAction).filteredOn(m -> "SELL".equals(m.get("key"))).singleElement()
                .satisfies(m -> {
                    assertThat(((Number) m.get("win")).intValue()).isEqualTo(2);
                    assertThat(((Number) m.get("loss")).intValue()).isEqualTo(1);
                });
        assertThat(byAction).filteredOn(m -> "BUY".equals(m.get("key"))).singleElement()
                .satisfies(m -> {
                    assertThat(((Number) m.get("decided")).intValue()).isEqualTo(2);
                    assertThat(((Number) m.get("win")).intValue()).isEqualTo(1); // 11/2 那筆，不是 11/3 重掛的
                });
    }

    @Test
    @SuppressWarnings("unchecked")
    void winRateIsWinsOverDecidedWinsAndLosses() {
        Map<String, Object> s = service.scorecard(-1);
        Map<String, Object> calls = (Map<String, Object>) s.get("calls");
        Map<String, Object> total = (Map<String, Object>) calls.get("total");
        assertThat(((Number) total.get("decided")).intValue()).isEqualTo(5);
        assertThat(((Number) total.get("pending")).intValue()).isEqualTo(1);
        assertThat(total.get("winRate")).isEqualTo(50.0); // 2 對 2 錯
        List<Map<String, Object>> byConfidence = (List<Map<String, Object>>) calls.get("byConfidence");
        assertThat(byConfidence).filteredOn(m -> ((Number) m.get("key")).intValue() == 4).singleElement()
                .satisfies(m -> assertThat(m.get("winRate")).isEqualTo(50.0));
        Map<String, Object> picks = (Map<String, Object>) calls.get("picks");
        assertThat(picks.get("winRate")).isEqualTo(100.0);
        assertThat((List<?>) calls.get("recent")).hasSize(5);
        assertThat(((Map<String, Object>) s.get("sim")).get("opened")).isEqualTo(false);
    }

    @Test
    @SuppressWarnings("unchecked")
    void longTermScoreIsSeparateAndWaitsForEnoughDays() {
        // 只給成績單頁：scorecard()（週報資料包會讀）裡不能有
        assertThat(service.scorecard(-1)).doesNotContainKey("longTerm");
        Map<String, Object> lt = service.longTerm();
        List<Map<String, Object>> horizons = (List<Map<String, Object>>) lt.get("horizons");
        assertThat(horizons).extracting(h -> h.get("days")).containsExactly(60, 120);
        List<Map<String, Object>> groups = (List<Map<String, Object>>) horizons.get(0).get("groups");
        // 測試資料沒有股價：6 筆計分判斷都還在等（被取代、觀察不算）
        assertThat(groups).filteredOn(g -> "SATELLITE".equals(g.get("key"))).singleElement()
                .satisfies(g -> {
                    assertThat(g.get("pending")).isEqualTo(6);
                    assertThat(g.get("decided")).isEqualTo(0);
                    assertThat(g.get("oldestPending")).isEqualTo("2026-09-01");
                });
    }

    @Test
    void longTermSummaryCountsDirectionAndExcessOverTheBenchmark() {
        var d = java.time.LocalDate.of(2026, 11, 2);
        List<ScorecardService.LongRow> rows = List.of(
                new ScorecardService.LongRow("CORE", "BUY", "0050", d, 8.0, 8.0), // 對，0050 本身不跟自己比
                new ScorecardService.LongRow("CORE", "HOLD", "0050", d, -5.0, -5.0), // 錯
                new ScorecardService.LongRow("CORE", "BUY", "0050", d, null, null), // 還在等
                new ScorecardService.LongRow("SATELLITE", "SELL", "6488", d, -10.0, 2.0), // 對、跑贏 0050
                new ScorecardService.LongRow("SATELLITE", "SELL", "2379", d, 12.0, 4.0)); // 錯、輸 0050
        Map<String, Object> core = ScorecardService.summarize("CORE", rows);
        assertThat(core.get("win")).isEqualTo(1);
        assertThat(core.get("loss")).isEqualTo(1);
        assertThat(core.get("pending")).isEqualTo(1);
        assertThat(core.get("relWin")).isEqualTo(0);
        assertThat(core.get("avgRet")).isEqualTo(1.5);
        Map<String, Object> sat = ScorecardService.summarize("SATELLITE", rows);
        assertThat(sat.get("winRate")).isEqualTo(50.0);
        assertThat(sat.get("relWin")).isEqualTo(1);
        assertThat(sat.get("relLoss")).isEqualTo(1);
        assertThat(sat.get("avgExcess")).isEqualTo(-2.0);
    }

    @Test
    void raceAgainstTheBenchmarkHasDrawdownAndBeatDays() {
        // 30 萬：漲到 33 萬、跌到 29.7 萬（從高點 -10%）、收 31.5 萬；0050 一路 30 萬 → 30.3 萬
        List<long[]> nav = List.of(new long[] { 300_000, 300_000 }, new long[] { 330_000, 301_000 },
                new long[] { 297_000, 302_000 }, new long[] { 315_000, 303_000 });
        Map<String, Object> m = ScorecardService.race(nav, 300_000);
        assertThat(m.get("returnPct")).isEqualTo(5.0);
        assertThat(m.get("benchmarkReturnPct")).isEqualTo(1.0);
        assertThat(m.get("maxDrawdownPct")).isEqualTo(-10.0);
        assertThat(m.get("benchmarkMaxDrawdownPct")).isEqualTo(0.0);
        assertThat(m.get("comparedDays")).isEqualTo(3);
        assertThat(m.get("beatDays")).isEqualTo(2);
    }
}
