package com.autotrade.collect;

import static com.autotrade.collect.FakeFinmindClient.dividend;
import static com.autotrade.collect.FakeFinmindClient.price;
import static com.autotrade.collect.FakeFinmindClient.split;
import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Date;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import com.autotrade.job.JobContext;

/** 選股資料：熱門股的日 K 與「跳空才查」的除權息結果（需要 PostgreSQL，CI 會提供） */
@SpringBootTest
@Import(FakeFinmindConfig.class)
class ScreenDataJobTests {

    private static final String ID = "9901";

    @Autowired
    private ScreenDataJob job;
    @Autowired
    private FakeFinmindClient finmind;
    @Autowired
    private JdbcTemplate jdbc;

    private final JobContext ctx = new JobContext(text -> {
    });
    private final LocalDate d1 = Clock.today().minusDays(35);
    private final LocalDate d2 = d1.plusDays(1);
    private final LocalDate d3 = d1.plusDays(2);

    @BeforeEach
    void setUp() {
        finmind.reset();
        jdbc.update("DELETE FROM hot_rank");
        jdbc.update("DELETE FROM stock_daily WHERE stock_id = ?", ID);
        jdbc.update("DELETE FROM stock_dividend_result WHERE stock_id = ?", ID);
        jdbc.update("DELETE FROM known_gap WHERE item_id = ?", ID);
        for (LocalDate d : List.of(d1, d2, d3)) {
            jdbc.update("INSERT INTO trading_day (trade_date) VALUES (?) ON CONFLICT DO NOTHING", Date.valueOf(d));
        }
        jdbc.update("INSERT INTO hot_rank (trade_date, rank, stock_id, market, trade_value) VALUES (?, 1, ?, 'twse', 1)",
                Date.valueOf(d3), ID);
    }

    @Test
    void fillsPricesAndLooksUpDividendsOnlyWhenPricesJump() {
        // 第 3 天收盤 99、前一天 102，但漲跌給 0 → 跳空（除息）
        finmind.put("TaiwanStockPrice", ID, List.of(
                price(ID, d1.toString(), 100, 101, 99, 100, 0, 1000, 100000),
                price(ID, d2.toString(), 100, 103, 100, 102, 2, 1000, 102000),
                price(ID, d3.toString(), 99, 100, 98, 99, 0, 1000, 99000)));
        finmind.put("TaiwanStockDividendResult", ID, List.of(dividend(ID, d3.toString(), 102, 99)));

        job.run(ctx);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM stock_daily WHERE stock_id = ?", Integer.class, ID))
                .isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT after_price FROM stock_dividend_result WHERE stock_id = ?",
                Double.class, ID)).isEqualTo(99.0);

        finmind.reset();
        job.run(ctx);
        assertThat(finmind.calls).isEmpty();
    }

    @Test
    void noJumpMeansNoDividendQuery() {
        finmind.put("TaiwanStockPrice", ID, List.of(
                price(ID, d1.toString(), 100, 101, 99, 100, 0, 1000, 100000),
                price(ID, d2.toString(), 100, 103, 100, 102, 2, 1000, 102000)));

        job.run(ctx);

        assertThat(finmind.calls).containsOnly("TaiwanStockPrice|" + ID);
    }

    @Test
    void jumpsWithoutAnyEventAreRememberedNotRequeried() {
        finmind.put("TaiwanStockPrice", ID, List.of(
                price(ID, d1.toString(), 100, 101, 99, 100, 0, 1000, 100000),
                price(ID, d2.toString(), 50, 51, 49, 50, 0, 1000, 50000))); // 例如減資，查不到除權息也查不到面額變更

        job.run(ctx);
        assertThat(finmind.calls).containsExactly("TaiwanStockPrice|" + ID, "TaiwanStockDividendResult|" + ID,
                "TaiwanStockSplitPrice|" + ID);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM known_gap WHERE dataset = 'PRICE_JUMP' AND item_id = ?",
                Integer.class, ID)).isEqualTo(1);

        finmind.reset();
        job.run(ctx);
        assertThat(finmind.calls).isEmpty();
    }

    @Test
    void parValueChangesAreLookedUpWhenThereIsNoDividend() {
        // 5904 面額變更：720 → 參考價 72，恢復交易當天漲停 79.2（漲跌 7.2）
        finmind.put("TaiwanStockPrice", ID, List.of(
                price(ID, d1.toString(), 700, 740, 690, 720, 41, 1000, 720000),
                price(ID, d2.toString(), 79.2, 79.2, 79.2, 79.2, 7.2, 1000, 79200)));
        finmind.put("TaiwanStockSplitPrice", ID, List.of(split(ID, d2.toString(), "面額變更", 720, 72)));

        job.run(ctx);

        assertThat(jdbc.queryForObject("SELECT kind FROM stock_dividend_result WHERE stock_id = ?", String.class, ID))
                .isEqualTo("面額變更");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM known_gap WHERE dataset = 'PRICE_JUMP' AND item_id = ?",
                Integer.class, ID)).isZero();
    }

    @Test
    void exDatesOnDaysWithoutPricesAreFound() {
        // 2891：除息日 2026-07-10 休市（這裡用 d2 沒有日 K 模擬），d3 才交易；除權息要查 d1 之後到 d3 的區間
        finmind.put("TaiwanStockPrice", ID, List.of(
                price(ID, d1.toString(), 70, 71, 69, 69.9, -1.4, 1000, 69900),
                price(ID, d3.toString(), 67, 67.5, 66, 66.5, -0.9, 1000, 66500)));
        finmind.put("TaiwanStockDividendResult", ID, List.of(dividend(ID, d2.toString(), 69.9, 67.39)));

        job.run(ctx);

        assertThat(finmind.calls).doesNotContain("TaiwanStockSplitPrice|" + ID);
        assertThat(jdbc.queryForObject("SELECT ex_date FROM stock_dividend_result WHERE stock_id = ?", Date.class, ID)
                .toLocalDate()).isEqualTo(d2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM known_gap WHERE dataset = 'PRICE_JUMP' AND item_id = ?",
                Integer.class, ID)).isZero();
    }

    @Test
    void noTradeDaysDoNotCountAsJumps() {
        // 2317 2025-07-30：FinMind 給 0 價（不寫入），隔天漲跌給 0 → 不算跳空，不必查除權息
        finmind.put("TaiwanStockPrice", ID, List.of(
                price(ID, d1.toString(), 175, 175.5, 171, 171.5, -4.5, 1000, 171500),
                price(ID, d2.toString(), 0, 0, 0, 0, 0, 0, 0),
                price(ID, d3.toString(), 178, 179, 176, 178, 0, 1000, 178000)));

        job.run(ctx);

        assertThat(finmind.calls).containsOnly("TaiwanStockPrice|" + ID);
    }

    @Test
    void recentMissingDaysAreRetriedNotRememberedAsGaps() {
        // FinMind 有時晚一點才補上最近幾天的日 K：最近 7 天查不到的不記缺口，跳空也先不記，下次再查
        LocalDate r1 = Clock.today().minusDays(3);
        LocalDate r2 = r1.plusDays(1);
        LocalDate r3 = r1.plusDays(2);
        List<LocalDate> added = new java.util.ArrayList<>();
        for (LocalDate d : List.of(r1, r2, r3)) {
            if (jdbc.update("INSERT INTO trading_day (trade_date) VALUES (?) ON CONFLICT DO NOTHING",
                    Date.valueOf(d)) == 1) {
                added.add(d);
            }
        }
        try {
            finmind.put("TaiwanStockPrice", ID, List.of(
                    price(ID, r1.toString(), 100, 101, 99, 100, 0, 1000, 100000),
                    price(ID, r3.toString(), 110, 111, 109, 110, 3, 1000, 110000)));

            job.run(ctx);

            assertThat(jdbc.queryForObject(
                    "SELECT count(*) FROM known_gap WHERE dataset = 'STOCK_DAILY' AND item_id = ? AND gap_date = ?",
                    Integer.class, ID, Date.valueOf(r2))).isZero();
            assertThat(jdbc.queryForObject(
                    "SELECT count(*) FROM known_gap WHERE dataset = 'STOCK_DAILY' AND item_id = ? AND gap_date = ?",
                    Integer.class, ID, Date.valueOf(d1))).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM known_gap WHERE dataset = 'PRICE_JUMP' AND item_id = ?",
                    Integer.class, ID)).isZero();

            finmind.reset();
            job.run(ctx);
            assertThat(finmind.calls).contains("TaiwanStockPrice|" + ID);
        } finally {
            for (LocalDate d : added) {
                jdbc.update("DELETE FROM trading_day WHERE trade_date = ?", Date.valueOf(d));
            }
        }
    }
}
