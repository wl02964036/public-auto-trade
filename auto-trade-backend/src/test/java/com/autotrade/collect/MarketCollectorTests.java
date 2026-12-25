package com.autotrade.collect;

import static com.autotrade.collect.FakeFinmindClient.insti;
import static com.autotrade.collect.FakeFinmindClient.margin;
import static com.autotrade.collect.FakeFinmindClient.price;
import static com.autotrade.collect.FakeFinmindClient.revenue;
import static com.autotrade.collect.FakeFinmindClient.shareholding;
import static com.autotrade.collect.FakeFinmindClient.shortBalance;
import static com.autotrade.collect.FakeFinmindClient.totalInsti;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import com.autotrade.finmind.FinmindException;
import com.autotrade.job.JobContext;

/** 收集器的驗證規則（需要 PostgreSQL，CI 會提供） */
@SpringBootTest
@Import(FakeFinmindConfig.class)
class MarketCollectorTests {

    private static final LocalDate START = LocalDate.of(2026, 10, 1);
    private static final LocalDate END = LocalDate.of(2026, 10, 8);

    @Autowired
    private MarketCollector collector;
    @Autowired
    private FakeFinmindClient finmind;
    @Autowired
    private JdbcTemplate jdbc;

    private final JobContext ctx = new JobContext(text -> {
    });

    @BeforeEach
    void setUp() {
        finmind.reset();
        for (String table : List.of("stock_daily", "index_daily", "stock_institutional", "market_institutional",
                "stock_margin", "market_margin", "stock_valuation", "stock_revenue", "stock_news",
                "stock_shareholding", "stock_short_balance", "stock_financial")) {
            jdbc.update("DELETE FROM " + table);
        }
    }

    @Test
    void pricesAreInsertedOnceAndNeverOverwritten() {
        finmind.put("TaiwanStockPrice", "2330", List.of(
                price("2330", "2026-10-01", 2490, 2510, 2485, 2510, 30, 20666092, 51702445610L),
                price("2330", "2026-10-02", 2505, 2515, 2495, 2500, -10, 15792206, 39508159297L)));

        assertThat(collector.stockPrice("2330", START, END, ctx).inserted()).isEqualTo(2);

        // 第二次來源給了不同的收盤價：已存在的資料不能被蓋掉
        finmind.put("TaiwanStockPrice", "2330", List.of(
                price("2330", "2026-10-01", 1, 9999, 1, 9999, 0, 1, 1)));
        CollectResult again = collector.stockPrice("2330", START, END, ctx);
        assertThat(again.inserted()).isZero();
        assertThat(again.existing()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT close FROM stock_daily WHERE stock_id='2330' AND trade_date='2026-10-01'",
                Double.class)).isEqualTo(2510.0);
    }

    @Test
    void rowsThatAreNotWhatWeAskedForAreRejected() {
        finmind.put("TaiwanStockPrice", "2330", List.of(
                price("2317", "2026-10-02", 200, 201, 199, 200, 0, 1, 1),        // 代號不符
                price("2330", "2026-09-01", 2490, 2510, 2485, 2510, 30, 1, 1),   // 日期不在查詢區間
                price("2330", "2026-10-03", 2490, 2480, 2485, 2510, 30, 1, 1),   // 最高價比收盤低
                price("2330", "2026-10-05", 0, 0, 0, 0, 0, 0, 0)));              // 價格為 0

        CollectResult r = collector.stockPrice("2330", START, END, ctx);
        assertThat(r.inserted()).isZero();
        assertThat(r.rejected()).isEqualTo(4);
    }

    @Test
    void marginIdentityMustHold() {
        finmind.put("TaiwanStockMarginPurchaseShortSale", "2330", List.of(
                // 2026-10-07 實際資料：30500 + 652 − 736 − 138 = 30278；49 + 2 − 1 − 0 = 50
                margin("2330", "2026-10-07", 652, 736, 138, 30500, 30278, 1, 2, 0, 49, 50),
                // 故意改錯今日餘額
                margin("2330", "2026-10-08", 1699, 361, 30, 30278, 99999, 0, 0, 0, 50, 50)));

        CollectResult r = collector.stockMargin("2330", START, END, ctx);
        assertThat(r.inserted()).isEqualTo(1);
        assertThat(r.rejected()).isEqualTo(1);
    }

    @Test
    void marketInstitutionalDayIsSkippedWhenTotalDoesNotAddUp() {
        finmind.put("TaiwanStockTotalInstitutionalInvestors", "", List.of(
                totalInsti("2026-10-07", "Dealer_self", 100, 10),
                totalInsti("2026-10-07", "Foreign_Investor", 200, 20),
                totalInsti("2026-10-07", "total", 300, 30),
                totalInsti("2026-10-08", "Dealer_self", 100, 10),
                totalInsti("2026-10-08", "Foreign_Investor", 200, 20),
                totalInsti("2026-10-08", "total", 999, 30)));

        CollectResult r = collector.marketInstitutional(START, END, ctx);
        assertThat(r.inserted()).isEqualTo(3);
        assertThat(r.rejected()).isEqualTo(3);
    }

    @Test
    void foreignDealerSelfIsNotCountedTwiceInMarketTotal() {
        // 外資自營商已包含在自營商裡，證交所合計不重複計算
        finmind.put("TaiwanStockTotalInstitutionalInvestors", "", List.of(
                totalInsti("2026-10-07", "Dealer_self", 100, 10),
                totalInsti("2026-10-07", "Foreign_Investor", 200, 20),
                totalInsti("2026-10-07", "Foreign_Dealer_Self", 7, 3),
                totalInsti("2026-10-07", "total", 300, 30)));

        CollectResult r = collector.marketInstitutional(START, END, ctx);
        assertThat(r.inserted()).isEqualTo(4);
        assertThat(r.rejected()).isZero();
    }

    @Test
    void marketMarginMoneyAllowsThousandRoundingButSharesMustMatch() {
        finmind.put("TaiwanStockTotalMarginPurchaseShortSale", "", List.of(
                // FinMind 2023-11-08 實際資料：預期 226134897000、實際 226134896000（差 1 千元）
                totalMargin("2023-11-08", "MarginPurchaseMoney", 11807946000L, 10288744000L, 104393000L,
                        224720088000L, 226134896000L),
                totalMargin("2023-11-08", "MarginPurchase", 247954, 213425, 3303, 7479771, 7510997),
                totalMargin("2023-11-08", "ShortSale", 18423, 20483, 1315, 326587, 327332),
                totalMargin("2023-11-09", "MarginPurchaseMoney", 1000, 0, 0, 0, 4000), // 差 3 千元：不寫
                totalMargin("2023-11-09", "MarginPurchase", 10, 5, 1, 3000, 3005))); // 張數差 1：不寫

        CollectResult r = collector.marketMargin(LocalDate.parse("2023-11-01"), LocalDate.parse("2023-11-30"), ctx);
        assertThat(r.inserted()).isEqualTo(3);
        assertThat(r.rejected()).isEqualTo(2);
    }

    private static java.util.Map<String, Object> totalMargin(String date, String name, long buy, long sell,
            long repay, long prev, long today) {
        return new java.util.HashMap<>(java.util.Map.of("date", date, "name", name, "buy", buy, "sell", sell,
                "Return", repay, "YesBalance", prev, "TodayBalance", today));
    }

    @Autowired
    private MarketDataRepository repository;

    @Test
    void backfillTreatsIncompleteMarketMarginDaysAsMissing() {
        jdbc.update("INSERT INTO market_margin (trade_date, item, buy, sell, repayment, prev_balance, balance) VALUES "
                + "('2026-10-01','MarginPurchase',1,1,0,1,1),('2026-10-01','ShortSale',1,1,0,1,1),"
                + "('2026-10-01','MarginPurchaseMoney',1,1,0,1,1),"
                + "('2026-10-02','MarginPurchase',1,1,0,1,1),('2026-10-02','ShortSale',1,1,0,1,1)");
        jdbc.update("INSERT INTO stock_daily (stock_id, trade_date, open, high, low, close) VALUES "
                + "('2330','2026-10-01',1,1,1,1)");

        assertThat(repository.presentDates(MarketDataRepository.DatedTable.MARKET_MARGIN, null, START, END))
                .containsExactly(LocalDate.parse("2026-10-01"));
        assertThat(repository.presentDates(MarketDataRepository.DatedTable.STOCK_DAILY, "2330", START, END))
                .containsExactly(LocalDate.parse("2026-10-01"));
        assertThat(repository.presentDates(MarketDataRepository.DatedTable.STOCK_DAILY, "2317", START, END))
                .isEmpty();
    }

    @Test
    void unknownInvestorTypeIsRejected() {
        finmind.put("TaiwanStockInstitutionalInvestorsBuySell", "2330", List.of(
                insti("2330", "2026-10-07", "Foreign_Investor", 9935838, 11099189),
                insti("2330", "2026-10-07", "Something_New", 1, 1)));

        CollectResult r = collector.stockInstitutional("2330", START, END, ctx);
        assertThat(r.inserted()).isEqualTo(1);
        assertThat(r.rejected()).isEqualTo(1);
    }

    @Test
    void revenueMonthMustMatchPostedDate() {
        finmind.put("TaiwanStockMonthRevenue", "2330", List.of(
                revenue("2330", "2026-10-01", 511857399000L, 2026, 9),
                revenue("2330", "2026-09-01", 1L, 2026, 3)));

        CollectResult r = collector.revenue("2330", LocalDate.of(2026, 6, 1), END, ctx);
        assertThat(r.inserted()).isEqualTo(1);
        assertThat(r.rejected()).isEqualTo(1);
    }

    @Test
    void quotaExceededStopsTheWholeRun() {
        finmind.fail("TaiwanStockPrice", "2330", new FinmindException(402, "limit"));
        CollectRun run = new CollectRun(ctx);
        assertThatThrownBy(() -> run.step("2330", () -> collector.stockPrice("2330", START, END, ctx)))
                .isInstanceOf(FinmindException.class);
    }

    @Test
    void otherErrorsAreCountedAndFailTheRunAtTheEnd() {
        finmind.fail("TaiwanStockPrice", "2330", new FinmindException(500, "boom"));
        CollectRun run = new CollectRun(ctx);
        run.step("2330", () -> collector.stockPrice("2330", START, END, ctx));
        run.step("2317", () -> collector.stockPrice("2317", START, END, ctx));
        assertThatThrownBy(run::finish).hasMessageContaining("1 項收集失敗");
    }

    @Test
    void shareholdingMatchesTheDocumentedExampleAndIsNeverOverwritten() {
        // FinMind 文件範例：外資 19,621,337,616 股、發行 25,930,380,458 股、比例 75.66（計算 75.669）
        finmind.put("TaiwanStockShareholding", "2330", List.of(
                shareholding("2330", "2026-10-02", 19_621_337_616L, 75.66, 25_930_380_458L)));

        assertThat(collector.shareholding("2330", START, END, ctx).inserted()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT foreign_ratio FROM stock_shareholding WHERE stock_id='2330'",
                Double.class)).isEqualTo(75.66);

        finmind.put("TaiwanStockShareholding", "2330", List.of(
                shareholding("2330", "2026-10-02", 1, 0.0, 25_930_380_458L)));
        CollectResult again = collector.shareholding("2330", START, END, ctx);
        assertThat(again.inserted()).isZero();
        assertThat(again.existing()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT foreign_shares FROM stock_shareholding WHERE stock_id='2330'",
                Long.class)).isEqualTo(19_621_337_616L);
    }

    @Test
    void shareholdingRowsThatDoNotAddUpAreRejected() {
        finmind.put("TaiwanStockShareholding", "2330", List.of(
                shareholding("2317", "2026-10-02", 100, 10.0, 1000),          // 代號不符
                shareholding("2330", "2026-10-02", 100, 20.0, 1000),          // 比例跟股數對不上（應為 10%）
                shareholding("2330", "2026-10-05", 2000, 100.0, 1000),        // 外資持股比發行股數多
                shareholding("2330", "2026-10-06", 100, 10.0, 0)));           // 發行股數為 0

        CollectResult r = collector.shareholding("2330", START, END, ctx);
        assertThat(r.inserted()).isZero();
        assertThat(r.rejected()).isEqualTo(4);
    }

    @Test
    void shortBalancesFromRealDataPassBothIdentities() {
        // 2330 實際資料：2026-10-06 與 2026-10-08（10-13 有現券償還 7,000，也一起驗）
        finmind.put("TaiwanDailyShortSaleBalances", "2330", List.of(
                shortBalance("2330", "2026-10-06", 46000, 7000, 4000, 0, 49000,
                        14202514, 306000, 1161000, 0, 13347514),
                shortBalance("2330", "2026-10-08", 50000, 8000, 13000, 0, 45000,
                        12232514, 5000, 252000, 0, 11985514)));
        assertThat(collector.shortBalance("2330", START, END, ctx).inserted()).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT sbl_balance FROM stock_short_balance WHERE stock_id='2330' "
                + "AND trade_date='2026-10-08'", Long.class)).isEqualTo(11985514L);

        finmind.put("TaiwanDailyShortSaleBalances", "2330", List.of(
                shortBalance("2330", "2026-10-13", 39000, 1000, 10000, 7000, 23000,
                        11995514, 42000, 6000, 0, 12031514)));
        assertThat(collector.shortBalance("2330", START, LocalDate.of(2026, 10, 13), ctx).inserted()).isEqualTo(1);
    }

    @Test
    void shortBalancesThatDoNotAddUpAreRejected() {
        finmind.put("TaiwanDailyShortSaleBalances", "2330", List.of(
                // 融券少算現券償還
                shortBalance("2330", "2026-10-02", 39000, 1000, 10000, 0, 23000, 100, 0, 0, 0, 100),
                // 借券賣出餘額對不上
                shortBalance("2330", "2026-10-05", 0, 0, 0, 0, 0, 11995514, 42000, 6000, 0, 12000000),
                // 代號不符
                shortBalance("2317", "2026-10-06", 0, 0, 0, 0, 0, 0, 0, 0, 0, 0)));
        CollectResult r = collector.shortBalance("2330", START, END, ctx);
        assertThat(r.inserted()).isZero();
        assertThat(r.rejected()).isEqualTo(3);
    }

    @Test
    void financialsOnlyAcceptQuarterEnds() {
        // 2330 實際資料（2026 Q2）
        finmind.put("TaiwanStockFinancialStatements", "2330", List.of(
                java.util.Map.of("date", "2026-06-30", "stock_id", "2330", "type", "EPS", "value", 27.25),
                java.util.Map.of("date", "2026-06-30", "stock_id", "2330", "type", "Revenue", "value", 1270380250000.0),
                java.util.Map.of("date", "2026-06-15", "stock_id", "2330", "type", "EPS", "value", 1.0),
                java.util.Map.of("date", "2026-06-30", "stock_id", "2317", "type", "EPS", "value", 1.0)));
        CollectResult r = collector.financials("2330", LocalDate.of(2026, 1, 1), LocalDate.of(2026, 10, 15), ctx);
        assertThat(r.inserted()).isEqualTo(2);
        assertThat(r.rejected()).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT value FROM stock_financial WHERE stock_id='2330' AND item='EPS'",
                Double.class)).isEqualTo(27.25);
        assertThat(collector.financials("2330", LocalDate.of(2026, 1, 1), LocalDate.of(2026, 10, 15), ctx)
                .inserted()).isZero();
    }
}
