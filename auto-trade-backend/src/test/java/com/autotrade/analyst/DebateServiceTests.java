package com.autotrade.analyst;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Date;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.autotrade.collect.FakeFinmindConfig;
import com.autotrade.mystock.MyStockModels.LotKind;
import com.autotrade.mystock.MyStockRepository;

/** 多空辯論：開戶複製、隔離、驗證與掛單（每個測試結束後還原資料庫） */
@SpringBootTest
@Import(FakeFinmindConfig.class)
@Transactional
class DebateServiceTests {

    @Autowired
    private DebateService debates;
    @Autowired
    private SimService sims;
    @Autowired
    private DataPackService packs;
    @Autowired
    private MyStockRepository stocks;
    @Autowired
    private JdbcTemplate jdbc;
    @TempDir
    private Path dir;

    private long admin;
    private long solo;
    private LocalDate d;

    @BeforeEach
    void setUp() {
        jdbc.update("UPDATE app_user SET role = 'MEMBER' WHERE role = 'ADMIN'");
        admin = jdbc.queryForObject(
                "INSERT INTO app_user (google_sub, role) VALUES ('debate-admin-test', 'ADMIN') RETURNING id", Long.class);
        d = jdbc.queryForObject("SELECT coalesce(max(trade_date), DATE '2026-10-14') + 1 FROM index_daily "
                + "WHERE index_id = 'TAIEX'", Date.class).toLocalDate();
        day(d);
        for (String[] s : new String[][] { { "9917", "測試甲" }, { "9918", "測試乙" }, { "0050", "元大台灣50" } }) {
            jdbc.update("INSERT INTO stock_info (stock_id, stock_name, industry) VALUES (?, ?, '測試業') "
                    + "ON CONFLICT DO NOTHING", s[0], s[1]);
        }
        bar("0050", d, 100);
        bar("9917", d, 50);
        bar("9918", d, 20);
        solo = sims.account(admin).userId();
        // 原本的 AI 帳戶持有 0050 500 股
        stocks.upsertStock(solo, "0050", null);
        stocks.saveLot(solo, "0050", LotKind.NORMAL, 500, new BigDecimal("50000"));
        jdbc.update("INSERT INTO sim_cash (user_id, trade_date, kind, amount) VALUES (?, ?, 'BUY', -50000)", solo,
                Date.valueOf(d));
        // 管理員自己持有 9917
        stocks.upsertStock(admin, "9917", null);
        stocks.saveLot(admin, "9917", LotKind.NORMAL, 10, new BigDecimal("600"));
    }

    private void day(LocalDate x) {
        jdbc.update("""
                INSERT INTO index_daily (index_id, trade_date, open, high, low, close, change)
                VALUES ('TAIEX', ?, 1, 1, 1, 1, 0) ON CONFLICT DO NOTHING
                """, Date.valueOf(x));
    }

    private void bar(String id, LocalDate x, double price) {
        jdbc.update("""
                INSERT INTO stock_daily (stock_id, trade_date, open, high, low, close, change, volume_shares)
                VALUES (?, ?, ?, ?, ?, ?, 0, 1000)
                ON CONFLICT (stock_id, trade_date) DO UPDATE SET open = EXCLUDED.open, high = EXCLUDED.high,
                    low = EXCLUDED.low, close = EXCLUDED.close, change = 0
                """, id, Date.valueOf(x), price, price, price, price);
    }

    private static Map<String, Object> item(String id, String side, String stance) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("stockId", id);
        m.put("bull", List.of("營收成長", "", "a", "b"));
        m.put("bear", List.of("估值偏貴"));
        m.put("side", side);
        m.put("stance", stance);
        m.put("confidence", 9);
        m.put("key", "估值便宜");
        m.put("wrongIf", "收盤跌破 45");
        return m;
    }

    private Map<String, Object> report(List<Map<String, Object>> items) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("dataDate", d.toString());
        m.put("headline", "測試結論");
        m.put("market", Map.of("bull", "多", "bear", "空", "verdict", "偏多"));
        m.put("items", items);
        m.put("simPlans", List.of());
        m.put("simOrders", List.of());
        return m;
    }

    private List<String> prepare() throws Exception {
        return debates.prepare(dir, admin, packs.build(admin));
    }

    @Test
    void theFirstDebateCopiesTheAiAccountAndLaterOnesOnlySettle() throws Exception {
        assertThat(prepare()).anyMatch(l -> l.contains("複製 AI 帳戶"));
        SimService.Account copy = sims.existing(solo).orElseThrow();
        assertThat(copy.userId()).isNotEqualTo(solo);
        assertThat(copy.startCash()).isEqualTo(300_000);
        assertThat(copy.mirror()).isFalse();
        assertThat(sims.cash(copy.userId())).isEqualTo(250_000);
        assertThat(stocks.findLot(copy.userId(), "0050", LotKind.NORMAL).orElseThrow().shares()).isEqualTo(500);
        assertThat(prepare()).anyMatch(l -> l.contains("AI 帳戶結算")).noneMatch(l -> l.contains("複製"));
        // 原本的帳戶不受影響
        assertThat(sims.existing(admin).orElseThrow().userId()).isEqualTo(solo);
        assertThat(sims.cash(solo)).isEqualTo(250_000);
    }

    /** 沿用的裁決標明是哪天的；股價離那天太遠就要重新辯論 */
    @Test
    @SuppressWarnings("unchecked")
    void carriedVerdictsKeepTheirDateAndExpireWhenThePriceMoves() throws Exception {
        prepare();
        assertThat(subject("9917").get("mustDebate")).isEqualTo(true); // 第一次
        debates.store(report(List.of(item("0050", "BULL", "HOLD"), item("9917", "BULL", "HOLD"))));
        LocalDate first = d;

        d = d.plusDays(1);
        day(d);
        bar("0050", d, 100);
        bar("9917", d, 50.5);
        prepare();
        assertThat(subject("9917").get("mustDebate")).isEqualTo(false);
        Map<String, Object> again = item("9917", "BEAR", "SELL");
        again.put("carried", true);
        DebateService.Stored r = debates.store(report(List.of(item("0050", "BULL", "HOLD"), again)));
        assertThat(r.problems()).noneMatch(p -> p.contains("應該重新辯論"));
        Map<String, Object> saved = ((List<Map<String, Object>>) ((Map<String, Object>) debates.get(r.id()).orElseThrow()
                .get("content")).get("items")).get(1);
        assertThat(saved.get("carriedFrom")).isEqualTo(first.toString());
        assertThat(saved.get("side")).isEqualTo("BULL"); // 照抄上次，不看這次寫的

        // 跟最早裁決那天比（50 → 51.6 = +3.2%），不是跟前一天比
        d = d.plusDays(1);
        day(d);
        bar("0050", d, 100);
        bar("9917", d, 51.6);
        prepare();
        assertThat(subject("9917").get("mustDebate")).isEqualTo(true);
        assertThat(debates.store(report(List.of(item("0050", "BULL", "HOLD"), again))).problems())
                .anyMatch(p -> p.contains("應該重新辯論"));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> subject(String id) throws Exception {
        Map<String, Object> pack = new tools.jackson.databind.ObjectMapper()
                .readValue(Files.readString(dir.resolve("pack.json")), Map.class);
        return ((List<Map<String, Object>>) pack.get("subjects")).stream()
                .filter(s -> id.equals(s.get("stockId"))).findFirst().orElseThrow();
    }

    /** 除息之後，除息前的最高收盤要先扣掉股利，停損價才不會偏高 */
    @Test
    @SuppressWarnings("unchecked")
    void trailingStopIsAdjustedForDividends() {
        bar("9917", d.minusDays(1), 100);
        bar("9917", d, 90);
        day(d.minusDays(1));
        jdbc.update("INSERT INTO stock_dividend_result (stock_id, ex_date, before_price, after_price) VALUES ('9917', ?, 100, 95)",
                Date.valueOf(d));
        Map<String, Object> row = ((List<Map<String, Object>>) packs.build(admin).get("stocks")).stream()
                .filter(m -> "9917".equals(m.get("stockId"))).findFirst().orElseThrow();
        Map<String, Object> t = (Map<String, Object>) ((Map<String, Object>) row.get("holding")).get("trailing");
        assertThat((BigDecimal) t.get("highClose")).isEqualByComparingTo("95");
        assertThat((BigDecimal) t.get("stop")).isEqualByComparingTo("87.4");
        assertThat(t.get("note").toString()).contains("除權息");
    }

    /** 核心（大盤 ETF）不設移動停損，資料包就不給那個價位；衛星照舊 */
    @Test
    void onlySatellitesGetATrailingStop() {
        stocks.upsertStock(solo, "9917", null);
        stocks.saveLot(solo, "9917", LotKind.NORMAL, 10, new BigDecimal("500"));
        stocks.upsertStock(admin, "0050", null);
        stocks.saveLot(admin, "0050", LotKind.NORMAL, 10, new BigDecimal("1000"));
        Map<String, Object> pack = packs.build(admin);
        assertThat(holdingKeys(pack, "0050", "sim")).isNotEmpty().doesNotContain("trailing");
        assertThat(holdingKeys(pack, "9917", "sim")).contains("trailing");
        assertThat(holdingKeys(pack, "0050", "stocks")).isNotEmpty().doesNotContain("trailing");
        assertThat(holdingKeys(pack, "9917", "stocks")).contains("trailing");
    }

    @SuppressWarnings("unchecked")
    private static java.util.Set<String> holdingKeys(Map<String, Object> pack, String id, String where) {
        List<Map<String, Object>> list = (List<Map<String, Object>>) (where.equals("sim")
                ? ((Map<String, Object>) pack.get("simAccount")).get("holdings") : pack.get("stocks"));
        Map<String, Object> row = list.stream().filter(m -> id.equals(m.get("stockId"))).findFirst().orElseThrow();
        return where.equals("sim") ? row.keySet() : ((Map<String, Object>) row.get("holding")).keySet();
    }

    @Test
    void exportedFilesNeverContainTheOriginalAisWork() throws Exception {
        jdbc.update("""
                INSERT INTO ai_report (kind, data_date, status, content, validation, sim_plans)
                VALUES ('POSTMARKET', ?, 'PUBLISHED', '{"headline":"SOLO-SECRET"}', '[]',
                        '[{"stockId":"9918","stopPrice":18,"totalShares":7,"since":"2026-01-01","review":"SOLO-SECRET"}]')
                """, Date.valueOf(d));
        prepare();
        String pack = Files.readString(dir.resolve("pack.json"));
        assertThat(pack).doesNotContain("SOLO-SECRET").doesNotContain("\"track\"").doesNotContain("\"portfolio\"")
                .doesNotContain("ownerId").contains("\"sentiment\"").contains("\"subjects\"");
        assertThat(pack).contains("\"SIM\"").contains("\"MINE\"");
        assertThat(dir.resolve("stocks/0050.json")).exists();
        assertThat(dir.resolve("stocks/9917.json")).exists();
    }

    @Test
    void storesTheVerdictWithoutTouchingTheScorecard() throws Exception {
        prepare();
        int calls = jdbc.queryForObject("SELECT count(*) FROM ai_call", Integer.class);
        DebateService.Stored r = debates.store(report(List.of(item("0050", "BULL", "HOLD"), item("9917", "BEAR", "SELL"))));
        assertThat(r.published()).isTrue();
        assertThat(r.items()).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ai_call", Integer.class)).isEqualTo(calls);
        Map<String, Object> saved = debates.get(r.id()).orElseThrow();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) ((Map<String, Object>) saved.get("content")).get("items");
        assertThat(items).extracting(i -> i.get("group")).containsExactly("SIM", "MINE");
        assertThat((List<?>) items.get(0).get("bull")).hasSize(3);
        assertThat(items.get(0).get("confidence")).isEqualTo(5);
        assertThat(debates.list(10)).hasSize(1);
        // 下一次辯論看得到上次的裁決
        prepare();
        assertThat(Files.readString(dir.resolve("pack.json"))).contains("收盤跌破 45");
        // 同一天重跑：舊的被取代
        debates.store(report(List.of(item("0050", "BEAR", "WAIT"))));
        assertThat(debates.list(10)).hasSize(1);
    }

    @Test
    void rejectsIncompleteVerdictsAndTooManyCandidates() throws Exception {
        prepare();
        Map<String, Object> noExit = item("0050", "BULL", "HOLD");
        noExit.put("wrongIf", " ");
        assertThat(debates.store(report(List.of(noExit))).problems()).anyMatch(p -> p.contains("看錯"))
                .anyMatch(p -> p.contains("9917：應該討論但沒有寫"));

        List<Map<String, Object>> many = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            String id = "970" + i;
            jdbc.update("INSERT INTO stock_info (stock_id, stock_name) VALUES (?, 'x') ON CONFLICT DO NOTHING", id);
            many.add(item(id, "BULL", "BUY"));
        }
        DebateService.Stored r = debates.store(report(many));
        assertThat(r.items()).isEqualTo(5);
        assertThat(r.problems()).anyMatch(p -> p.contains("候選超過 5 檔"));

        Map<String, Object> wrongDay = report(List.of(item("0050", "BULL", "HOLD")));
        wrongDay.put("dataDate", "2020-01-01");
        assertThat(debates.store(wrongDay).published()).isFalse();
    }

    @Test
    void sellOrdersGoOnlyToTheDebateAccountAndSettle() throws Exception {
        prepare();
        Map<String, Object> m = report(List.of(item("0050", "BEAR", "SELL")));
        m.put("simOrders", List.of(Map.of("stockId", "0050", "side", "SELL", "type", "OPEN", "shares", 100, "reason", "減碼")));
        assertThat(debates.store(m).orders()).isEqualTo(1);
        LocalDate next = d.plusDays(1);
        day(next);
        bar("0050", next, 110);
        sims.settle(solo);
        long uid = sims.existing(solo).orElseThrow().userId();
        assertThat(stocks.findLot(uid, "0050", LotKind.NORMAL).orElseThrow().shares()).isEqualTo(400);
        assertThat(stocks.findLot(solo, "0050", LotKind.NORMAL).orElseThrow().shares()).isEqualTo(500);
        sims.settle(admin);
        Map<String, Object> account = debates.account(admin);
        assertThat(account.get("soloReturnPct")).isNotNull();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> curve = (List<Map<String, Object>>) account.get("curve");
        assertThat(curve.get(0).get("solo")).isEqualTo(0.0);
    }

    @Test
    void positionLimitsAndTheCoreBrakeAreEnforcedByTheProgram() {
        Map<String, Object> sim = Map.of("total", 100_000, "holdings",
                List.of(Map.of("stockId", "1111", "value", 10_000L), Map.of("stockId", "0050", "value", 50_000L)));
        Map<String, Map<String, Object>> info = Map.of("1111", Map.of("industry", "半導體業"), "2222",
                Map.of("industry", "半導體業"), "3333", Map.of("industry", "半導體業"), "0050", Map.of("changePct", -4.5));
        List<String> problems = new ArrayList<>();
        List<SimService.Order> ok = DebateService.limits(List.of(buy("1111", 100, 60), buy("2222", 100, 140),
                buy("3333", 100, 70), buy("0050", 100, 1)), sim, info::get, problems);
        assertThat(ok).extracting(SimService.Order::stockId).containsExactly("2222");
        assertThat(problems).hasSize(3).anyMatch(p -> p.contains("15%")).anyMatch(p -> p.contains("30%"))
                .anyMatch(p -> p.contains("煞車"));
    }

    private static SimService.Order buy(String id, double price, long shares) {
        return new SimService.Order(id, "BUY", "LIMIT", BigDecimal.valueOf(price), shares, "");
    }
}
