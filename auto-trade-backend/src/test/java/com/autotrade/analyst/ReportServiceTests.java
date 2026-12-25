package com.autotrade.analyst;

import static com.autotrade.analyst.ReportService.obj;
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

/** AI 報告的程式驗證（需要 PostgreSQL，CI 會提供） */
@SpringBootTest
@Import(FakeFinmindConfig.class)
class ReportServiceTests {

    @Autowired
    private ReportService service;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private AnalystRepository analyst;

    private Map<String, Object> pack;

    private static Map<String, Object> stock(String id, double close, double up, double down, boolean ok,
            Integer held) {
        Map<String, Object> s = obj("stockId", id, "close", close, "nextLimitUp", up, "nextLimitDown", down,
                "canSuggestBuy", ok, "missing", ok ? List.of() : List.of("三大法人"));
        if (held != null) {
            s.put("holding", obj("shares", held));
        }
        return s;
    }

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM ai_lesson");
        jdbc.update("DELETE FROM ai_report");
        pack = obj("dataDate", "2026-10-14", "portfolio", obj("available", 20000),
                "stocks", List.of(stock("6488", 208.5, 229, 188, true, 400), stock("2379", 211, 232, 190, false, 52),
                        stock("2330", 1500, 1650, 1350, true, null), stock("2454", 1000, 1100, 900, true, null),
                        stock("2603", 200, 220, 180, true, null)));
    }

    private static Map<String, Object> call(Object... kv) {
        Map<String, Object> c = obj("horizonDays", 10, "confidence", 3, "rationale", "理由");
        c.putAll(obj(kv));
        return c;
    }

    private Map<String, Object> report(List<Object> calls) {
        return obj("kind", "POSTMARKET", "dataDate", "2026-10-14", "headline", "測試", "model", "test",
                "calls", calls);
    }

    @Test
    void invalidCallsAreDroppedWithReasons() {
        ReportService.Stored r = service.store(report(List.of(
                call("stockId", "6488", "action", "ADD", "entryPrice", 199.0, "stopPrice", 188.0,
                        "targetPrice", 225.0, "shares", 50, "plan", plan(50, tranche(50, 199.0))),
                call("stockId", "2379", "action", "BUY", "entryPrice", 200.0, "stopPrice", 190.0, "shares", 10),
                call("stockId", "6488", "action", "HOLD"),
                call("stockId", "2330", "action", "BUY", "entryPrice", 1500.5, "stopPrice", 1400.0, "shares", 1),
                call("stockId", "2454", "action", "HOLD"),
                call("stockId", "2603", "action", "WATCH", "conditions", "回到週 MA20", "entryPrice", 190.0))),
                pack);
        assertThat(r.status()).isEqualTo("PUBLISHED");
        assertThat(r.calls()).isEqualTo(2);
        assertThat(r.problems()).hasSize(5);
        assertThat(String.join("\n", r.problems())).contains("資料不齊全", "重複", "跳動單位", "沒有持股", "已拿掉");
        assertThat(jdbc.queryForObject("SELECT entry_price FROM ai_call WHERE stock_id = '2603'", Double.class))
                .isNull();
    }

    @Test
    void buysMustFitTheBudgetAndLimits() {
        ReportService.Stored r = service.store(report(List.of(
                // 這次買 50 股，另外預留 25 股在 195：預留合計約 14,880
                call("stockId", "2603", "action", "BUY", "entryPrice", 200.0, "stopPrice", 190.0, "shares", 50,
                        "plan", plan(75, tranche(50, 200.0), tranche(25, 195.0))),
                call("stockId", "2454", "action", "BUY", "entryPrice", 1000.0, "stopPrice", 950.0, "shares", 6,
                        "plan", plan(6, tranche(6, 1000.0))),
                call("stockId", "2330", "action", "BUY", "entryPrice", 1700.0, "stopPrice", 1600.0, "shares", 1,
                        "plan", plan(1, tranche(1, 1700.0))))),
                pack);
        assertThat(r.calls()).isEqualTo(1);
        assertThat(String.join("\n", r.problems())).contains("分批計畫預留合計", "超過可投入", "漲跌停");
    }

    @Test
    void aMislabelledDailyPickKeepsTheCallAndDropsOnlyTheLabel() {
        // 自選股裡的股票標成每日選股：買進與分批計畫保留，只拿掉每日選股的標記
        ReportService.Stored r = service.store(report(List.of(
                call("stockId", "2603", "action", "BUY", "pick", true, "entryPrice", 200.0, "stopPrice", 190.0,
                        "shares", 10, "plan", plan(10, tranche(10, 200.0))))),
                pack);
        assertThat(r.calls()).isEqualTo(1);
        assertThat(r.problems()).singleElement().asString().contains("不算每日選股，已改成一般判斷");
        assertThat(jdbc.queryForObject("SELECT pick FROM ai_call WHERE stock_id = '2603'", Boolean.class)).isFalse();
        assertThat(analyst.latestPlans()).extracting(p -> p.get("stockId")).containsExactly("2603");
    }

    @Test
    @SuppressWarnings("unchecked")
    void callsRememberTheHoldingAndAverageCostWhenTheReportWasWritten() {
        ((Map<String, Object>) ((List<Map<String, Object>>) pack.get("stocks")).get(0).get("holding")).put("cost", 80000);
        service.store(report(List.of(call("stockId", "6488", "action", "HOLD"),
                call("stockId", "2603", "action", "WATCH", "conditions", "回到週 MA20"))), pack);
        assertThat(jdbc.queryForMap("SELECT held_shares, avg_cost FROM ai_call WHERE stock_id = '6488'"))
                .containsEntry("held_shares", 400L)
                .hasEntrySatisfying("avg_cost", v -> assertThat((java.math.BigDecimal) v).isEqualByComparingTo("189.575"));
        assertThat(jdbc.queryForObject("SELECT held_shares FROM ai_call WHERE stock_id = '2603'", Long.class)).isNull();
    }

    private static Map<String, Object> plan(int total, Map<?, ?>... tranches) {
        return obj("totalShares", total, "tranches", List.of((Object[]) tranches));
    }

    private static Map<String, Object> tranche(int shares, Double price) {
        return obj("shares", shares, "price", price, "condition", price == null ? "站回日均線" : null);
    }

    @Test
    void buysNeedAStagedPlanAboveTheStop() {
        Map<String, Object> holdPlan = plan(450, obj("shares", 400, "price", null, "condition", "已持有", "done", true),
                tranche(50, null));
        ReportService.Stored r = service.store(report(List.of(
                call("stockId", "2603", "action", "BUY", "entryPrice", 200.0, "stopPrice", 190.0, "shares", 10),
                call("stockId", "2330", "action", "BUY", "entryPrice", 1500.0, "stopPrice", 1450.0, "shares", 1,
                        "plan", plan(3, tranche(1, 1500.0), tranche(2, 1400.0))),
                call("stockId", "2454", "action", "BUY", "entryPrice", 1000.0, "stopPrice", 950.0, "shares", 2,
                        "plan", plan(3, tranche(2, 1000.0))),
                call("stockId", "6488", "action", "HOLD", "stopPrice", 188.0, "plan", holdPlan))),
                pack);
        assertThat(String.join("\n", r.problems())).contains("要有分批計畫", "只加碼、不攤平", "不等於總股數");
        assertThat(r.calls()).isEqualTo(1);
        // 續抱帶著還在進行的計畫，下一份報告的資料包看得到
        assertThat(analyst.latestPlans()).singleElement()
                .satisfies(p -> {
                    assertThat(p).containsEntry("stockId", "6488");
                    assertThat(String.valueOf(p.get("totalShares"))).isEqualTo("450");
                });

        // 計畫超過 14 天，沒買完的批次不再保留
        Map<String, Object> stale = plan(20, tranche(10, 200.0), tranche(10, 195.0));
        stale.put("since", "2026-09-20");
        ReportService.Stored again = service.store(report(List.of(
                call("stockId", "2603", "action", "BUY", "entryPrice", 200.0, "stopPrice", 190.0, "shares", 10,
                        "plan", stale))), pack);
        assertThat(again.calls()).isZero();
        assertThat(String.join("\n", again.problems())).contains("已超過 14 天");
    }

    @Test
    void plansAreSizedByRiskAndReviewedAfterThreeUnfilledDays() {
        // 總資產 20 萬 → 每個計畫碰到停損最多虧 2,000
        pack.put("portfolio", obj("available", 20000, "riskPerPlan", 2000));
        ReportService.Stored r = service.store(report(List.of(
                // 50 × (200 − 190) + 250 × (198 − 190) = 2,500 > 2,000
                call("stockId", "2603", "action", "BUY", "entryPrice", 200.0, "stopPrice", 190.0, "shares", 50,
                        "plan", plan(300, tranche(50, 200.0), tranche(250, 198.0))),
                // (1000 − 950) × 10 = 500
                call("stockId", "2454", "action", "BUY", "entryPrice", 1000.0, "stopPrice", 950.0, "shares", 10,
                        "plan", plan(10, tranche(10, 1000.0))))),
                pack);
        assertThat(r.calls()).isEqualTo(1);
        assertThat(String.join("\n", r.problems())).contains("碰到停損最多虧 2500 元", "上限 2000 元");

        // 上一份的 2454 計畫第一批已經等了 3 個交易日：照抄不行、要改而且寫理由
        Map<String, Object> prev = plan(10, tranche(10, 1000.0));
        prev.put("stockId", "2454");
        prev.put("since", "2026-10-09");
        prev.put("waitingDays", 3);
        pack.put("portfolio", obj("available", 20000, "riskPerPlan", 2000, "plans", List.of(prev)));
        Map<String, Object> same = plan(10, tranche(10, 1000.0));
        same.put("since", "2026-10-09");
        same.put("review", "理由沒變，繼續等");
        ReportService.Stored copy = service.store(report(List.of(
                call("stockId", "2454", "action", "BUY", "entryPrice", 1000.0, "stopPrice", 950.0, "shares", 10,
                        "plan", same))), pack);
        assertThat(copy.calls()).isZero();
        assertThat(String.join("\n", copy.problems())).contains("3 個交易日沒買到", "跟上次一樣");

        Map<String, Object> noReason = plan(10, tranche(10, 990.0));
        ReportService.Stored silent = service.store(report(List.of(
                call("stockId", "2454", "action", "BUY", "entryPrice", 990.0, "stopPrice", 950.0, "shares", 10,
                        "plan", noReason))), pack);
        assertThat(String.join("\n", silent.problems())).contains("plan.review");

        Map<String, Object> repriced = plan(6, tranche(6, 990.0));
        repriced.put("since", "2026-10-09");
        repriced.put("review", "外資轉賣，改小量、價格貼近收盤");
        ReportService.Stored ok = service.store(report(List.of(
                call("stockId", "2454", "action", "BUY", "entryPrice", 990.0, "stopPrice", 950.0, "shares", 6,
                        "plan", repriced))), pack);
        assertThat(ok.calls()).isEqualTo(1);
        assertThat(analyst.latestPlans()).singleElement()
                .satisfies(p -> assertThat(p).containsEntry("reviewedAt", "2026-10-14"));
    }

    @Test
    void holdingsCarryARoleAndAStagedExit() {
        ReportService.Stored r = service.store(report(List.of(
                call("stockId", "6488", "action", "HOLD", "role", "satellite",
                        "exit", obj("targetPrice", 239.0, "targetShares", 200, "trailingPct", 8, "note", "到 239 先賣一半")),
                call("stockId", "2379", "action", "HOLD", "role", "CORE",
                        "exit", obj("targetPrice", 200.0, "targetShares", 10)),
                call("stockId", "2603", "action", "WATCH", "conditions", "回到週 MA20", "role", "CORE"))),
                pack);
        assertThat(r.calls()).isEqualTo(3);
        assertThat(String.join("\n", r.problems())).contains("目標價 200.0 要高於收盤");
        assertThat(jdbc.queryForObject("SELECT role FROM ai_call WHERE stock_id = '6488'", String.class))
                .isEqualTo("SATELLITE");
        assertThat(jdbc.queryForObject("SELECT exit_plan->>'targetShares' FROM ai_call WHERE stock_id = '6488'",
                String.class)).isEqualTo("200");
        assertThat(jdbc.queryForObject("SELECT exit_plan FROM ai_call WHERE stock_id = '2379'", String.class))
                .isNull();
        // 沒持股的觀察不記角色
        assertThat(jdbc.queryForObject("SELECT role FROM ai_call WHERE stock_id = '2603'", String.class)).isNull();
    }

    @Test
    void weeklyReflectionIsStoredWithoutCallsAndDoesNotReplaceTheLatestReport() {
        ReportService.Stored daily = service.store(report(List.of(call("stockId", "6488", "action", "HOLD"))), pack);
        Map<String, Object> weekly = obj("kind", "WEEKLY", "dataDate", "2026-10-14", "headline", "這週太保守",
                "weekly", obj("summary", "總結", "bad", List.of("2330 掛太遠")),
                "calls", List.of(call("stockId", "6488", "action", "HOLD")),
                "lessons", List.of(obj("kind", "NOTE", "text", "第一批不要離收盤太遠", "sampleSize", 3)));
        ReportService.Stored w = service.store(weekly, pack);
        assertThat(w.status()).isEqualTo("PUBLISHED");
        assertThat(w.calls()).isZero();
        assertThat(String.join("\n", w.problems())).contains("週報不收判斷");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ai_call WHERE report_id = ?", Integer.class, w.id()))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ai_lesson WHERE report_id = ?", Integer.class, w.id()))
                .isEqualTo(1);
        // 「最新報告」還是盤後報告（週報沒有判斷與計畫）
        assertThat(analyst.latestPublished()).isEqualTo(daily.id());

        Map<String, Object> empty = obj("kind", "WEEKLY", "dataDate", "2026-10-14", "headline", "x");
        assertThat(service.store(empty, pack).status()).isEqualTo("REJECTED");
    }

    @Test
    void wrongDateRejectsTheWholeReport() {
        Map<String, Object> rep = report(List.of(call("stockId", "6488", "action", "HOLD")));
        rep.put("dataDate", "2026-10-13");
        ReportService.Stored r = service.store(rep, pack);
        assertThat(r.status()).isEqualTo("REJECTED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ai_call", Integer.class)).isZero();
    }

    @Test
    void rerunSupersedesTheEarlierReport() {
        long first = service.store(report(List.of(call("stockId", "6488", "action", "HOLD"))), pack).id();
        service.store(report(List.of(call("stockId", "6488", "action", "HOLD"))), pack);
        assertThat(jdbc.queryForObject("SELECT status FROM ai_report WHERE id = ?", String.class, first))
                .isEqualTo("SUPERSEDED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ai_call WHERE active", Integer.class)).isEqualTo(1);
    }

    @Test
    void rulesNeedTenSamplesAndApproval() {
        Map<String, Object> rep = report(List.of());
        rep.put("lessons", List.of(obj("kind", "RULE", "text", "跌破週 MA20 不追", "sampleSize", 3),
                obj("kind", "RULE", "text", "外資連賣 5 天不買", "sampleSize", 12)));
        ReportService.Stored r = service.store(rep, pack);
        assertThat(r.problems()).anyMatch(p -> p.contains("改存成筆記"));
        assertThat(jdbc.queryForList("SELECT kind || ':' || status FROM ai_lesson ORDER BY id", String.class))
                .containsExactly("NOTE:ACTIVE", "RULE:PROPOSED");
    }
}
