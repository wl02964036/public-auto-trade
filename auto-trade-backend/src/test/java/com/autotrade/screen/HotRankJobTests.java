package com.autotrade.screen;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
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

/** 熱門股排行（需要 PostgreSQL，CI 會提供；官方端點用假的） */
@SpringBootTest
class HotRankJobTests {

    @MockitoBean
    private OfficialClient client;
    @Autowired
    private HotRankJob job;
    @Autowired
    private JdbcTemplate jdbc;

    private final JobContext ctx = new JobContext(text -> {
    });
    private final LocalDate d1 = LocalDate.now(ZoneId.of("Asia/Taipei")).minusDays(30);
    private final LocalDate d2 = d1.plusDays(1);

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM hot_rank");
        jdbc.update("DELETE FROM known_gap WHERE dataset = 'HOT_RANK'");
        jdbc.update("INSERT INTO trading_day (trade_date) VALUES (?), (?) ON CONFLICT DO NOTHING",
                java.sql.Date.valueOf(d1), java.sql.Date.valueOf(d2));
        // 其他日子（測試資料庫裡其他測試留下的交易日）一律回「沒有資料」
        when(client.get(anyString())).thenReturn(OfficialFixtures.twseNoData());
    }

    @Test
    void topHundredAcrossBothMarketsIsStoredOncePerDay() {
        // 兩個市場的成交金額交錯（上櫃 9,000,000,000、上市 8,999,999,500、上櫃 8,999,999,000…），前 100 名各半
        when(client.get(contains(OfficialFixtures.compact(d1)))).thenReturn(OfficialFixtures.twse(d1, 8_999_999_500L));
        when(client.get(contains(roc(d1)))).thenReturn(OfficialFixtures.tpex(d1, 9_000_000_000L));
        when(client.get(contains(OfficialFixtures.compact(d2)))).thenReturn(OfficialFixtures.twse(d2, 8_999_999_500L));
        when(client.get(contains(roc(d2)))).thenReturn(OfficialFixtures.tpex(d2, 9_000_000_000L));

        job.run(ctx);

        assertThat(count(d1)).isEqualTo(100);
        assertThat(count(d2)).isEqualTo(100);
        assertThat(jdbc.queryForObject("SELECT stock_id FROM hot_rank WHERE trade_date = ? AND rank = 1", String.class,
                java.sql.Date.valueOf(d1))).isEqualTo("5000");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM hot_rank WHERE trade_date = ? AND market = 'twse'",
                Integer.class, java.sql.Date.valueOf(d1))).isEqualTo(50);

        // 第二次執行：已經有的日子不再查
        job.run(ctx);
        verify(client, times(1)).get(contains(OfficialFixtures.compact(d1)));
        verify(client, times(1)).get(contains(roc(d1)));
    }

    @Test
    void aDayIsSkippedUnlessBothMarketsAreValid() {
        when(client.get(contains(OfficialFixtures.compact(d1)))).thenReturn(OfficialFixtures.twse(d1, 8_999_999_500L));
        // 櫃買回錯日期的表
        when(client.get(contains(roc(d1)))).thenReturn(OfficialFixtures.tpex(d1.minusDays(1), 9_000_000_000L));

        job.run(ctx);

        assertThat(count(d1)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM known_gap WHERE dataset = 'HOT_RANK' AND gap_date = ?",
                Integer.class, java.sql.Date.valueOf(d1))).isZero(); // 驗證不過不是「沒有資料」，下次重查
    }

    @Test
    void blockedEndpointStopsImmediately() {
        when(client.get(anyString())).thenThrow(new OfficialException("官方端點 HTTP 403", true));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> job.run(ctx)).isInstanceOf(OfficialException.class);
        verify(client, times(1)).get(anyString());
        verify(client, never()).get(contains("tpex"));
    }

    private int count(LocalDate d) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM hot_rank WHERE trade_date = ?", Integer.class,
                java.sql.Date.valueOf(d));
        return n == null ? 0 : n;
    }

    private static String roc(LocalDate d) {
        return (d.getYear() - 1911) + "/" + String.format("%02d/%02d", d.getMonthValue(), d.getDayOfMonth());
    }
}
