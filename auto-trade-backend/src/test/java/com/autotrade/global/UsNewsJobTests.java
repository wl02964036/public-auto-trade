package com.autotrade.global;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.when;

import java.time.Instant;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.autotrade.job.JobContext;

/** 美股新聞：只收時間合理、代號相符、https 連結的新聞，重跑不重複（需要 PostgreSQL，CI 會提供） */
@SpringBootTest(properties = "app.finnhub.key=test-key")
class UsNewsJobTests {

    @MockitoBean
    private GlobalClient client;
    @Autowired
    private UsNewsJob job;
    @Autowired
    private JdbcTemplate jdbc;

    private final JobContext ctx = new JobContext(t -> {
    });

    private static String item(long id, long time, String related, String url) {
        return "{\"id\":" + id + ",\"datetime\":" + time + ",\"headline\":\"Micron beats\",\"source\":\"Reuters\","
                + "\"summary\":\"s\",\"url\":\"" + url + "\",\"related\":\"" + related + "\",\"category\":\"company\"}";
    }

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM us_news");
        long now = Instant.now().getEpochSecond();
        when(client.text(anyString())).thenReturn("[]");
        when(client.text(contains("category=general"))).thenReturn(
                "[" + item(1, now - 3600, "", "https://example.com/a") + "]");
        when(client.text(contains("symbol=MU"))).thenReturn("[" + item(10, now - 7200, "MU", "https://x.com/1") + ","
                + item(11, now - 30 * 86400, "MU", "https://x.com/old") + ","
                + item(12, now - 7200, "NVDA", "https://x.com/other") + ","
                + item(13, now - 7200, "MU", "http://x.com/plain") + "]");
    }

    @Test
    void keepsOnlyValidNewsAndNeverDuplicates() {
        job.run(ctx);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM us_news WHERE symbol = '-'", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT finnhub_id FROM us_news WHERE symbol = 'MU'", Long.class))
                .containsExactly(10L);
        assertThat(ctx.text()).contains("驗證不過 3 則");
        job.run(ctx);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM us_news", Integer.class)).isEqualTo(2);
    }

    @Test
    void storesUpToAHundredPerSymbol() {
        long now = Instant.now().getEpochSecond();
        when(client.text(contains("symbol=NVDA"))).thenReturn("[" + java.util.stream.LongStream.range(0, 130)
                .mapToObj(i -> item(1000 + i, now - 60 * (i + 1), "NVDA", "https://x.com/n" + i))
                .collect(java.util.stream.Collectors.joining(",")) + "]");
        job.run(ctx);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM us_news WHERE symbol = 'NVDA'", Integer.class))
                .isEqualTo(100);
        assertThat(ctx.text()).contains("NVDA：收到 130，新增 100");
    }

    @Test
    void tokenNeverAppearsInErrors() {
        when(client.text(contains("symbol=TSM"))).thenThrow(new GlobalClient.GlobalException("HTTP 500", false));
        job.run(ctx);
        assertThat(ctx.text()).contains("WARN TSM：HTTP 500").doesNotContain("test-key");
    }
}
