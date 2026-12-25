package com.autotrade.analyst;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.autotrade.collect.FakeFinmindConfig;
import com.autotrade.mystock.MyStockModels.LotKind;
import com.autotrade.mystock.MyStockRepository;

/** 資料包：管理員專用；數字由程式算、缺資料就不准建議買進（需要 PostgreSQL，CI 會提供） */
@SpringBootTest
@Import(FakeFinmindConfig.class)
class AdminAnalystControllerTests {

    private static final String ID = "9907";

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private MyStockRepository stocks;
    @Autowired
    private DataPackService packs;

    private MockMvc mockMvc;
    private long admin;
    private LocalDate d;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        jdbc.update("DELETE FROM app_user WHERE username = 'analyst-admin'");
        admin = jdbc.queryForObject(
                "INSERT INTO app_user (username, password_hash, role) VALUES ('analyst-admin', 'x', 'MEMBER') RETURNING id",
                Long.class);
        jdbc.update("INSERT INTO stock_info (stock_id, stock_name) VALUES (?, '測試') ON CONFLICT DO NOTHING", ID);
        jdbc.update("DELETE FROM stock_daily WHERE stock_id = ?", ID);
        d = jdbc.queryForObject("SELECT coalesce(max(trade_date), DATE '2026-10-14') FROM index_daily WHERE index_id = 'TAIEX'",
                Date.class).toLocalDate();
        jdbc.update("""
                INSERT INTO index_daily (index_id, trade_date, open, high, low, close, change)
                VALUES ('TAIEX', ?, 1, 1, 1, 1, 0) ON CONFLICT DO NOTHING
                """, Date.valueOf(d));
        // 只有股價，沒有法人、融資、本益比、營收
        for (int i = 0; i < 30; i++) {
            LocalDate x = d.minusDays(29 - i);
            jdbc.update("""
                    INSERT INTO stock_daily (stock_id, trade_date, open, high, low, close, change, volume_shares)
                    VALUES (?, ?, 208.5, 208.5, 208.5, 208.5, 0, 1000)
                    """, ID, Date.valueOf(x));
        }
        stocks.upsertStock(admin, ID, null);
        stocks.saveLot(admin, ID, LotKind.NORMAL, 400, new BigDecimal("80000"));
    }

    @Test
    void adminOnly() throws Exception {
        mockMvc.perform(get("/api/admin/analyst/pack")
                .with(jwt().jwt(j -> j.subject(String.valueOf(admin))).authorities(new SimpleGrantedAuthority("ROLE_MEMBER"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void packHasComputedPricesAndBlocksSuggestionsWhenDataIsMissing() throws Exception {
        mockMvc.perform(get("/api/admin/analyst/pack")
                .with(jwt().jwt(j -> j.subject(String.valueOf(admin))).authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dataDate").value(d.toString()))
                .andExpect(jsonPath("$.global.SOX.name").value("費城半導體"))
                .andExpect(jsonPath("$.global.KOSPI.note").exists())
                .andExpect(jsonPath("$.stocks[0].stockId").value(ID))
                .andExpect(jsonPath("$.stocks[0].nextLimitUp").value(229.0))
                .andExpect(jsonPath("$.stocks[0].nextLimitDown").value(188.0))
                .andExpect(jsonPath("$.stocks[0].ma20").value(208.5))
                .andExpect(jsonPath("$.stocks[0].holding.value").value(83117))
                .andExpect(jsonPath("$.stocks[0].canSuggestBuy").value(false))
                .andExpect(jsonPath("$.stocks[0].missing.length()").value(5));
    }

    @Test
    void buildingStocksInParallelGivesExactlyTheSamePack() {
        for (String id : java.util.List.of("9908", "9909", "9910", "9911")) {
            jdbc.update("INSERT INTO stock_info (stock_id, stock_name) VALUES (?, ?) ON CONFLICT DO NOTHING", id, "測試" + id);
            stocks.upsertStock(admin, id, "備註" + id);
            jdbc.update("INSERT INTO watch_stock (stock_id, tier) VALUES (?, 'WATCH') ON CONFLICT DO NOTHING", id + "1");
        }
        try {
            packs.setThreads(1);
            var one = new java.util.LinkedHashMap<>(packs.build(admin));
            packs.setThreads(6);
            var many = new java.util.LinkedHashMap<>(packs.build(admin));
            one.remove("generatedAt");
            many.remove("generatedAt");
            org.assertj.core.api.Assertions.assertThat(ReportService.json(many)).isEqualTo(ReportService.json(one));
            org.assertj.core.api.Assertions.assertThat((java.util.List<?>) many.get("stocks")).hasSize(5);
        } finally {
            packs.setThreads(4);
            jdbc.update("DELETE FROM watch_stock WHERE stock_id IN ('99081', '99091', '99101', '99111')");
        }
    }

    @Test
    void lightPackForValidationSkipsCandidatesAndTrack() {
        var light = packs.build(admin, false);
        org.assertj.core.api.Assertions.assertThat(light).containsKeys("dataDate", "portfolio", "stocks")
                .doesNotContainKeys("candidates", "track");
        org.assertj.core.api.Assertions.assertThat(packs.build(admin)).containsKeys("candidates", "track");
    }

    @Test
    void overviewSummarizesMarketHoldingsAndTheAiAccount() throws Exception {
        mockMvc.perform(get("/api/admin/analyst/overview")
                .with(jwt().jwt(j -> j.subject(String.valueOf(admin))).authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dataDate").value(d.toString()))
                .andExpect(jsonPath("$.holdings[0].stockId").value(ID))
                .andExpect(jsonPath("$.holdings[0].shares").value(400))
                .andExpect(jsonPath("$.holdings[0].value").value(83117))
                .andExpect(jsonPath("$.portfolio.broker").doesNotExist())
                .andExpect(jsonPath("$.sim").isEmpty());
    }

    @Test
    void todayWithoutReports() throws Exception {
        jdbc.update("DELETE FROM ai_report");
        mockMvc.perform(get("/api/admin/analyst/today")
                .with(jwt().jwt(j -> j.subject(String.valueOf(admin))).authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.report").doesNotExist())
                .andExpect(jsonPath("$.totals.decided").value(0))
                .andExpect(jsonPath("$.watching.length()").value(0));
    }

    @Test
    void todayCarriesThePreviousReportsCallsForUnchangedMarks() throws Exception {
        jdbc.update("DELETE FROM ai_report");
        long[] ids = new long[2];
        String[] dates = { "2026-11-25", "2026-11-26" };
        for (int i = 0; i < 2; i++) {
            ids[i] = jdbc.queryForObject("""
                    INSERT INTO ai_report (kind, data_date, status, content, validation)
                    VALUES ('POSTMARKET', ?::date, 'PUBLISHED', '{}'::jsonb, '[]'::jsonb) RETURNING id
                    """, Long.class, dates[i]);
            jdbc.update("""
                    INSERT INTO ai_call (report_id, stock_id, action, pick, data_date, base_close, horizon_days, rationale,
                        shares)
                    VALUES (?, '6488', 'SELL', false, ?::date, 160, 5, '理由', 400)
                    """, ids[i], dates[i]);
        }
        jdbc.update("""
                INSERT INTO ai_call (report_id, stock_id, action, pick, data_date, base_close, horizon_days, rationale)
                VALUES (?, '2330', 'WATCH', false, DATE '2026-11-25', 2000, 10, '理由')
                """, ids[0]);
        mockMvc.perform(get("/api/admin/analyst/today")
                .with(jwt().jwt(j -> j.subject(String.valueOf(admin))).authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.report.id").value((int) ids[1]))
                .andExpect(jsonPath("$.previous.6488.action").value("SELL"))
                .andExpect(jsonPath("$.previous.6488.shares").value(400))
                .andExpect(jsonPath("$.previous.2330.action").value("WATCH"));
    }
}
