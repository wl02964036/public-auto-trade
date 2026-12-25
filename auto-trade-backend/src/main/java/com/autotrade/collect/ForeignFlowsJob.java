package com.autotrade.collect;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.autotrade.finmind.FinmindClient;
import com.autotrade.finmind.Rows;
import com.autotrade.job.JobContext;
import com.autotrade.job.JobDefinition;

/**
 * 外資動向的輔助指標，每天 2 次 FinMind 請求：
 * <ul>
 * <li>台指期三大法人未平倉（TaiwanFuturesInstitutionalInvestors，TX）：外資常先在期貨布局，淨空單變多代表偏空</li>
 * <li>新台幣匯率（TaiwanExchangeRate，USD，臺灣銀行牌告）：外資匯出時新台幣通常走貶</li>
 * </ul>
 * 期交所 15:00 後公布法人未平倉，排在盤後報告（22:00）之前；補齊最近 {@value #LOOKBACK_DAYS} 天。
 */
@Component
public class ForeignFlowsJob implements JobDefinition {

    static final int LOOKBACK_DAYS = 14;

    private final FinmindClient finmind;
    private final JdbcTemplate jdbc;

    public ForeignFlowsJob(FinmindClient finmind, JdbcTemplate jdbc) {
        this.finmind = finmind;
        this.jdbc = jdbc;
    }

    @Override
    public String key() {
        return "foreign-flows";
    }

    @Override
    public String name() {
        return "外資期貨與匯率";
    }

    @Override
    public String description() {
        return "台指期三大法人未平倉（外資淨多空）與新台幣匯率（臺灣銀行牌告），盤後報告看外資動向用；補齊最近 "
                + LOOKBACK_DAYS + " 天";
    }

    @Override
    public String defaultCron() {
        return "0 20 21 * * MON-FRI";
    }

    @Override
    public void run(JobContext ctx) {
        run(ctx, Clock.today());
    }

    void run(JobContext ctx, LocalDate today) {
        String start = today.minusDays(LOOKBACK_DAYS).toString();
        CollectRun run = new CollectRun(ctx);
        run.step("台指期法人未平倉", () -> {
            List<Map<String, Object>> rows = finmind.fetch("TaiwanFuturesInstitutionalInvestors",
                    Map.of("data_id", "TX", "start_date", start));
            int n = 0;
            int rejected = 0;
            for (Map<String, Object> r : rows) {
                try {
                    if (!"TX".equals(Rows.optionalStr(r, "futures_id"))) {
                        continue;
                    }
                    n += jdbc.update("""
                            INSERT INTO futures_institutional (trade_date, investor, long_oi, short_oi, long_oi_amount,
                                short_oi_amount, long_deal, short_deal)
                            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                            ON CONFLICT (trade_date, investor) DO UPDATE SET long_oi = EXCLUDED.long_oi,
                                short_oi = EXCLUDED.short_oi, long_oi_amount = EXCLUDED.long_oi_amount,
                                short_oi_amount = EXCLUDED.short_oi_amount, long_deal = EXCLUDED.long_deal,
                                short_deal = EXCLUDED.short_deal, updated_at = now()
                            """, Date.valueOf(Rows.date(r, "date")), Rows.str(r, "institutional_investors").trim(),
                            Rows.whole(r, "long_open_interest_balance_volume"),
                            Rows.whole(r, "short_open_interest_balance_volume"),
                            optLong(r, "long_open_interest_balance_amount"),
                            optLong(r, "short_open_interest_balance_amount"), optLong(r, "long_deal_volume"),
                            optLong(r, "short_deal_volume"));
                } catch (IllegalArgumentException | java.time.DateTimeException e) {
                    rejected++;
                }
            }
            return new CollectResult(rows.size(), n, 0, rejected);
        });
        run.step("新台幣匯率", () -> {
            List<Map<String, Object>> rows = finmind.fetch("TaiwanExchangeRate",
                    Map.of("data_id", "USD", "start_date", start));
            int n = 0;
            int rejected = 0;
            for (Map<String, Object> r : rows) {
                try {
                    BigDecimal buy = Rows.decimal(r, "spot_buy");
                    BigDecimal sell = Rows.decimal(r, "spot_sell");
                    if (buy.signum() <= 0 || sell.signum() <= 0) {
                        throw new IllegalArgumentException("匯率不大於 0");
                    }
                    n += jdbc.update("""
                            INSERT INTO fx_daily (trade_date, currency, spot_buy, spot_sell) VALUES (?, 'USD', ?, ?)
                            ON CONFLICT (trade_date, currency) DO UPDATE SET spot_buy = EXCLUDED.spot_buy,
                                spot_sell = EXCLUDED.spot_sell, updated_at = now()
                            """, Date.valueOf(Rows.date(r, "date")), buy, sell);
                } catch (IllegalArgumentException | java.time.DateTimeException e) {
                    rejected++;
                }
            }
            return new CollectResult(rows.size(), n, 0, rejected);
        });
        run.finish();
    }

    private static Long optLong(Map<String, Object> r, String key) {
        return r.get(key) instanceof Number num ? num.longValue() : null;
    }
}
