package com.autotrade.global;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.time.ZoneId;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.autotrade.job.JobContext;

/** 海外行情：Yahoo 暫定、FRED 官方 API 只定案未定案的列（需要 PostgreSQL，CI 會提供） */
@SpringBootTest(properties = "app.fred.key=test-key")
class GlobalMarketJobTests {

    @MockitoBean
    private GlobalClient client;
    @Autowired
    private GlobalMarketJob job;
    @Autowired
    private JdbcTemplate jdbc;

    private final JobContext ctx = new JobContext(t -> {
    });
    private final LocalDate d1 = LocalDate.now(ZoneId.of("Asia/Taipei")).minusDays(6);
    private final LocalDate d2 = d1.plusDays(1);

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM global_daily");
        // 其他代號回空的 chart（沒有場次）
        when(client.json(anyString())).thenAnswer(inv -> {
            String url = inv.getArgument(0);
            String sym = java.net.URLDecoder.decode(url.replaceAll(".*/chart/([^?]+)\\?.*", "$1"), "UTF-8");
            if (sym.equals("^SOX")) {
                return GlobalParsersTests.yahoo("^SOX",
                        new long[] { GlobalParsersTests.session(d1.toString()), GlobalParsersTests.session(d2.toString()) },
                        new Double[] { 12000.0, 12240.0 }, null, null);
            }
            return GlobalParsersTests.yahoo(sym, new long[0], new Double[0], null, null);
        });
        when(client.json(contains("api.stlouisfed.org"))).thenReturn(fred());
        when(client.json(contains("series_id=NASDAQSOX"))).thenReturn(fred(d1 + "=12010.5"));
        java.util.Map<String, Object> row = new java.util.HashMap<>();
        row.put("STAT_CODE", "802Y001");
        row.put("ITEM_CODE1", "0001000");
        row.put("TIME", d1.format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE));
        row.put("DATA_VALUE", "6008.81");
        when(client.json(contains("ecos.bok.or.kr"))).thenReturn(
                java.util.Map.of("StatisticSearch", java.util.Map.of("row", java.util.List.of(row))));
    }

    @Test
    void kospiIsSettledByEcosWithTheSampleKey() {
        job.run(ctx);
        assertThat(jdbc.queryForObject("SELECT source FROM global_daily WHERE symbol = 'KOSPI' AND trade_date = ?",
                String.class, java.sql.Date.valueOf(d1))).isEqualTo("ecos");
        org.mockito.Mockito.verify(client).json(contains("/StatisticSearch/sample/json/kr/1/10/"));
    }

    /** FRED 官方 API 回應；rows 是 "日期=值" */
    static java.util.Map<String, Object> fred(String... rows) {
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Taipei"));
        java.util.List<java.util.Map<String, Object>> obs = new java.util.ArrayList<>();
        for (String r : rows) {
            String[] kv = r.split("=");
            obs.add(java.util.Map.of("date", kv[0], "value", kv[1]));
        }
        return java.util.Map.of("observation_start", today.minusDays(GlobalMarketJob.LOOKBACK_DAYS).toString(),
                "observation_end", today.toString(), "observations", obs);
    }

    @Test
    void storesYahooThenSettlesWithFred() {
        job.run(ctx);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM global_daily WHERE symbol = 'SOX'", Integer.class))
                .isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT close FROM global_daily WHERE symbol = 'SOX' AND trade_date = ?",
                Double.class, java.sql.Date.valueOf(d1))).isEqualTo(12010.5);
        assertThat(jdbc.queryForObject("SELECT settled FROM global_daily WHERE symbol = 'SOX' AND trade_date = ?",
                Boolean.class, java.sql.Date.valueOf(d2))).isFalse();

        // 已定案的不再被覆蓋
        when(client.json(contains("series_id=NASDAQSOX"))).thenReturn(fred(d1 + "=1"));
        job.run(ctx);
        assertThat(jdbc.queryForObject("SELECT close FROM global_daily WHERE symbol = 'SOX' AND trade_date = ?",
                Double.class, java.sql.Date.valueOf(d1))).isEqualTo(12010.5);
    }

    @Test
    void oneSeriesDownDoesNotStopOthers() {
        when(client.json(contains("%5EIXIC"))).thenThrow(new GlobalClient.GlobalException("HTTP 404", false));
        job.run(ctx);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM global_daily WHERE symbol = 'SOX'", Integer.class))
                .isEqualTo(2);
        assertThat(ctx.text()).contains("WARN 那斯達克");
    }

    @Test
    void blockedStopsImmediately() {
        when(client.json(contains("%5ESOX"))).thenThrow(new GlobalClient.GlobalException("HTTP 429", true));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> job.run(ctx))
                .isInstanceOf(GlobalClient.GlobalException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM global_daily", Integer.class)).isZero();
    }
}
