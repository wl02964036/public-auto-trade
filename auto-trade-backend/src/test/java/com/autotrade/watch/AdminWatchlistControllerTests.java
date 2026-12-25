package com.autotrade.watch;

import static com.autotrade.collect.FakeFinmindClient.info;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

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

import com.autotrade.collect.FakeFinmindClient;
import com.autotrade.collect.FakeFinmindConfig;

@SpringBootTest
@Import(FakeFinmindConfig.class)
class AdminWatchlistControllerTests {

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private FakeFinmindClient finmind;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private com.autotrade.collect.MarketCollector collector;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        finmind.reset();
        jdbc.update("DELETE FROM watch_stock WHERE stock_id IN ('2317', '9999')");
        // 參考資料排程會從 FinMind 抓全部股票清單；這裡模擬 1200 檔 + 鴻海
        List<java.util.Map<String, Object>> rows = new java.util.ArrayList<>();
        for (int i = 1000; i < 2200; i++) {
            rows.add(info(String.valueOf(i), "測試" + i, "twse", "其他"));
        }
        rows.add(info("2317", "鴻海", "twse", "其他電子業"));
        rows.add(info("2317", "鴻海", "twse", "電子工業"));
        finmind.put("TaiwanStockInfo", "", rows);
        collector.allStockInfo(new com.autotrade.job.JobContext(t -> {
        }));
        jdbc.update("DELETE FROM stock_info WHERE stock_id = '9999'");
    }

    private MockHttpServletRequestBuilder asAdmin(MockHttpServletRequestBuilder b) {
        return b.with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN")));
    }

    @Test
    void seededWatchlistHasFocusFirst() throws Exception {
        mockMvc.perform(asAdmin(get("/api/admin/watchlist")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(29))
                .andExpect(jsonPath("$[0].tier").value("FOCUS"))
                .andExpect(jsonPath("$[28].tier").value("WATCH"));
    }

    @Test
    void addChecksTheStockListAndStoresName() throws Exception {
        finmind.calls.clear();

        mockMvc.perform(asAdmin(post("/api/admin/watchlist")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"stockId\":\"2317\",\"tier\":\"WATCH\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.stockName").value("鴻海"))
                .andExpect(jsonPath("$.market").value("twse"))
                .andExpect(jsonPath("$.industry").value("其他電子業、電子工業"));
        // 新增追蹤股票不會即時呼叫 FinMind
        org.assertj.core.api.Assertions.assertThat(finmind.calls).isEmpty();

        mockMvc.perform(asAdmin(patch("/api/admin/watchlist/2317")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tier\":\"FOCUS\",\"note\":\"等回測季線\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tier").value("FOCUS"))
                .andExpect(jsonPath("$.note").value("等回測季線"));

        mockMvc.perform(asAdmin(delete("/api/admin/watchlist/2317"))).andExpect(status().isNoContent());
    }

    @Test
    void unknownOrDuplicateCodesAreRejected() throws Exception {
        mockMvc.perform(asAdmin(post("/api/admin/watchlist")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"stockId\":\"9999\",\"tier\":\"WATCH\"}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(asAdmin(post("/api/admin/watchlist")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"stockId\":\"2330\",\"tier\":\"WATCH\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    void membersCannotUseIt() throws Exception {
        mockMvc.perform(get("/api/admin/watchlist").with(jwt().authorities(new SimpleGrantedAuthority("ROLE_MEMBER"))))
                .andExpect(status().isForbidden());
    }
}
