package com.autotrade.collect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Date;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import com.autotrade.events.EventRepository;
import com.autotrade.events.MarketEvent;
import com.autotrade.events.MopsFetcher;
import com.autotrade.job.JobContext;
import com.autotrade.watch.WatchlistRepository;

/** 行事曆排程（需要 PostgreSQL，CI 會提供） */
@SpringBootTest
@Import(FakeFinmindConfig.class)
class MarketEventsJobTests {

    private static final LocalDate TODAY = LocalDate.of(2026, 10, 19);

    @Autowired
    private FakeFinmindClient finmind;
    @Autowired
    private WatchlistRepository watchlist;
    @Autowired
    private EventRepository events;
    @Autowired
    private JdbcTemplate jdbc;

    private final StringBuilder log = new StringBuilder();
    private final JobContext ctx = new JobContext(text -> {
        log.setLength(0);
        log.append(text);
    });

    private static final String MOPS = """
            <table><tr><th>公司代號</th><th>公司名稱</th><th>召開法人說明會日期</th><th>召開法人說明會時間</th>
            <th>召開法人說明會地點</th><th>法人說明會擇要訊息</th></tr>
            <tr><td>2330</td><td>台積電</td><td>115/10/23</td><td>14:00</td><td>台北</td><td>第三季營運</td></tr>
            <tr><td>9958</td><td>不追蹤</td><td>115/10/24</td><td>14:00</td><td>台北</td><td>不追蹤的不留</td></tr>
            <tr><td>2454</td><td>聯發科</td><td>115/06/01</td><td>14:00</td><td>台北</td><td>太久以前的不留</td></tr>
            </table>
            """;

    private MarketEventsJob job(MopsFetcher mops) {
        MarketEventsJob job = new MarketEventsJob(finmind, watchlist, events, mops, jdbc);
        job.pauseMillis = 0;
        return job;
    }

    @BeforeEach
    void setUp() {
        finmind.reset();
        jdbc.update("DELETE FROM market_event");
        Map<String, Object> row = new HashMap<>();
        row.put("stock_id", "2330");
        row.put("CashEarningsDistribution", 5.0);
        row.put("CashExDividendTradingDate", "2026-12-17");
        row.put("CashDividendPaymentDate", "2027-01-08");
        finmind.put("TaiwanStockDividend", "2330", List.of(row));
    }

    @Test
    void collectsDividendsConferencesRulesAndMacro() {
        AtomicInteger posts = new AtomicInteger();
        job((u, f) -> {
            posts.incrementAndGet();
            return MOPS;
        }).run(ctx, TODAY);

        List<Map<String, Object>> all = events.between(TODAY.minusDays(7), TODAY.plusMonths(13));
        assertThat(all).filteredOn(e -> "2330".equals(e.get("stockId")))
                .extracting(e -> e.get("kind"))
                .containsExactlyInAnyOrder(MarketEvent.CONFERENCE, MarketEvent.EX_DIVIDEND, MarketEvent.DIV_PAY);
        assertThat(all).noneMatch(e -> "9958".equals(e.get("stockId")) || "2454".equals(e.get("stockId")));
        assertThat(all).anyMatch(e -> MarketEvent.REVENUE.equals(e.get("kind")) && "2026-11-10".equals(e.get("date")));
        assertThat(all).anyMatch(e -> MarketEvent.FOMC.equals(e.get("kind")) && "2026-10-28".equals(e.get("date")));
        assertThat(posts.get()).isEqualTo(2); // 上市、上櫃各一次
        assertThat(finmind.calls).contains("TaiwanStockDividend|2330");
    }

    @Test
    void blockedMopsKeepsYesterdaysConferencesAndStopsCalling() {
        events.upsert(List.of(new MarketEvent(TODAY.plusDays(3), MarketEvent.CONFERENCE, "2330", "法說會", "昨天收的", null,
                "14:00", "公開資訊觀測站", null)));
        AtomicInteger posts = new AtomicInteger();
        MopsFetcher blocked = (u, f) -> {
            posts.incrementAndGet();
            throw new MopsFetcher.MopsException(429, "公開資訊觀測站回應 429");
        };
        assertThatThrownBy(() -> job(blocked).run(ctx, TODAY)).isInstanceOf(IllegalStateException.class);
        assertThat(posts.get()).isEqualTo(1);
        Integer kept = jdbc.queryForObject("SELECT count(*) FROM market_event WHERE kind = 'CONFERENCE' AND event_date = ?",
                Integer.class, Date.valueOf(TODAY.plusDays(3)));
        assertThat(kept).isEqualTo(1);
        // 其他來源照常
        assertThat(jdbc.queryForObject("SELECT count(*) FROM market_event WHERE kind = 'EX_DIVIDEND'", Integer.class))
                .isEqualTo(1);
        assertThat(log.toString()).contains("保留上次的資料");
    }
}
