package com.autotrade.market;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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

@SpringBootTest
@Import(FakeFinmindConfig.class)
class AdminMarketControllerTests {

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private JdbcTemplate jdbc;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        jdbc.update("DELETE FROM stock_daily WHERE stock_id = '2330' AND trade_date = '2026-10-08'");
        jdbc.update("INSERT INTO stock_daily (stock_id, trade_date, open, high, low, close, change, volume_shares, "
                + "turnover_value, transactions) VALUES ('2330','2026-10-08',1000,1010,990,1005,5,123,456,7)");
    }

    @Test
    void adminGetsDatabaseRowsInFinmindShape() throws Exception {
        mockMvc.perform(get("/api/admin/market/data").param("dataset", "TaiwanStockPrice").param("data_id", "2330")
                        .param("start_date", "2026-10-01").param("end_date", "2026-10-09")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(200))
                .andExpect(jsonPath("$.data[0].date").value("2026-10-08"))
                .andExpect(jsonPath("$.data[0].max").value(1010.0))
                .andExpect(jsonPath("$.data[0].Trading_Volume").value(123));
    }

    @Test
    void stockInfoWithoutIdListsEveryStockForSearch() throws Exception {
        jdbc.update("INSERT INTO stock_info (stock_id, stock_name, market, industry) VALUES ('9921', '巨大', 'twse', '運動休閒') "
                + "ON CONFLICT (stock_id) DO UPDATE SET stock_name = EXCLUDED.stock_name");
        mockMvc.perform(get("/api/admin/market/data").param("dataset", "TaiwanStockInfo")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.stock_id == '9921')].stock_name").value("巨大"))
                .andExpect(jsonPath("$.data[?(@.stock_id == '9921')].industry_category").value("運動休閒"));
    }

    @Test
    void membersCannotReadTheDatabase() throws Exception {
        mockMvc.perform(get("/api/admin/market/data").param("dataset", "TaiwanStockPrice").param("data_id", "2330")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_MEMBER"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void unknownDatasetIsRejected() throws Exception {
        mockMvc.perform(get("/api/admin/market/data").param("dataset", "TaiwanStockNews").param("data_id", "2330")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void sixYearsOfRevenueFitsTheRangeLimit() throws Exception {
        // 前端基本面頁一次要 6 年月營收（第一年用來算年增率）
        mockMvc.perform(get("/api/admin/market/data").param("dataset", "TaiwanStockMonthRevenue").param("data_id", "2330")
                        .param("start_date", "2020-09-04").param("end_date", "2026-10-13")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
                .andExpect(status().isOk());
    }

    @Test
    void rangesBeyondSevenYearsAreRejected() throws Exception {
        mockMvc.perform(get("/api/admin/market/data").param("dataset", "TaiwanStockPrice").param("data_id", "2330")
                        .param("start_date", "2018-01-01").param("end_date", "2026-10-13")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void shareholdingIsServedInFinmindShape() throws Exception {
        jdbc.update("DELETE FROM stock_shareholding WHERE stock_id = '2330'");
        jdbc.update("""
                INSERT INTO stock_shareholding (stock_id, trade_date, foreign_shares, foreign_ratio, shares_issued)
                VALUES ('2330', '2026-10-08', 19621337616, 75.66, 25930380458)
                """);
        mockMvc.perform(get("/api/admin/market/data").param("dataset", "TaiwanStockShareholding").param("data_id", "2330")
                        .param("start_date", "2026-10-01").param("end_date", "2026-10-09")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].date").value("2026-10-08"))
                .andExpect(jsonPath("$.data[0].ForeignInvestmentSharesRatio").value(75.66))
                .andExpect(jsonPath("$.data[0].NumberOfSharesIssued").value(25930380458L));
    }

    @Test
    void shortBalanceIsServedInFinmindShape() throws Exception {
        jdbc.update("DELETE FROM stock_short_balance WHERE stock_id = '2330'");
        jdbc.update("""
                INSERT INTO stock_short_balance (stock_id, trade_date, margin_short_prev, margin_short_sales,
                    margin_short_covering, margin_short_redemption, margin_short_balance, sbl_prev, sbl_sales,
                    sbl_returns, sbl_adjustments, sbl_balance)
                VALUES ('2330', '2026-10-08', 50000, 8000, 13000, 0, 45000, 12232514, 5000, 252000, 0, 11985514)
                """);
        mockMvc.perform(get("/api/admin/market/data").param("dataset", "TaiwanDailyShortSaleBalances")
                        .param("data_id", "2330").param("start_date", "2026-10-01").param("end_date", "2026-10-09")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].date").value("2026-10-08"))
                .andExpect(jsonPath("$.data[0].SBLShortSalesCurrentDayBalance").value(11985514))
                .andExpect(jsonPath("$.data[0].MarginShortSalesCurrentDayBalance").value(45000));
    }
}
