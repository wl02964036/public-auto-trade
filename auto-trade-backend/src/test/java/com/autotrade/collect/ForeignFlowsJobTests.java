package com.autotrade.collect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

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
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.autotrade.global.GlobalClient;
import com.autotrade.job.JobContext;

/** 外資期貨與匯率（需要 PostgreSQL，CI 會提供） */
@SpringBootTest
@Import(FakeFinmindConfig.class)
class ForeignFlowsJobTests {

    @MockitoBean
    private GlobalClient web;
    @Autowired
    private AdminSentimentController sentiment;
    @Autowired
    private ForeignFlowsJob job;
    @Autowired
    private FakeFinmindClient finmind;
    @Autowired
    private JdbcTemplate jdbc;

    private final JobContext ctx = new JobContext(t -> {
    });

    /** 2026-11 用 GitHub Actions 查到的實際回應格式 */
    private static Map<String, Object> oi(String date, String who, long longOi, long shortOi) {
        Map<String, Object> m = new HashMap<>();
        m.put("futures_id", "TX");
        m.put("date", date);
        m.put("institutional_investors", who);
        m.put("long_deal_volume", 100);
        m.put("long_deal_amount", 1000);
        m.put("short_deal_volume", 120);
        m.put("short_deal_amount", 1200);
        m.put("long_open_interest_balance_volume", longOi);
        m.put("long_open_interest_balance_amount", longOi * 8000);
        m.put("short_open_interest_balance_volume", shortOi);
        m.put("short_open_interest_balance_amount", shortOi * 8000);
        return m;
    }

    private static Map<String, Object> fx(String date, double buy, double sell) {
        Map<String, Object> m = new HashMap<>();
        m.put("date", date);
        m.put("currency", "USD");
        m.put("cash_buy", buy - 0.35);
        m.put("cash_sell", sell + 0.22);
        m.put("spot_buy", buy);
        m.put("spot_sell", sell);
        return m;
    }

    @BeforeEach
    void setUp() {
        finmind.reset();
        jdbc.update("DELETE FROM futures_institutional");
        jdbc.update("DELETE FROM fx_daily");
        jdbc.update("DELETE FROM market_sentiment");
        when(web.text(ForeignFlowsJob.PUT_CALL)).thenReturn("""
                [{"Date":"20261106","PutVolume":"1","CallVolume":"1","PutCallVolumeRatio%":"125.24","PutOI":"1","CallOI":"1","PutCallOIRatio%":"59.95"},
                {"Date":"20261105","PutCallVolumeRatio%":"-","PutCallOIRatio%":"-"}]
                """);
    }

    private static Map<String, Object> mtx(String date, String contract, String session, long openInterest) {
        return Map.of("futures_id", "MTX", "date", date, "contract_date", contract, "trading_session", session,
                "open_interest", openInterest);
    }

    private static Map<String, Object> mtxInst(String date, String who, long longOi, long shortOi) {
        Map<String, Object> m = oi(date, who, longOi, shortOi);
        m.put("futures_id", "MTX");
        return m;
    }

    @Test
    void computesRetailSentimentFromMiniFutures() {
        finmind.put("TaiwanFuturesInstitutionalInvestors", "TX", List.of(oi("2026-11-06", "外資", 18000, 56000)));
        finmind.put("TaiwanExchangeRate", "USD", List.of(fx("2026-11-06", 32.72, 32.82)));
        finmind.put("TaiwanFuturesDaily", "MTX", List.of(mtx("2026-11-06", "202611", "position", 40000),
                mtx("2026-11-06", "202611W2", "position", 10000), mtx("2026-11-06", "202611", "after_market", 999),
                mtx("2026-11-06", "202611/202612", "position", 777), mtx("2026-11-05", "202611", "position", 40000)));
        finmind.put("TaiwanFuturesInstitutionalInvestors", "MTX", List.of(mtxInst("2026-11-06", "外資", 5000, 15000),
                mtxInst("2026-11-06", "投信", 0, 100), mtxInst("2026-11-06", "自營商", 1000, 3900),
                mtxInst("2026-11-05", "外資", 1, 1)));
        job.run(ctx, LocalDate.of(2026, 11, 6));

        // 11/5 法人只到一筆、賣買權比不是數字：整天不收
        List<Map<String, Object>> rows = sentiment.list();
        assertThat(rows).hasSize(1);
        Map<String, Object> r = rows.get(0);
        // （19,000 − 6,000）÷ 50,000 = 26%
        assertThat(r.get("retail").toString()).isEqualTo("26.00");
        assertThat(r.get("pcVolume").toString()).isEqualTo("125.24");
        assertThat(r.get("pcOi").toString()).isEqualTo("59.95");
        assertThat(((Number) r.get("foreignNetOi")).longValue()).isEqualTo(-38000L);
    }

    @Test
    void savesForeignFuturesPositionsAndTheExchangeRate() {
        finmind.put("TaiwanFuturesInstitutionalInvestors", "TX", List.of(
                oi("2026-11-05", "外資", 20000, 50000), oi("2026-11-06", "外資", 18000, 56000),
                oi("2026-11-06", "投信", 1000, 900)));
        finmind.put("TaiwanExchangeRate", "USD", List.of(fx("2026-11-05", 32.83, 32.93), fx("2026-11-06", 32.72, 32.82),
                fx("2026-11-07", 0, 0)));
        job.run(ctx, LocalDate.of(2026, 11, 6));
        assertThat(jdbc.queryForObject(
                "SELECT long_oi - short_oi FROM futures_institutional WHERE trade_date = '2026-11-06' AND investor = '外資'",
                Long.class)).isEqualTo(-38000L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM futures_institutional", Integer.class)).isEqualTo(3);
        // 匯率不大於 0 的那天不收
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fx_daily", Integer.class)).isEqualTo(2);
        // 重跑：更新不重複
        job.run(ctx, LocalDate.of(2026, 11, 6));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM futures_institutional", Integer.class)).isEqualTo(3);
    }
}
