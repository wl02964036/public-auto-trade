package com.autotrade.analyst;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.autotrade.collect.FakeFinmindConfig;
import com.autotrade.user.UserService;
import com.autotrade.watch.WatchlistRepository;

/** AI 帳戶：開戶、掛單、撮合、取代、除權息、每日總資產（每個測試結束後還原資料庫） */
@SpringBootTest
@Import(FakeFinmindConfig.class)
@Transactional
class SimServiceTests {

    @Autowired
    private SimService sims;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private UserService users;
    @Autowired
    private WatchlistRepository watchlist;

    private long owner;
    private LocalDate d0;
    private LocalDate d1;
    private LocalDate d2;

    @BeforeEach
    void setUp() {
        owner = jdbc.queryForObject(
                "INSERT INTO app_user (google_sub, role) VALUES ('sim-owner-test', 'MEMBER') RETURNING id", Long.class);
        LocalDate m = jdbc.queryForObject(
                "SELECT coalesce(max(trade_date), DATE '2026-10-14') FROM index_daily WHERE index_id = 'TAIEX'",
                Date.class).toLocalDate();
        d0 = m.plusDays(1);
        d1 = m.plusDays(2);
        d2 = m.plusDays(3);
        jdbc.update("INSERT INTO stock_info (stock_id, stock_name) VALUES ('9917', '測試甲') ON CONFLICT DO NOTHING");
        jdbc.update("INSERT INTO stock_info (stock_id, stock_name) VALUES ('9918', '測試乙') ON CONFLICT DO NOTHING");
        taiex(d0);
        bar("0050", d0, 100, 100, 100, 100);
        bar("9917", d0, 50, 50, 50, 50);
    }

    private void taiex(LocalDate d) {
        jdbc.update("""
                INSERT INTO index_daily (index_id, trade_date, open, high, low, close, change)
                VALUES ('TAIEX', ?, 1, 1, 1, 1, 0) ON CONFLICT DO NOTHING
                """, Date.valueOf(d));
    }

    private void bar(String id, LocalDate d, double open, double high, double low, double close) {
        jdbc.update("""
                INSERT INTO stock_daily (stock_id, trade_date, open, high, low, close, change, volume_shares)
                VALUES (?, ?, ?, ?, ?, ?, 0, 1000)
                ON CONFLICT (stock_id, trade_date) DO UPDATE SET open = EXCLUDED.open, high = EXCLUDED.high,
                    low = EXCLUDED.low, close = EXCLUDED.close
                """, id, Date.valueOf(d), open, high, low, close);
    }

    private String status(String stock, String side) {
        return jdbc.queryForObject("""
                SELECT status FROM sim_order o JOIN app_user u ON u.id = o.user_id
                WHERE u.ai_owner_id = ? AND o.stock_id = ? AND o.side = ? ORDER BY o.id DESC LIMIT 1
                """, String.class, owner, stock, side);
    }

    private SimService.Order limit(String id, String side, double price, long shares) {
        return new SimService.Order(id, side, "LIMIT", BigDecimal.valueOf(price), shares, "test");
    }

    @Test
    void opensAnAccountThatCannotLogInAndIsNotListed() {
        assertThat(sims.snapshotIfOpened(owner, d0, 10, 10)).isEmpty();
        SimService.Account a = sims.account(owner);
        assertThat(a.startCash()).isEqualTo(300_000);
        assertThat(a.startDate()).isEqualTo(d0);
        assertThat(a.benchmarkStart()).isEqualByComparingTo("100");
        assertThat(sims.account(owner).userId()).isEqualTo(a.userId());
        assertThat(sims.cash(a.userId())).isEqualTo(300_000);
        Map<String, Object> u = jdbc.queryForMap("SELECT google_sub, username, password_hash, role FROM app_user WHERE id = ?",
                a.userId());
        assertThat(u.get("google_sub")).isEqualTo("ai-account:" + owner);
        assertThat(u.get("username")).isNull();
        assertThat(u.get("password_hash")).isNull();
        assertThat(u.get("role")).isEqualTo("MEMBER");
        assertThat(users.listAll()).noneMatch(x -> x.getId() == a.userId());
    }

    @Test
    void fillsReplacesSellsCreditsDividendsAndTracksTheBenchmark() {
        long uid = sims.account(owner).userId();
        sims.storeOrders(owner, null, d0, List.of(limit("9917", "BUY", 50, 1000), limit("9918", "BUY", 20, 100)));
        assertThat(watchlist.allStockIds()).contains("9917", "9918", "0050");

        // 下一個交易日：9917 最低 49.5 碰到 50（開盤 52 比較高，用 50 成交）；9918 最低 21 沒碰到 20
        taiex(d1);
        bar("9917", d1, 52, 53, 49.5, 52);
        bar("9918", d1, 22, 22, 21, 21);
        bar("0050", d1, 110, 110, 110, 110);
        List<String> log = sims.settle(owner);
        assertThat(String.join("\n", log)).contains("成交 1 筆、未成交 1 筆");
        assertThat(status("9917", "BUY")).isEqualTo("FILLED");
        assertThat(status("9918", "BUY")).isEqualTo("EXPIRED");
        // 50,000 + 手續費 floor(50000 × 0.1425% × 0.28) = 19
        assertThat(sims.cash(uid)).isEqualTo(300_000 - 50_000 - 19);
        assertThat(jdbc.queryForObject("SELECT shares FROM user_lot WHERE user_id = ? AND stock_id = '9917'", Long.class,
                uid)).isEqualTo(1000);
        Map<String, Object> nav = jdbc.queryForMap("SELECT * FROM sim_nav WHERE user_id = ? AND trade_date = ?", uid,
                Date.valueOf(d1));
        assertThat(((Number) nav.get("market_value")).longValue()).isEqualTo(52_000);
        assertThat(((Number) nav.get("benchmark_value")).longValue()).isEqualTo(330_000);

        // 盤後下了開盤賣，盤前改成限價賣：舊的單被取代
        sims.storeOrders(owner, null, d1, List.of(new SimService.Order("9917", "SELL", "OPEN", null, 400, "x")));
        sims.storeOrders(owner, null, d1, List.of(limit("9917", "SELL", 55, 500)));
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM sim_order WHERE user_id = ? AND base_date = ? AND status = 'REPLACED'
                """, Integer.class, uid, Date.valueOf(d1))).isEqualTo(1);

        // 再下一個交易日：最高 56 碰到 55，開盤 54 比較低，用 55 成交；同一天除息 2 元
        taiex(d2);
        bar("9917", d2, 54, 56, 53, 55);
        bar("0050", d2, 110, 110, 110, 110);
        jdbc.update("""
                INSERT INTO stock_dividend_result (stock_id, ex_date, before_price, after_price, dividend, kind)
                VALUES ('9917', ?, 52, 50, 2, '息')
                """, Date.valueOf(d2));
        sims.settle(owner);
        assertThat(status("9917", "SELL")).isEqualTo("FILLED");
        // 27,500 − 手續費 10 − 證交稅 82 = 27,408；除息：除息日前一天持有 1000 股 × 2 = 2,000
        long expected = 300_000 - 50_019 + 27_408 + 2_000;
        assertThat(sims.cash(uid)).isEqualTo(expected);
        // 重跑不會重複成交或重複入帳
        sims.settle(owner);
        assertThat(sims.cash(uid)).isEqualTo(expected);

        Map<String, Object> snap = sims.snapshot(owner, d2, 10, 10);
        assertThat(snap.get("cash")).isEqualTo(expected);
        assertThat(snap.get("marketValue")).isEqualTo(27_500L);
        assertThat((List<?>) snap.get("holdings")).hasSize(1);
        assertThat((List<?>) snap.get("openOrders")).isEmpty();
        assertThat((List<?>) snap.get("nav")).hasSize(3);
    }

    @Test
    void resetWipesEverythingAndReopensFromTheLatestDay() {
        long old = sims.account(owner).userId();
        sims.storeOrders(owner, null, d0, List.of(limit("9917", "BUY", 50, 1000)));
        taiex(d1);
        bar("9917", d1, 50, 50, 49, 50);
        bar("0050", d1, 110, 110, 110, 110);
        sims.settle(owner);
        assertThat(sims.cash(old)).isLessThan(300_000);
        long report = jdbc.queryForObject("""
                INSERT INTO ai_report (kind, data_date, status, content, sim_plans)
                VALUES ('POSTMARKET', ?, 'PUBLISHED', '{}', '[{"stockId":"9917"}]') RETURNING id
                """, Long.class, Date.valueOf(d1));

        SimService.Account fresh = sims.reset(owner);
        assertThat(fresh.userId()).isNotEqualTo(old);
        assertThat(fresh.startDate()).isEqualTo(d1);
        assertThat(fresh.benchmarkStart()).isEqualByComparingTo("110");
        assertThat(sims.cash(fresh.userId())).isEqualTo(300_000);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM app_user WHERE id = ?", Integer.class, old)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sim_order WHERE user_id = ?", Integer.class, old)).isZero();
        assertThat(jdbc.queryForObject("SELECT sim_plans FROM ai_report WHERE id = ?", String.class, report)).isNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void resetMirrorsTheOwnersHoldingsAndCashAndFollowsBudgetChanges() {
        jdbc.update("INSERT INTO user_budget (user_id, amount) VALUES (?, 100000)", owner);
        jdbc.update("INSERT INTO user_stock (user_id, stock_id) VALUES (?, '9917')", owner);
        jdbc.update("INSERT INTO user_lot (user_id, stock_id, kind, shares, cost) VALUES (?, '9917', 'NORMAL', 100, 5000)",
                owner);
        jdbc.update("INSERT INTO user_stock (user_id, stock_id) VALUES (?, '0050')", owner);
        jdbc.update("INSERT INTO user_lot (user_id, stock_id, kind, shares, cost) VALUES (?, '0050', 'DCA', 10, 1000)",
                owner);

        // 可投入 = 100,000 − 一般持股成本 5,000（定期定額不算）；持股市值 100 × 50
        SimService.Account a = sims.reset(owner);
        assertThat(a.mirror()).isTrue();
        assertThat(a.startDate()).isEqualTo(d0);
        assertThat(a.startCash()).isEqualTo(100_000);
        assertThat(sims.cash(a.userId())).isEqualTo(95_000);
        assertThat(jdbc.queryForObject("SELECT shares FROM user_lot WHERE user_id = ? AND stock_id = '9917'", Long.class,
                a.userId())).isEqualTo(100L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_lot WHERE user_id = ? AND stock_id = '0050'",
                Integer.class, a.userId())).isZero();
        assertThat(jdbc.queryForObject("SELECT total FROM owner_nav WHERE user_id = ? AND trade_date = ?", Long.class,
                owner, Date.valueOf(d0))).isEqualTo(100_000L);
        // 開戶當天不再結算（起點不覆蓋）
        sims.settle(owner);
        assertThat(jdbc.queryForObject("SELECT total FROM sim_nav WHERE user_id = ? AND trade_date = ?", Long.class,
                a.userId(), Date.valueOf(d0))).isEqualTo(100_000L);

        // 管理員加預算 10,000：AI 帳戶同一天同步入金；報酬率扣掉入金
        jdbc.update("""
                INSERT INTO budget_flow (user_id, flow_date, amount, created_at) VALUES (?, ?, 10000, now() + interval '1 second')
                """, owner, Date.valueOf(d1));
        jdbc.update("UPDATE user_budget SET amount = 110000 WHERE user_id = ?", owner);
        taiex(d1);
        bar("9917", d1, 55, 55, 55, 55);
        bar("0050", d1, 110, 110, 110, 110);
        sims.settle(owner);
        sims.settle(owner);
        assertThat(sims.cash(a.userId())).isEqualTo(105_000);
        Map<String, Object> snap = sims.snapshot(owner, d1, 10, 10);
        assertThat(snap.get("total")).isEqualTo(110_500L);
        assertThat(snap.get("returnPct")).isEqualTo(0.5);
        assertThat(((Map<String, Object>) snap.get("benchmark")).get("returnPct")).isEqualTo(10.0);
        assertThat(((Map<String, Object>) snap.get("benchmark")).get("value")).isEqualTo(120_000L);
        assertThat(((Map<String, Object>) snap.get("owner")).get("returnPct")).isEqualTo(0.5);
        assertThat((List<Map<String, Object>>) snap.get("curve")).hasSize(2);
    }

    @Test
    void timeWeightedReturnIgnoresDeposits() {
        LocalDate a = LocalDate.of(2026, 11, 2);
        List<LocalDate> dates = List.of(a, a.plusDays(1), a.plusDays(2));
        // 100 → 110（賺 10%）→ 隔天入金 100（入金當天不算賺），110 × 1.1 + 100 = 221
        List<Map<String, Object>> flows = List.of(Map.of("d", a.plusDays(2), "amount", 100));
        assertThat(SimService.twr(dates, java.util.Arrays.asList(100.0, 110.0, 221.0), flows))
                .containsExactly(0.0, 10.0, 21.0);
        assertThat(SimService.twr(dates, java.util.Arrays.asList(null, 100.0, 90.0), List.of()))
                .containsExactly(null, 0.0, -10.0);
    }

    @Test
    void ordersWaitUntilTheNextTradingDayHasData() {
        sims.storeOrders(owner, null, d0, List.of(limit("9917", "BUY", 50, 10)));
        sims.settle(owner);
        assertThat(status("9917", "BUY")).isEqualTo("OPEN");
        // 交易日有了，但這檔沒有資料：還是最新一天就先等；之後又有新的交易日才算沒成交
        taiex(d1);
        sims.settle(owner);
        assertThat(status("9917", "BUY")).isEqualTo("OPEN");
        taiex(d2);
        sims.settle(owner);
        assertThat(status("9917", "BUY")).isEqualTo("EXPIRED");
    }

    @Test
    void validationChecksCashSharesPricesAndData() {
        Map<String, Object> sim = Map.of("cash", 100_000, "broker", Map.of("feeDiscount", 0.28, "minFee", 1),
                "holdings", List.of(Map.of("stockId", "9917", "shares", 300)));
        Map<String, Object> ok = Map.of("stockId", "9917", "close", 50.0, "nextLimitUp", 55.0, "nextLimitDown", 45.0,
                "canSuggestBuy", true);
        Map<String, Object> missing = Map.of("stockId", "9918", "close", 50.0, "nextLimitUp", 55.0, "nextLimitDown",
                45.0, "canSuggestBuy", false, "missing", List.of("營收"));
        List<String> problems = new ArrayList<>();
        List<SimService.Order> out = SimService.validate(List.of(
                Map.of("stockId", "9917", "side", "BUY", "price", 50.0, "shares", 1000),
                Map.of("stockId", "9917", "side", "BUY", "price", 49.0, "shares", 10),
                Map.of("stockId", "9918", "side", "BUY", "price", 50.0, "shares", 10),
                Map.of("stockId", "9917", "side", "SELL", "type", "OPEN", "shares", 400),
                Map.of("stockId", "9918", "side", "SELL", "type", "OPEN", "shares", 1),
                Map.of("stockId", "9917", "side", "BUY", "type", "OPEN", "shares", 1),
                Map.of("stockId", "9919", "side", "BUY", "price", 50.03, "shares", 1)), sim,
                id -> id.equals("9917") ? ok : id.equals("9918") ? missing
                        : Map.of("stockId", id, "close", 50.0, "nextLimitUp", 55.0, "nextLimitDown", 45.0,
                                "canSuggestBuy", true),
                List.of(plan("9917", 3000), plan("9918", 100), plan("9919", 10)), problems);
        assertThat(out).extracting(SimService.Order::stockId, SimService.Order::side)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("9917", "BUY"));
        assertThat(String.join("\n", problems)).contains("同一檔同方向重複").contains("資料不齊全")
                .contains("賣出股數超過持股 300").contains("賣出股數超過持股 0").contains("開盤價只能用在賣出")
                .contains("不在跳動單位上");

        problems.clear();
        SimService.validate(List.of(Map.of("stockId", "9917", "side", "BUY", "price", 50.0, "shares", 2000)), sim,
                id -> ok, List.of(plan("9917", 3000)), problems);
        assertThat(problems).singleElement().asString().contains("超過剩下的現金");

        // 沒有計畫不能買；超過計畫還沒買的股數也不行
        problems.clear();
        SimService.validate(List.of(Map.of("stockId", "9917", "side", "BUY", "price", 50.0, "shares", 10)), sim,
                id -> ok, List.of(), problems);
        SimService.validate(List.of(Map.of("stockId", "9917", "side", "BUY", "price", 50.0, "shares", 10)), sim,
                id -> ok, List.of(plan("9917", 5)), problems);
        assertThat(String.join("\n", problems)).contains("要先在 simPlans", "超過計畫還沒買的 5 股");
    }

    private static PositionPlan plan(String id, long shares) {
        return new PositionPlan(id, shares, 45.0, LocalDate.now(),
                List.of(new PositionPlan.Tranche(shares, 50.0, null, false)));
    }

    @Test
    void plansReserveCashAndExpire() {
        Map<String, Object> sim = Map.of("cash", 30_000, "broker", Map.of("feeDiscount", 0.28, "minFee", 1));
        Map<String, Object> s = Map.of("stockId", "9917", "close", 50.0);
        List<String> problems = new ArrayList<>();
        List<PositionPlan> plans = SimService.validatePlans(List.of(
                Map.of("stockId", "9917", "stopPrice", 45.0, "totalShares", 500, "tranches",
                        List.of(Map.of("shares", 300, "price", 50.0), Map.of("shares", 200, "condition", "站回日均線"))),
                Map.of("stockId", "9918", "stopPrice", 45.0, "totalShares", 200, "tranches",
                        List.of(Map.of("shares", 200, "price", 50.0))),
                Map.of("stockId", "9919", "stopPrice", 45.0, "totalShares", 10, "since", "2026-09-01", "tranches",
                        List.of(Map.of("shares", 10, "price", 50.0)))),
                sim, id -> s, LocalDate.parse("2026-10-16"), problems, true);
        // 9917 預留 25,000 + 手續費；9918 再預留 10,000 就超過 30,000；9919 過期
        assertThat(plans).extracting(PositionPlan::stockId).containsExactly("9917");
        assertThat(String.join("\n", problems)).contains("超過現金 30000", "已超過 14 天");
    }

    @Test
    void aiAccountPlansAreSizedByRiskAndReviewed() {
        // 總資產 30 萬 → 每個計畫最多虧 3,000
        Map<String, Object> prev = Map.of("stockId", "9918", "stopPrice", 45.0, "totalShares", 200, "since",
                "2026-10-12", "waitingDays", 3, "tranches", List.of(Map.of("shares", 200, "price", 50.0)));
        Map<String, Object> sim = Map.of("cash", 300_000, "riskPerPlan", 3000, "plans", List.of(prev), "broker",
                Map.of("feeDiscount", 0.28, "minFee", 1));
        Map<String, Object> s = Map.of("stockId", "9917", "close", 50.0);
        List<String> problems = new ArrayList<>();
        List<PositionPlan> plans = SimService.validatePlans(List.of(
                // 1000 × (50 − 45) = 5,000 > 3,000
                Map.of("stockId", "9917", "stopPrice", 45.0, "totalShares", 1000, "tranches",
                        List.of(Map.of("shares", 1000, "price", 50.0))),
                // 等了 3 天、照抄 → 不收
                Map.of("stockId", "9918", "stopPrice", 45.0, "totalShares", 200, "since", "2026-10-12", "review",
                        "繼續等", "tranches", List.of(Map.of("shares", 200, "price", 50.0))),
                // 400 × (50 − 45) = 2,000 OK
                Map.of("stockId", "9919", "stopPrice", 45.0, "totalShares", 400, "tranches",
                        List.of(Map.of("shares", 400, "price", 50.0)))),
                sim, id -> s, LocalDate.parse("2026-10-16"), problems, false);
        assertThat(plans).extracting(PositionPlan::stockId).containsExactly("9919");
        assertThat(String.join("\n", problems)).contains("上限 3000 元", "跟上次一樣");
    }
}
