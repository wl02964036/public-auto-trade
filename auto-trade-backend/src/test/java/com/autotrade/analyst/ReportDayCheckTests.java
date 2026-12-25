package com.autotrade.analyst;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Date;
import java.time.LocalDate;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import com.autotrade.collect.FakeFinmindConfig;

/** 休市日不寫盤前／盤後報告（需要 PostgreSQL，CI 會提供） */
@SpringBootTest
@Import(FakeFinmindConfig.class)
class ReportDayCheckTests {

    // 用遠在未來的日子，不跟其他測試的資料重疊
    private static final LocalDate THU = LocalDate.of(2099, 10, 22);
    private static final LocalDate FRI = THU.plusDays(1); // 颱風假：日曆有、沒有收盤
    private static final LocalDate MON = THU.plusDays(4); // 國定假日：日曆沒有
    private static final LocalDate TUE = THU.plusDays(5);

    @Autowired
    private ReportDayCheck check;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        cleanUp();
        for (LocalDate d : new LocalDate[] { THU, FRI, TUE }) {
            jdbc.update("INSERT INTO trading_day (trade_date) VALUES (?) ON CONFLICT DO NOTHING", Date.valueOf(d));
        }
        jdbc.update("""
                INSERT INTO index_daily (index_id, trade_date, open, high, low, close)
                VALUES ('TAIEX', ?, 100, 100, 100, 100) ON CONFLICT DO NOTHING
                """, Date.valueOf(THU));
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM trading_day WHERE trade_date >= ?", Date.valueOf(THU));
        jdbc.update("DELETE FROM index_daily WHERE trade_date >= ?", Date.valueOf(THU));
    }

    @Test
    void skipsHolidaysAndTyphoonDaysWithoutAClose() {
        // 平常的交易日：有收盤就寫
        assertThat(check.skipReason("POSTMARKET", THU)).isEmpty();
        assertThat(check.skipReason("PREMARKET", THU)).isEmpty();
        // 颱風假：日曆上是交易日，盤前照寫（早上還不知道），盤後沒有收盤就不寫
        assertThat(check.skipReason("PREMARKET", FRI)).isEmpty();
        assertThat(check.skipReason("POSTMARKET", FRI)).get().asString().contains("沒有加權指數收盤資料");
        // 國定假日：日曆沒有，盤前盤後都不寫
        assertThat(check.skipReason("PREMARKET", MON)).get().asString().contains("休市");
        assertThat(check.skipReason("POSTMARKET", MON)).get().asString().contains("休市");
        // 週報、對話不受影響
        assertThat(check.skipReason("WEEKLY", MON)).isEmpty();
    }
}
