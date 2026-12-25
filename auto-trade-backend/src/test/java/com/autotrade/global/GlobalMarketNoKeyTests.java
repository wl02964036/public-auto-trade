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

/** 沒有 FRED 金鑰：只存 Yahoo 暫定值，不打 FRED（fredgraph.csv 從雲端會被擋） */
@SpringBootTest
class GlobalMarketNoKeyTests {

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
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Taipei"));
        when(client.json(contains("api.stlouisfed.org"))).thenReturn(java.util.Map.of(
                "observation_start", today.minusDays(GlobalMarketJob.LOOKBACK_DAYS).toString(),
                "observation_end", today.toString(), "observations", java.util.List.of()));
        when(client.json(contains("series_id=NASDAQSOX"))).thenReturn(java.util.Map.of(
                "observation_start", today.minusDays(GlobalMarketJob.LOOKBACK_DAYS).toString(),
                "observation_end", today.toString(),
                "observations", java.util.List.of(java.util.Map.of("date", d1.toString(), "value", "12010.5"))));
    }

    @Test
    void skipsFredWithoutKey() {
        job.run(ctx);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM global_daily WHERE symbol = 'SOX' AND NOT settled",
                Integer.class)).isEqualTo(2);
        org.mockito.Mockito.verify(client, org.mockito.Mockito.never()).text(anyString());
        org.mockito.Mockito.verify(client, org.mockito.Mockito.never()).json(contains("stlouisfed"));
        assertThat(ctx.text()).contains("沒有金鑰");
    }
}
