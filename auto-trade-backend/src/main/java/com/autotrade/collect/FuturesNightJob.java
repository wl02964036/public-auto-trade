package com.autotrade.collect;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.autotrade.finmind.FinmindClient;
import com.autotrade.finmind.Rows;
import com.autotrade.job.JobContext;
import com.autotrade.job.JobDefinition;

/**
 * 台指期夜盤：FinMind TaiwanFuturesDaily（TX，trading_session = after_market），每天 1 次請求。
 * FinMind 的 date 是夜盤所屬的交易日（跟期交所一樣：週五 15:00～週六 05:00 的夜盤算下週一），
 * 夜盤 05:00 收，所以排在早上 07:10，盤前報告（07:40）用得到。
 * 每個交易日只留成交量最大的合約（近月），價差單（合約月份有 /）不算。
 */
@Component
public class FuturesNightJob implements JobDefinition {

    static final int LOOKBACK_DAYS = 14;

    private final FinmindClient finmind;
    private final JdbcTemplate jdbc;

    public FuturesNightJob(FinmindClient finmind, JdbcTemplate jdbc) {
        this.finmind = finmind;
        this.jdbc = jdbc;
    }

    @Override
    public String key() {
        return "futures-night";
    }

    @Override
    public String name() {
        return "台指期夜盤";
    }

    @Override
    public String description() {
        return "台指期（TX）夜盤的開高低收與漲跌（成交量最大的合約），盤前報告用；補齊最近 " + LOOKBACK_DAYS + " 天";
    }

    @Override
    public String defaultCron() {
        return "0 10 7 * * *";
    }

    @Override
    public void run(JobContext ctx) {
        run(ctx, Clock.today());
    }

    void run(JobContext ctx, LocalDate today) {
        CollectRun run = new CollectRun(ctx);
        run.step("台指期夜盤", () -> {
            List<Map<String, Object>> rows = finmind.fetch("TaiwanFuturesDaily",
                    Map.of("data_id", "TX", "start_date", today.minusDays(LOOKBACK_DAYS).toString()));
            Map<LocalDate, Map<String, Object>> best = new HashMap<>();
            int rejected = 0;
            for (Map<String, Object> r : rows) {
                try {
                    if (!"after_market".equals(Rows.optionalStr(r, "trading_session"))
                            || !"TX".equals(Rows.optionalStr(r, "futures_id"))) {
                        continue;
                    }
                    String contract = Rows.str(r, "contract_date").trim();
                    if (!contract.matches("\\d{6}")) {
                        continue; // 價差單或週契約
                    }
                    LocalDate date = Rows.date(r, "date");
                    if (Rows.decimal(r, "close").signum() <= 0 || Rows.decimal(r, "open").signum() <= 0) {
                        throw new IllegalArgumentException("價格不大於 0");
                    }
                    Map<String, Object> cur = best.get(date);
                    if (cur == null || Rows.whole(r, "volume") > Rows.whole(cur, "volume")) {
                        best.put(date, r);
                    }
                } catch (IllegalArgumentException | java.time.DateTimeException e) {
                    rejected++;
                }
            }
            int n = 0;
            for (Map.Entry<LocalDate, Map<String, Object>> e : best.entrySet()) {
                Map<String, Object> r = e.getValue();
                BigDecimal close = Rows.decimal(r, "close");
                n += jdbc.update("""
                        INSERT INTO futures_night (trade_date, contract, open, high, low, close, change, change_pct, volume)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                        ON CONFLICT (trade_date) DO UPDATE SET contract = EXCLUDED.contract, open = EXCLUDED.open,
                            high = EXCLUDED.high, low = EXCLUDED.low, close = EXCLUDED.close, change = EXCLUDED.change,
                            change_pct = EXCLUDED.change_pct, volume = EXCLUDED.volume, updated_at = now()
                        """, Date.valueOf(e.getKey()), Rows.str(r, "contract_date").trim(), Rows.decimal(r, "open"),
                        Rows.decimal(r, "max"), Rows.decimal(r, "min"), close, opt(r, "spread"), opt(r, "spread_per"),
                        Rows.whole(r, "volume"));
            }
            best.keySet().stream().max(LocalDate::compareTo).ifPresent(d -> {
                Map<String, Object> r = best.get(d);
                ctx.log("最新夜盤：" + d + "（所屬交易日）" + Rows.str(r, "contract_date") + " 收 " + r.get("close")
                        + "、漲跌 " + r.get("spread") + "（" + r.get("spread_per") + "%）");
            });
            return new CollectResult(rows.size(), n, 0, rejected);
        });
        run.finish();
    }

    private static BigDecimal opt(Map<String, Object> r, String key) {
        Object v = r.get(key);
        return v instanceof Number num ? new BigDecimal(num.toString()) : null;
    }
}
