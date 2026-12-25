package com.autotrade.mystock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.autotrade.collect.FakeFinmindConfig;
import com.autotrade.mystock.MyStockModels.LotKind;

/** 自選股、持股、交易、定期定額：只能讀寫本人的（需要 PostgreSQL，CI 會提供） */
@SpringBootTest
@Import(FakeFinmindConfig.class)
class MyStockControllerTests {

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private MyStockRepository repository;

    private MockMvc mockMvc;
    private long alice;
    private long bob;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        jdbc.update("DELETE FROM app_user WHERE username IN ('mystock-alice', 'mystock-bob')");
        alice = createUser("mystock-alice");
        bob = createUser("mystock-bob");
        // 其他測試可能已建立股票清單（超過 1000 檔就會檢查代號）
        for (String id : new String[] { "0050", "2330", "6488" }) {
            jdbc.update("INSERT INTO stock_info (stock_id, stock_name) VALUES (?, ?) ON CONFLICT DO NOTHING", id, id);
        }
    }

    private long createUser(String username) {
        return jdbc.queryForObject(
                "INSERT INTO app_user (username, password_hash, role) VALUES (?, 'x', 'MEMBER') RETURNING id",
                Long.class, username);
    }

    private MockHttpServletRequestBuilder as(long userId, MockHttpServletRequestBuilder b) {
        return b.with(jwt().jwt(j -> j.subject(String.valueOf(userId)))
                .authorities(new SimpleGrantedAuthority("ROLE_MEMBER")));
    }

    private MockHttpServletRequestBuilder json(long userId, MockHttpServletRequestBuilder b, String body) {
        return as(userId, b.contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private void addStock(long userId, String id) throws Exception {
        mockMvc.perform(json(userId, put("/api/me/stocks/" + id), "{}")).andExpect(status().isOk());
    }

    @Test
    void requiresLogin() throws Exception {
        mockMvc.perform(get("/api/me/stocks")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/me/trades")).andExpect(status().isUnauthorized());
    }

    @Test
    void lotsAreEnteredLikeTheBrokerApp() throws Exception {
        addStock(alice, "0050");
        // 一般 300 股成本 30,000；定期定額 120 股成本 12,600
        mockMvc.perform(json(alice, put("/api/me/stocks/0050/lots/NORMAL"), "{\"shares\":300,\"cost\":30000}"))
                .andExpect(status().isOk());
        mockMvc.perform(json(alice, put("/api/me/stocks/0050/lots/DCA"), "{\"shares\":120,\"cost\":12600}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lots.length()").value(2));
        mockMvc.perform(as(alice, delete("/api/me/stocks/0050/lots/NORMAL")))
                .andExpect(jsonPath("$.lots.length()").value(1))
                .andExpect(jsonPath("$.lots[0].kind").value("DCA"));
    }

    @Test
    void buyTradesAddSharesAndCostIncludingFee() throws Exception {
        addStock(alice, "0050");
        repository.saveLot(alice, "0050", LotKind.DCA, 76, new BigDecimal("7686"));
        // 集買 44 股、成交金額 4,913、手續費 1
        mockMvc.perform(json(alice, post("/api/me/trades"), """
                {"stockId":"0050","kind":"DCA","side":"BUY","tradeDate":"2026-09-29","shares":44,"amount":4913,"fee":1}
                """)).andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("CONFIRMED"));

        var lot = repository.findLot(alice, "0050", LotKind.DCA).orElseThrow();
        assertThat(lot.shares()).isEqualTo(120);
        assertThat(lot.cost()).isEqualByComparingTo("12600");
    }

    @Test
    void sellTradesUseAverageCost() throws Exception {
        addStock(alice, "6488");
        repository.saveLot(alice, "6488", LotKind.NORMAL, 400, new BigDecimal("80000"));
        mockMvc.perform(json(alice, post("/api/me/trades"), """
                {"stockId":"6488","kind":"NORMAL","side":"SELL","tradeDate":"2026-10-15","shares":100,"amount":20850,"fee":8,"tax":62}
                """)).andExpect(status().isCreated())
                // 扣掉成本 80,000 × 100 / 400 = 20,000；損益 = 20,850 − 8 − 62 − 20,000
                .andExpect(jsonPath("$.realized").value(780.0));
        var lot = repository.findLot(alice, "6488", LotKind.NORMAL).orElseThrow();
        assertThat(lot.shares()).isEqualTo(300);
        assertThat(lot.cost()).isEqualByComparingTo("60000");

        mockMvc.perform(json(alice, post("/api/me/trades"), """
                {"stockId":"6488","kind":"NORMAL","side":"SELL","tradeDate":"2026-10-15","shares":301,"amount":1,"fee":1}
                """)).andExpect(status().isBadRequest());
    }

    @Test
    void dcaPrefillsAreConfirmedOncePerMonth() throws Exception {
        addStock(alice, "0050");
        mockMvc.perform(json(alice, put("/api/me/stocks/0050/dca"), "{\"amount\":5000,\"dayOfMonth\":25}"))
                .andExpect(jsonPath("$.dca.amount").value(5000));
        String prefill = """
                {"stockId":"0050","kind":"DCA","side":"BUY","tradeDate":"2026-10-26","shares":44,"amount":4970,"fee":1,
                 "status":"PENDING","planPeriod":"2026-10"}
                """;
        String body = mockMvc.perform(json(alice, post("/api/me/trades"), prefill))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        long id = Long.parseLong(body.replaceAll(".*\"id\":(\\d+).*", "$1"));
        // 同一個月不再預填
        mockMvc.perform(json(alice, post("/api/me/trades"), prefill)).andExpect(status().isNoContent());
        assertThat(repository.findLot(alice, "0050", LotKind.DCA)).isEmpty();

        // 照對帳單改成實際數字再確認
        mockMvc.perform(json(alice, post("/api/me/trades/" + id + "/confirm"),
                "{\"tradeDate\":\"2026-10-27\",\"shares\":45,\"amount\":4990,\"fee\":1}"))
                .andExpect(jsonPath("$.status").value("CONFIRMED"));
        var lot = repository.findLot(alice, "0050", LotKind.DCA).orElseThrow();
        assertThat(lot.shares()).isEqualTo(45);
        assertThat(lot.cost()).isEqualByComparingTo("4991");
        mockMvc.perform(json(alice, post("/api/me/trades/" + id + "/confirm"),
                "{\"tradeDate\":\"2026-10-27\",\"shares\":45,\"amount\":4990,\"fee\":1}"))
                .andExpect(status().isConflict());
    }

    @Test
    void dividendsArePrefilledOnceAndStockDividendsAddShares() throws Exception {
        addStock(alice, "6488");
        repository.saveLot(alice, "6488", LotKind.NORMAL, 400, new BigDecimal("80000"));
        String prefill = """
                {"stockId":"6488","exDate":"2026-07-10","payDate":"2026-08-07","sharesHeld":400,
                 "cashPerShare":3.5,"stockPerShare":0.05,"cashAmount":1390,"stockShares":20,"status":"PENDING"}
                """;
        String body = mockMvc.perform(json(alice, post("/api/me/dividends"), prefill))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        long id = Long.parseLong(body.replaceAll(".*\"id\":(\\d+).*", "$1"));
        mockMvc.perform(json(alice, post("/api/me/dividends"), prefill)).andExpect(status().isNoContent());
        // 預填不動持股
        assertThat(repository.findLot(alice, "6488", LotKind.NORMAL).orElseThrow().shares()).isEqualTo(400);

        mockMvc.perform(json(alice, post("/api/me/dividends/" + id + "/confirm"),
                "{\"payDate\":\"2026-08-07\",\"cashAmount\":1390,\"stockShares\":20}"))
                .andExpect(jsonPath("$.status").value("CONFIRMED"));
        var lot = repository.findLot(alice, "6488", LotKind.NORMAL).orElseThrow();
        assertThat(lot.shares()).isEqualTo(420);
        assertThat(lot.cost()).isEqualByComparingTo("80000");
        mockMvc.perform(json(alice, post("/api/me/dividends/" + id + "/confirm"),
                "{\"cashAmount\":1390,\"stockShares\":20}")).andExpect(status().isConflict());

        // 別人看不到、刪不掉
        mockMvc.perform(as(bob, get("/api/me/dividends"))).andExpect(jsonPath("$.length()").value(0));
        mockMvc.perform(as(bob, delete("/api/me/dividends/" + id))).andExpect(status().isNotFound());
        mockMvc.perform(as(alice, get("/api/me/dividends"))).andExpect(jsonPath("$[0].cashAmount").value(1390));
    }

    private long addTrade(String side, long shares, long amount, int fee, int tax) throws Exception {
        mockMvc.perform(json(alice, post("/api/me/trades"), """
                {"stockId":"6488","kind":"NORMAL","side":"%s","tradeDate":"2026-12-22","shares":%d,"amount":%d,"fee":%d,"tax":%d}
                """.formatted(side, shares, amount, fee, tax))).andExpect(status().isCreated());
        return jdbc.queryForObject("SELECT max(id) FROM user_trade WHERE user_id = ?", Long.class, alice);
    }

    private void assertLot(long shares, String cost) {
        var lot = repository.findLot(alice, "6488", LotKind.NORMAL).orElseThrow();
        assertThat(lot.shares()).isEqualTo(shares);
        assertThat(lot.cost()).isEqualByComparingTo(cost);
    }

    @Test
    void deletingTheLatestTradePutsTheHoldingBack() throws Exception {
        addStock(alice, "6488");
        repository.saveLot(alice, "6488", LotKind.NORMAL, 52, new BigDecimal("10000"));
        // 記錯成買進，刪掉後持股回到原本的樣子；再記賣出就會賣光
        long wrong = addTrade("BUY", 52, 10530, 4, 0);
        assertLot(104, "20534");
        mockMvc.perform(as(alice, delete("/api/me/trades/" + wrong))).andExpect(status().isNoContent());
        assertLot(52, "10000");

        long sell = addTrade("SELL", 52, 10530, 4, 31);
        assertThat(repository.findLot(alice, "6488", LotKind.NORMAL)).isEmpty();
        assertThat(repository.realizedCash(alice, "6488")).isEqualTo(495);
        mockMvc.perform(as(alice, delete("/api/me/trades/" + sell))).andExpect(status().isNoContent());
        assertLot(52, "10000");
        assertThat(repository.realizedCash(alice, "6488")).isZero();
    }

    @Test
    void deletingTheFirstBuyRemovesTheHolding() throws Exception {
        addStock(alice, "6488");
        long buy = addTrade("BUY", 10, 1900, 1, 0);
        mockMvc.perform(as(alice, delete("/api/me/trades/" + buy))).andExpect(status().isNoContent());
        assertThat(repository.findLot(alice, "6488", LotKind.NORMAL)).isEmpty();
    }

    @Test
    void olderTradesCannotBeUndoneUntilTheLaterOnesAreDeleted() throws Exception {
        addStock(alice, "6488");
        long first = addTrade("BUY", 100, 19000, 7, 0);
        long second = addTrade("SELL", 40, 8000, 3, 24);
        mockMvc.perform(as(alice, delete("/api/me/trades/" + first))).andExpect(status().isConflict());
        assertThat(repository.trade(alice, first)).isPresent();
        mockMvc.perform(as(alice, delete("/api/me/trades/" + second))).andExpect(status().isNoContent());
        mockMvc.perform(as(alice, delete("/api/me/trades/" + first))).andExpect(status().isNoContent());
        assertThat(repository.findLot(alice, "6488", LotKind.NORMAL)).isEmpty();
    }

    @Test
    void removingASoldOutStockKeepsItsRecords() throws Exception {
        addStock(alice, "6488");
        mockMvc.perform(json(alice, put("/api/me/budget"), "{\"amount\":100000}")).andExpect(status().isOk());
        addTrade("BUY", 52, 10000, 4, 0);
        long sell = addTrade("SELL", 52, 10530, 4, 31);
        mockMvc.perform(as(alice, delete("/api/me/stocks/6488"))).andExpect(status().isNoContent());

        // 自選股看不到，紀錄與已實現損益留著，預算不動（不會重複算）
        mockMvc.perform(as(alice, get("/api/me/stocks"))).andExpect(jsonPath("$.length()").value(0));
        mockMvc.perform(as(alice, get("/api/me/trades"))).andExpect(jsonPath("$.length()").value(2));
        assertThat(repository.budget(alice)).isEqualTo(100000L);
        assertThat(repository.realizedCash(alice, null)).isEqualTo(491);
        // 封存中不能再移除、不能記交易、不能還原持股
        mockMvc.perform(as(alice, delete("/api/me/stocks/6488"))).andExpect(status().isNotFound());
        mockMvc.perform(as(alice, delete("/api/me/trades/" + sell))).andExpect(status().isConflict());

        // 加回來就恢復
        addStock(alice, "6488");
        mockMvc.perform(as(alice, get("/api/me/stocks"))).andExpect(jsonPath("$[0].stockId").value("6488"));
        mockMvc.perform(as(alice, delete("/api/me/trades/" + sell))).andExpect(status().isNoContent());
        assertLot(52, "10004");
    }

    @Test
    void removingAStockWithoutRecordsDeletesIt() throws Exception {
        addStock(alice, "6488");
        mockMvc.perform(as(alice, delete("/api/me/stocks/6488"))).andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_stock WHERE user_id = ?", Integer.class, alice))
                .isZero();
    }

    @Test
    void recordsWithoutUndoDataCanStillBeDeletedAlone() throws Exception {
        addStock(alice, "6488");
        long old = addTrade("BUY", 10, 1900, 1, 0);
        jdbc.update("UPDATE user_trade SET lot_change_kind = NULL WHERE id = ?", old);
        mockMvc.perform(as(alice, delete("/api/me/trades/" + old))).andExpect(status().isConflict());
        mockMvc.perform(as(alice, delete("/api/me/trades/" + old + "?keepLot=true")))
                .andExpect(status().isNoContent());
        assertLot(10, "1901");
    }

    @Test
    void deletingAStockDividendTakesTheSharesBack() throws Exception {
        addStock(alice, "6488");
        repository.saveLot(alice, "6488", LotKind.NORMAL, 400, new BigDecimal("80000"));
        mockMvc.perform(json(alice, post("/api/me/dividends"), """
                {"stockId":"6488","exDate":"2026-07-15","sharesHeld":400,"cashPerShare":1,"stockPerShare":0.05,"cashAmount":390,"stockShares":20,"lotKind":"DCA"}
                """)).andExpect(status().isCreated());
        assertLot(420, "80000");
        long id = jdbc.queryForObject("SELECT id FROM user_dividend WHERE user_id = ?", Long.class, alice);
        mockMvc.perform(as(alice, delete("/api/me/dividends/" + id))).andExpect(status().isNoContent());
        assertLot(400, "80000");
    }

    @Test
    void usersNeverSeeEachOthersData() throws Exception {
        addStock(alice, "2330");
        repository.saveLot(alice, "2330", LotKind.NORMAL, 1000, new BigDecimal("600000"));
        mockMvc.perform(json(alice, post("/api/me/trades"), """
                {"stockId":"2330","kind":"NORMAL","side":"BUY","tradeDate":"2026-10-01","shares":1,"amount":1400,"fee":1}
                """)).andExpect(status().isCreated());
        long tradeId = jdbc.queryForObject("SELECT id FROM user_trade WHERE user_id = ?", Long.class, alice);

        mockMvc.perform(as(bob, get("/api/me/stocks"))).andExpect(jsonPath("$.length()").value(0));
        mockMvc.perform(as(bob, get("/api/me/trades"))).andExpect(jsonPath("$.length()").value(0));
        mockMvc.perform(as(bob, delete("/api/me/trades/" + tradeId))).andExpect(status().isNotFound());
        mockMvc.perform(as(bob, delete("/api/me/stocks/2330"))).andExpect(status().isNotFound());
        mockMvc.perform(json(bob, put("/api/me/stocks/2330/lots/NORMAL"), "{\"shares\":1,\"cost\":1}"))
                .andExpect(status().isNotFound());
        assertThat(repository.findAll(alice)).hasSize(1);
    }

    @Test
    void brokerDefaultsToCathay() throws Exception {
        mockMvc.perform(as(alice, get("/api/me/broker")))
                .andExpect(jsonPath("$.broker").value("CATHAY"))
                .andExpect(jsonPath("$.feeDiscount").value(0.28))
                .andExpect(jsonPath("$.minFee").value(1));
        mockMvc.perform(json(alice, put("/api/me/broker"), "{\"broker\":\"CUSTOM\",\"feeDiscount\":0.6,\"minFee\":20}"))
                .andExpect(jsonPath("$.minFee").value(20));
        mockMvc.perform(json(alice, put("/api/me/broker"), "{\"broker\":\"X\",\"feeDiscount\":2,\"minFee\":-1}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void realizedGainsCountTowardsTheBudgetAndSurviveRemovingTheStock() throws Exception {
        mockMvc.perform(json(alice, put("/api/me/budget"), "{\"amount\":100000}")).andExpect(status().isOk());
        addStock(alice, "6488");
        addStock(alice, "0050");
        repository.saveLot(alice, "6488", LotKind.NORMAL, 400, new BigDecimal("80000"));
        repository.saveLot(alice, "0050", LotKind.DCA, 76, new BigDecimal("7686"));
        mockMvc.perform(json(alice, post("/api/me/trades"), """
                {"stockId":"6488","kind":"NORMAL","side":"SELL","tradeDate":"2026-10-15","shares":100,"amount":20850,"fee":8,"tax":62}
                """)).andExpect(jsonPath("$.realized").value(780.0));
        // 定期定額另外一個口袋：賣出不算進來
        mockMvc.perform(json(alice, post("/api/me/trades"), """
                {"stockId":"0050","kind":"DCA","side":"SELL","tradeDate":"2026-10-15","shares":7,"amount":800,"fee":1,"tax":0}
                """)).andExpect(status().isCreated());
        assertThat(repository.realizedCash(alice, null)).isEqualTo(1823);
        assertThat(repository.realizedCash(alice, "6488")).isEqualTo(1823);
        assertThat(repository.realizedCash(bob, null)).isZero();

        // 移出自選股會刪掉交易紀錄：已實現損益先併進預算
        mockMvc.perform(as(alice, delete("/api/me/stocks/6488"))).andExpect(status().isNoContent());
        assertThat(repository.budget(alice)).isEqualTo(100780L);
        assertThat(repository.realizedCash(alice, null)).isZero();
    }

    @Test
    void budgetIsPerUser() throws Exception {
        mockMvc.perform(as(alice, get("/api/me/budget"))).andExpect(jsonPath("$.amount").doesNotExist());
        mockMvc.perform(json(alice, put("/api/me/budget"), "{\"amount\":300000}"))
                .andExpect(jsonPath("$.amount").value(300000));
        mockMvc.perform(as(bob, get("/api/me/budget"))).andExpect(jsonPath("$.amount").doesNotExist());
        // 改預算記成入金／出金（第一次設定不算）
        mockMvc.perform(json(alice, put("/api/me/budget"), "{\"amount\":350000}")).andExpect(status().isOk());
        assertThat(jdbc.queryForList("SELECT amount FROM budget_flow WHERE user_id = ?", Long.class, alice))
                .containsExactly(50_000L);
        mockMvc.perform(json(alice, put("/api/me/budget"), "{\"amount\":-1}")).andExpect(status().isBadRequest());
    }

    @Test
    void rejectsBadInput() throws Exception {
        mockMvc.perform(json(alice, put("/api/me/stocks/23-30"), "{}")).andExpect(status().isBadRequest());
        addStock(alice, "2330");
        mockMvc.perform(json(alice, put("/api/me/stocks/2330/lots/NORMAL"), "{\"shares\":0,\"cost\":10}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(json(alice, put("/api/me/stocks/2330/lots/OTHER"), "{\"shares\":1,\"cost\":10}"))
                .andExpect(status().isBadRequest());
        // 一般買進不能預填
        mockMvc.perform(json(alice, post("/api/me/trades"), """
                {"stockId":"2330","kind":"NORMAL","side":"BUY","tradeDate":"2026-10-01","shares":1,"amount":1,"fee":1,
                 "status":"PENDING","planPeriod":"2026-10"}
                """)).andExpect(status().isBadRequest());
    }

    @Test
    void limitsTheNumberOfStocks() throws Exception {
        for (int i = 0; i < MyStockService.MAX_STOCKS; i++) {
            repository.upsertStock(alice, String.valueOf(1000 + i), null);
        }
        jdbc.update("DELETE FROM stock_info WHERE stock_id = '9998'");
        mockMvc.perform(json(alice, put("/api/me/stocks/9998"), "{}")).andExpect(status().isConflict());
        mockMvc.perform(json(alice, put("/api/me/stocks/1000"), "{\"note\":\"ok\"}")).andExpect(status().isOk());
    }

    @Test
    void mergingAccountsMovesEverything() {
        repository.upsertStock(bob, "2330", "bob 的");
        repository.saveLot(bob, "2330", LotKind.NORMAL, 1000, new BigDecimal("600000"));
        repository.upsertStock(bob, "0050", null);
        repository.saveLot(bob, "0050", LotKind.DCA, 120, new BigDecimal("12600"));
        repository.savePlan(bob, "0050", 5000, 25);
        repository.upsertStock(alice, "2330", "alice 的");

        repository.moveAll(bob, alice);

        assertThat(repository.findAll(bob)).isEmpty();
        var stocks = repository.findAll(alice);
        assertThat(stocks).extracting(s -> s.stockId()).containsExactlyInAnyOrder("2330", "0050");
        assertThat(repository.find(alice, "2330").orElseThrow().note()).isEqualTo("alice 的");
        var etf = repository.find(alice, "0050").orElseThrow();
        assertThat(etf.lots()).hasSize(1);
        assertThat(etf.dca().amount()).isEqualTo(5000);
    }
}
