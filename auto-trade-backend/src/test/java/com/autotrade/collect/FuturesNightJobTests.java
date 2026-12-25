package com.autotrade.collect;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import com.autotrade.job.JobContext;

/** 台指期夜盤（需要 PostgreSQL，CI 會提供） */
@SpringBootTest
@Import(FakeFinmindConfig.class)
class FuturesNightJobTests {

    @Autowired
    private FuturesNightJob job;
    @Autowired
    private FakeFinmindClient finmind;
    @Autowired
    private JdbcTemplate jdbc;

    private final JobContext ctx = new JobContext(t -> {
    });

    /** 2026-10 用 GitHub Actions 查到的實際回應格式 */
    private static Map<String, Object> row(String date, String contract, double close, double spread, long volume,
            String session) {
        Map<String, Object> m = new HashMap<>();
        m.put("date", date);
        m.put("futures_id", "TX");
        m.put("contract_date", contract);
        m.put("open", close + 1000);
        m.put("max", close + 1100);
        m.put("min", close - 30);
        m.put("close", close);
        m.put("spread", spread);
        m.put("spread_per", -2.42);
        m.put("volume", volume);
        m.put("settlement_price", 0.0);
        m.put("open_interest", 0);
        m.put("trading_session", session);
        return m;
    }

    @BeforeEach
    void setUp() {
        finmind.reset();
        jdbc.update("DELETE FROM futures_night");
    }

    @Test
    void keepsTheMostTradedNightContractPerTradingDay() {
        finmind.put("TaiwanFuturesDaily", "TX", List.of(
                row("2026-10-19", "202610", 46140, -1144, 41046, "after_market"),
                row("2026-10-19", "202611", 46289, -1214, 2451, "after_market"),
                row("2026-10-19", "202610/202611", 149, 0, 99999, "after_market"),
                row("2026-10-16", "202610", 47242, 311, 63312, "position"),
                row("2026-10-16", "202610", 47366, 435, 41283, "after_market")));
        job.run(ctx, LocalDate.of(2026, 10, 19));
        List<Map<String, Object>> saved = jdbc.queryForList(
                "SELECT to_char(trade_date, 'YYYY-MM-DD') AS d, contract, close, change FROM futures_night ORDER BY 1");
        assertThat(saved).hasSize(2);
        assertThat(saved.get(1).get("d")).isEqualTo("2026-10-19");
        assertThat(saved.get(1).get("contract")).isEqualTo("202610");
        assertThat(((Number) saved.get(1).get("close")).doubleValue()).isEqualTo(46140.0);
        assertThat(((Number) saved.get(1).get("change")).doubleValue()).isEqualTo(-1144.0);
        assertThat(((Number) saved.get(0).get("close")).doubleValue()).isEqualTo(47366.0); // 夜盤，不是一般時段

        // 重跑：更新不重複
        job.run(ctx, LocalDate.of(2026, 10, 19));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM futures_night", Integer.class)).isEqualTo(2);
    }
}
