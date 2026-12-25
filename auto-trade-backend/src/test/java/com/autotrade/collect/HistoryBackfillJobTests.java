package com.autotrade.collect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import com.autotrade.finmind.FinmindException;
import com.autotrade.job.JobContext;

/** 歷史回補的「已知缺口」：查過確定沒有的日期，下次不再查（需要 PostgreSQL，CI 會提供） */
@SpringBootTest
@Import(FakeFinmindConfig.class)
class HistoryBackfillJobTests {

    @Autowired
    private HistoryBackfillJob job;
    @Autowired
    private FakeFinmindClient finmind;
    @Autowired
    private JdbcTemplate jdbc;

    private final JobContext ctx = new JobContext(text -> {
    });
    private List<Map<String, Object>> savedWatchlist;

    @BeforeEach
    void setUp() {
        finmind.reset();
        // 只留一檔，測試跑得快；結束後還原原本的追蹤清單
        savedWatchlist = jdbc.queryForList("SELECT stock_id, tier, note FROM watch_stock");
        jdbc.update("DELETE FROM watch_stock");
        jdbc.update("INSERT INTO watch_stock (stock_id, tier) VALUES ('0050', 'WATCH')");
        jdbc.update("DELETE FROM known_gap");
    }

    @AfterEach
    void restore() {
        jdbc.update("DELETE FROM watch_stock");
        for (Map<String, Object> w : savedWatchlist) {
            jdbc.update("INSERT INTO watch_stock (stock_id, tier, note) VALUES (?, ?, ?)", w.get("stock_id"),
                    w.get("tier"), w.get("note"));
        }
        jdbc.update("DELETE FROM known_gap");
    }

    @Test
    void datesTheSourceDoesNotHaveAreNotQueriedAgain() {
        // 來源什麼都沒有（例如 ETF 沒有本益比、月營收）
        job.run(ctx);
        assertThat(finmind.calls).contains("TaiwanStockPER|0050", "TaiwanStockMonthRevenue|0050");
        assertThat(gapCount("STOCK_VALUATION", "0050")).isPositive();
        assertThat(gapCount(HistoryBackfillJob.REVENUE_GAP, "0050")).isPositive();

        finmind.reset();
        job.run(ctx);
        assertThat(finmind.calls).isEmpty();
    }

    @Test
    void failedQueriesAreNotRememberedAsGaps() {
        finmind.fail("TaiwanStockPER", "0050", new FinmindException(500, "boom"));

        assertThatThrownBy(() -> job.run(ctx)).isInstanceOf(IllegalStateException.class);
        assertThat(gapCount("STOCK_VALUATION", "0050")).isZero();
        // 其他成功（但沒有資料）的項目照樣記錄
        assertThat(gapCount("STOCK_DAILY", "0050")).isPositive();

        finmind.reset();
        job.run(ctx);
        assertThat(finmind.calls).containsOnly("TaiwanStockPER|0050");
    }

    private int gapCount(String dataset, String id) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM known_gap WHERE dataset = ? AND item_id = ?",
                Integer.class, dataset, id);
        return n == null ? 0 : n;
    }
}
