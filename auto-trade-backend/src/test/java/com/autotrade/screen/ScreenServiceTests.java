package com.autotrade.screen;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.sql.Date;
import java.time.LocalDate;
import java.time.ZoneId;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import com.autotrade.collect.FakeFinmindConfig;

/** 選股清單：今日清單只讀一年多的日 K、資料沒變就不重算（需要 PostgreSQL，CI 會提供） */
@SpringBootTest
@Import(FakeFinmindConfig.class)
class ScreenServiceTests {

    private static final String ID = "9971";
    private static final int DAYS = 600;

    @Autowired
    private ScreenService service;
    @Autowired
    private JdbcTemplate jdbc;

    private final LocalDate last = LocalDate.now(ZoneId.of("Asia/Taipei")).minusDays(1);

    /** 第 k 天的收盤：100～149 來回（整數，落在升降單位上） */
    private static double close(int k) {
        int m = k % 100;
        return 100 + (m < 50 ? m : 99 - m);
    }

    @BeforeEach
    void setUp() {
        cleanUp();
        jdbc.update("DELETE FROM hot_rank");
        jdbc.update("INSERT INTO hot_rank (trade_date, rank, stock_id, market, trade_value) VALUES (?, 1, ?, 'twse', 1)",
                Date.valueOf(last), ID);
        // 每個日曆天都有日 K（不管測試資料庫的交易日曆有哪些天都接得起來）
        for (int k = 0; k < DAYS; k++) {
            LocalDate d = last.minusDays(DAYS - 1 - k);
            double c = close(k);
            double o = k == 0 ? c : close(k - 1);
            jdbc.update("""
                    INSERT INTO stock_daily (stock_id, trade_date, open, high, low, close, change)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    """, ID, Date.valueOf(d), o, Math.max(o, c), Math.min(o, c), c, k == 0 ? null : c - o);
        }
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM stock_daily WHERE stock_id IN (?, '9972')", ID);
        jdbc.update("DELETE FROM hot_rank WHERE stock_id = ?", ID);
    }

    @Test
    void todayHasYearLongMetricsAndIsCachedUntilTheDataChanges() {
        ScreenService.Today t = service.today();
        assertThat(t.date()).isEqualTo(last);
        ScreenEngine.Metrics m = t.rows().get(0).metrics();
        // 一年內最高收盤 149（最高價也是 149）
        assertThat(m.fromHigh()).isCloseTo((close(DAYS - 1) / 149.0 - 1) * 100, within(1e-9));
        assertThat(m.mom6m()).isNotNull();
        assertThat(m.distQ()).isNotNull();

        // 資料沒變：同一份結果
        assertThat(service.today()).isSameAs(t);

        // 有新的日 K：重算
        jdbc.update("INSERT INTO stock_daily (stock_id, trade_date, open, high, low, close) VALUES ('9972', ?, 1, 1, 1, 1)",
                Date.valueOf(last));
        assertThat(service.today()).isNotSameAs(t);
    }
}
