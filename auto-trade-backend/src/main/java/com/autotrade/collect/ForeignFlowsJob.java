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
import com.autotrade.global.GlobalClient;
import com.autotrade.job.JobContext;
import com.autotrade.job.JobDefinition;

/**
 * 外資動向與市場情緒的輔助指標，每天 4 次 FinMind 請求、1 次期交所：
 * <ul>
 * <li>台指期三大法人未平倉（TaiwanFuturesInstitutionalInvestors，TX）：外資常先在期貨布局，淨空單變多代表偏空</li>
 * <li>新台幣匯率（TaiwanExchangeRate，USD，臺灣銀行牌告）：外資匯出時新台幣通常走貶</li>
 * <li>散戶多空：小型臺指（MTX）全市場未平倉扣掉三大法人（FinMind）</li>
 * <li>臺指選擇權賣權／買權比（期交所 OpenAPI，最近約 20 個交易日）</li>
 * </ul>
 * 期交所 15:00 後公布法人未平倉，排在盤後報告（22:00）之前；補齊最近 {@value #LOOKBACK_DAYS} 天。
 */
@Component
public class ForeignFlowsJob implements JobDefinition {

    static final int LOOKBACK_DAYS = 14;
    /** 情緒指標第一次多抓一點，才看得出現在算高還是低 */
    static final int FIRST_DAYS = 120;
    static final String PUT_CALL = "https://openapi.taifex.com.tw/v1/PutCallRatio";

    private final FinmindClient finmind;
    private final JdbcTemplate jdbc;
    private final GlobalClient web;

    public ForeignFlowsJob(FinmindClient finmind, JdbcTemplate jdbc, GlobalClient web) {
        this.finmind = finmind;
        this.web = web;
        this.jdbc = jdbc;
    }

    @Override
    public String key() {
        return "foreign-flows";
    }

    @Override
    public String name() {
        return "外資期貨、匯率與市場情緒";
    }

    @Override
    public String description() {
        return "台指期三大法人未平倉（外資淨多空）、新台幣匯率，盤後報告看外資動向用；小台散戶多空、選擇權賣買權比給管理員看；補齊最近 "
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
        run.step("小台散戶多空", () -> retail(today));
        run.step("選擇權賣買權比", this::putCall);
        run.finish();
    }

    /** 小型臺指：全市場未平倉（一般時段、不含價差單）與三大法人多空未平倉 */
    private CollectResult retail(LocalDate today) {
        Integer have = jdbc.queryForObject("SELECT count(*) FROM market_sentiment WHERE mtx_oi IS NOT NULL",
                Integer.class);
        String start = today.minusDays(have != null && have >= 40 ? LOOKBACK_DAYS : FIRST_DAYS).toString();
        List<Map<String, Object>> daily = finmind.fetch("TaiwanFuturesDaily",
                Map.of("data_id", "MTX", "start_date", start));
        List<Map<String, Object>> inst = finmind.fetch("TaiwanFuturesInstitutionalInvestors",
                Map.of("data_id", "MTX", "start_date", start));
        Map<LocalDate, long[]> days = new java.util.TreeMap<>(); // 全部、法人多、法人空、法人筆數
        int rejected = 0;
        for (Map<String, Object> r : daily) {
            try {
                if ("MTX".equals(Rows.optionalStr(r, "futures_id"))
                        && "position".equals(Rows.optionalStr(r, "trading_session"))
                        && !Rows.str(r, "contract_date").contains("/")) {
                    days.computeIfAbsent(Rows.date(r, "date"), d -> new long[4])[0] += Rows.whole(r, "open_interest");
                }
            } catch (IllegalArgumentException | java.time.DateTimeException e) {
                rejected++;
            }
        }
        for (Map<String, Object> r : inst) {
            try {
                long[] v = days.get(Rows.date(r, "date"));
                if (v != null && "MTX".equals(Rows.optionalStr(r, "futures_id"))) {
                    v[1] += Rows.whole(r, "long_open_interest_balance_volume");
                    v[2] += Rows.whole(r, "short_open_interest_balance_volume");
                    v[3]++;
                }
            } catch (IllegalArgumentException | java.time.DateTimeException e) {
                rejected++;
            }
        }
        // 三大法人要三筆都到；法人部位不可能超過全部未平倉（超過就是資料還沒更新齊）
        List<Object[]> args = new java.util.ArrayList<>();
        for (Map.Entry<LocalDate, long[]> e : days.entrySet()) {
            long[] v = e.getValue();
            if (v[3] == 3 && v[0] > 0 && v[1] <= v[0] && v[2] <= v[0]) {
                args.add(new Object[] {Date.valueOf(e.getKey()), v[0], v[1], v[2]});
            } else {
                rejected++;
            }
        }
        if (!args.isEmpty()) {
            jdbc.batchUpdate("""
                    INSERT INTO market_sentiment (trade_date, mtx_oi, mtx_inst_long, mtx_inst_short) VALUES (?, ?, ?, ?)
                    ON CONFLICT (trade_date) DO UPDATE SET mtx_oi = EXCLUDED.mtx_oi,
                        mtx_inst_long = EXCLUDED.mtx_inst_long, mtx_inst_short = EXCLUDED.mtx_inst_short,
                        updated_at = now()
                    """, args);
        }
        return new CollectResult(daily.size() + inst.size(), args.size(), 0, rejected);
    }

    private CollectResult putCall() {
        List<Object> rows = org.springframework.boot.json.JsonParserFactory.getJsonParser().parseList(web.text(PUT_CALL));
        List<Object[]> args = new java.util.ArrayList<>();
        int rejected = 0;
        for (Object o : rows) {
            try {
                Map<?, ?> r = (Map<?, ?>) o;
                LocalDate date = LocalDate.parse(String.valueOf(r.get("Date")),
                        java.time.format.DateTimeFormatter.BASIC_ISO_DATE);
                BigDecimal volume = new BigDecimal(String.valueOf(r.get("PutCallVolumeRatio%")));
                BigDecimal oi = new BigDecimal(String.valueOf(r.get("PutCallOIRatio%")));
                if (volume.signum() <= 0 || oi.signum() <= 0) {
                    throw new IllegalArgumentException("比率不大於 0");
                }
                args.add(new Object[] {Date.valueOf(date), volume, oi});
            } catch (IllegalArgumentException | ClassCastException | java.time.DateTimeException e) {
                rejected++;
            }
        }
        if (!args.isEmpty()) {
            jdbc.batchUpdate("""
                    INSERT INTO market_sentiment (trade_date, pc_volume_ratio, pc_oi_ratio) VALUES (?, ?, ?)
                    ON CONFLICT (trade_date) DO UPDATE SET pc_volume_ratio = EXCLUDED.pc_volume_ratio,
                        pc_oi_ratio = EXCLUDED.pc_oi_ratio, updated_at = now()
                    """, args);
        }
        return new CollectResult(rows.size(), args.size(), 0, rejected);
    }

    private static Long optLong(Map<String, Object> r, String key) {
        return r.get(key) instanceof Number num ? num.longValue() : null;
    }
}
