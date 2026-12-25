package com.autotrade.analyst;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * AI 成績單：判斷準不準（依動作、信心、報告種類、每日選股、月份）與 AI 帳戶跟 0050 的比賽（報酬、最大回撤、贏的天數）。
 * <p>
 * 勝率 = 對 ÷（對＋錯）；持平（FLAT）、沒成交（UNFILLED）另外列，不算進勝率。被同日重跑取代的判斷不算；
 * 同一檔連續講同一個動作只算第一次（見 {@link AnalystRepository#DECISIONS}）。
 */
@Service
public class ScorecardService {

    /** 樣本少於這個數，畫面標「樣本少，僅供參考」 */
    static final int MIN_SAMPLE = 10;

    private final JdbcTemplate jdbc;
    private final SimService sims;

    public ScorecardService(JdbcTemplate jdbc, SimService sims) {
        this.jdbc = jdbc;
        this.sims = sims;
    }

    public Map<String, Object> scorecard(long ownerId) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("minSample", MIN_SAMPLE);
        out.put("calls", calls());
        out.put("sim", sim(ownerId));
        return out;
    }

    // ---------------------------------------------------------------- 判斷

    private static final String COUNTS = """
            count(*) FILTER (WHERE c.outcome NOT IN ('PENDING', 'NA')) AS decided,
            count(*) FILTER (WHERE c.outcome = 'WIN') AS win,
            count(*) FILTER (WHERE c.outcome = 'LOSS') AS loss,
            count(*) FILTER (WHERE c.outcome = 'FLAT') AS flat,
            count(*) FILTER (WHERE c.outcome = 'UNFILLED') AS unfilled,
            count(*) FILTER (WHERE c.outcome = 'PENDING') AS pending,
            round(avg(c.trade_ret) FILTER (WHERE c.outcome NOT IN ('PENDING', 'NA')), 2) AS "avgTradeRet",
            round(avg(c.ret_5d), 2) AS "avgRet5d",
            round(avg(c.ret_20d), 2) AS "avgRet20d",
            count(*) FILTER (WHERE c.rel_outcome = 'WIN') AS "relWin",
            count(*) FILTER (WHERE c.rel_outcome = 'LOSS') AS "relLoss",
            count(*) FILTER (WHERE c.rel_outcome = 'FLAT') AS "relFlat",
            round(avg(c.ret_5d - c.bench_ret_5d) FILTER (WHERE c.stock_id <> '0050'), 2) AS "avgExcess5d"
            """;

    private static final String FROM = " FROM " + AnalystRepository.DECISIONS + """
            JOIN ai_report r ON r.id = c.report_id
            WHERE c.action <> 'WATCH'
            """;

    private Map<String, Object> calls() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("total", withRate(jdbc.queryForMap("SELECT " + COUNTS + FROM)));
        m.put("byAction", rows("SELECT c.action AS key, " + COUNTS + FROM + " GROUP BY c.action ORDER BY c.action"));
        m.put("byConfidence", rows("SELECT c.confidence AS key, " + COUNTS + FROM
                + " AND c.confidence IS NOT NULL GROUP BY c.confidence ORDER BY c.confidence"));
        m.put("byKind", rows("SELECT r.kind AS key, " + COUNTS + FROM + " GROUP BY r.kind ORDER BY r.kind"));
        m.put("picks", withRate(jdbc.queryForMap("SELECT " + COUNTS + FROM + " AND c.pick")));
        m.put("monthly", rows("SELECT to_char(c.data_date, 'YYYY-MM') AS key, " + COUNTS + FROM
                + " GROUP BY 1 ORDER BY 1 DESC LIMIT 12"));
        m.put("recent", jdbc.queryForList("""
                SELECT c.stock_id AS "stockId", i.stock_name AS name, c.action, c.pick, r.kind,
                       to_char(c.data_date, 'YYYY-MM-DD') AS "dataDate", c.confidence, c.horizon_days AS "horizonDays",
                       c.outcome, c.trade_ret AS "tradeRet", c.ret_5d AS "ret5d", c.ret_10d AS "ret10d",
                       c.ret_20d AS "ret20d",
                       CASE c.horizon_days WHEN 5 THEN c.ret_5d WHEN 10 THEN c.ret_10d ELSE c.ret_20d END AS "retAtHorizon",
                       c.rel_outcome AS "relOutcome", c.bench_ret_5d AS "benchRet5d"
                FROM """ + AnalystRepository.DECISIONS + """
                JOIN ai_report r ON r.id = c.report_id
                LEFT JOIN stock_info i ON i.stock_id = c.stock_id
                WHERE c.action <> 'WATCH' AND c.outcome NOT IN ('PENDING', 'NA')
                ORDER BY c.data_date DESC, c.id DESC LIMIT 20
                """));
        return m;
    }

    private List<Map<String, Object>> rows(String sql) {
        return jdbc.queryForList(sql).stream().map(ScorecardService::withRate).toList();
    }

    /** 勝率 = 對 ÷（對＋錯），沒有輸贏時是 null */
    static Map<String, Object> withRate(Map<String, Object> row) {
        Map<String, Object> m = new LinkedHashMap<>(row);
        long win = ((Number) row.get("win")).longValue();
        long loss = ((Number) row.get("loss")).longValue();
        m.put("winRate", win + loss == 0 ? null : Math.round(win * 1000.0 / (win + loss)) / 10.0);
        // 跟 0050 比的勝率（扣掉大盤漲跌）
        if (row.get("relWin") instanceof Number rw && row.get("relLoss") instanceof Number rl) {
            long w = rw.longValue();
            long l = rl.longValue();
            m.put("relWinRate", w + l == 0 ? null : Math.round(w * 1000.0 / (w + l)) / 10.0);
        }
        return m;
    }

    // ---------------------------------------------------------------- 長期評分（只給管理員看）

    /** 長期評分的期間（交易日）：約 3 個月、約 6 個月 */
    static final int[] LONG_HORIZONS = { 60, 120 };

    /**
     * 每個判斷（連續相同只算一次）從基準日收盤算到第 N 個交易日的漲跌（還原除權息），同期 0050 也一樣算。
     * 核心 = role CORE 或 00 開頭的 ETF；其他是衛星。
     */
    private static final String LONG_SQL = """
            SELECT d.grp, d.action, d.stock_id AS "stockId", d.data_date AS "dataDate",
                   CASE WHEN e.close IS NULL THEN NULL
                        ELSE round(((e.close * coalesce(fs.f, 1)) / d.base_close - 1) * 100, 2) END AS ret,
                   CASE WHEN e.close IS NULL OR b0.close IS NULL OR b1.close IS NULL THEN NULL
                        ELSE round(((b1.close * coalesce(fb.f, 1)) / b0.close - 1) * 100, 2) END AS bench
            FROM (SELECT c.stock_id, c.action, c.data_date, c.base_close,
                         CASE WHEN c.role = 'CORE' OR c.stock_id LIKE '00%' THEN 'CORE' ELSE 'SATELLITE' END AS grp
                  FROM """ + AnalystRepository.DECISIONS + """
                  WHERE c.action <> 'WATCH' AND c.base_close > 0) d
            LEFT JOIN LATERAL (SELECT s.trade_date, s.close FROM stock_daily s
                    WHERE s.stock_id = d.stock_id AND s.trade_date > d.data_date AND s.close > 0
                    ORDER BY s.trade_date OFFSET ? LIMIT 1) e ON true
            LEFT JOIN LATERAL (SELECT exp(sum(ln(r.before_price / r.after_price))) AS f FROM stock_dividend_result r
                    WHERE r.stock_id = d.stock_id AND r.ex_date > d.data_date AND r.ex_date <= e.trade_date
                      AND r.before_price > 0 AND r.after_price > 0) fs ON true
            LEFT JOIN LATERAL (SELECT s.close FROM stock_daily s
                    WHERE s.stock_id = '0050' AND s.trade_date <= d.data_date AND s.close > 0
                    ORDER BY s.trade_date DESC LIMIT 1) b0 ON true
            LEFT JOIN LATERAL (SELECT s.close FROM stock_daily s
                    WHERE s.stock_id = '0050' AND s.trade_date <= e.trade_date AND s.close > 0
                    ORDER BY s.trade_date DESC LIMIT 1) b1 ON true
            LEFT JOIN LATERAL (SELECT exp(sum(ln(r.before_price / r.after_price))) AS f FROM stock_dividend_result r
                    WHERE r.stock_id = '0050' AND r.ex_date > d.data_date AND r.ex_date <= e.trade_date
                      AND r.before_price > 0 AND r.after_price > 0) fb ON true
            """;

    /**
     * 長期評分：核心（0050 這類）用 5～20 天評分不公平，這裡另外看約 3 個月、6 個月。
     * <b>只給管理員的成績單頁</b>，不放進 {@link #scorecard}（資料包與週報會讀那個），比賽期間不影響 AI。
     */
    public Map<String, Object> longTerm() {
        List<Map<String, Object>> horizons = new ArrayList<>();
        for (int h : LONG_HORIZONS) {
            List<LongRow> rows = jdbc.query(LONG_SQL, (rs, i) -> new LongRow(rs.getString("grp"), rs.getString("action"),
                    rs.getString("stockId"), rs.getDate("dataDate").toLocalDate(), number(rs.getBigDecimal("ret")),
                    number(rs.getBigDecimal("bench"))), h - 1);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("days", h);
            m.put("groups", List.of(summarize("CORE", rows), summarize("SATELLITE", rows)));
            horizons.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("horizons", horizons);
        return out;
    }

    record LongRow(String group, String action, String stockId, java.time.LocalDate dataDate, Double ret, Double bench) {
    }

    private static Double number(BigDecimal v) {
        return v == null ? null : v.doubleValue();
    }

    /** 買進／加碼／續抱漲超過 1% 對、跌超過 1% 錯；賣出／減碼／避開反過來；跟 0050 比也一樣（0050 本身不比） */
    static Map<String, Object> summarize(String group, List<LongRow> all) {
        int win = 0, loss = 0, flat = 0, relWin = 0, relLoss = 0, relFlat = 0, pending = 0;
        double sumRet = 0, sumEx = 0;
        int nRet = 0, nEx = 0;
        java.time.LocalDate oldestPending = null;
        for (LongRow r : all) {
            if (!group.equals(r.group())) {
                continue;
            }
            int sign = switch (r.action()) {
                case "BUY", "ADD", "HOLD" -> 1;
                case "SELL", "REDUCE", "AVOID" -> -1;
                default -> 0;
            };
            if (sign == 0) {
                continue;
            }
            if (r.ret() == null) {
                pending++;
                if (oldestPending == null || r.dataDate().isBefore(oldestPending)) {
                    oldestPending = r.dataDate();
                }
                continue;
            }
            double s = sign * r.ret();
            if (s > CallEvaluator.FLAT_BAND) {
                win++;
            } else if (s < -CallEvaluator.FLAT_BAND) {
                loss++;
            } else {
                flat++;
            }
            sumRet += r.ret();
            nRet++;
            if (r.bench() != null && !CallEvaluator.BENCHMARK.equals(r.stockId())) {
                double ex = r.ret() - r.bench();
                double se = sign * ex;
                if (se > CallEvaluator.FLAT_BAND) {
                    relWin++;
                } else if (se < -CallEvaluator.FLAT_BAND) {
                    relLoss++;
                } else {
                    relFlat++;
                }
                sumEx += ex;
                nEx++;
            }
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("key", group);
        m.put("decided", win + loss + flat);
        m.put("pending", pending);
        m.put("win", win);
        m.put("loss", loss);
        m.put("flat", flat);
        m.put("winRate", win + loss == 0 ? null : Math.round(win * 1000.0 / (win + loss)) / 10.0);
        m.put("avgRet", nRet == 0 ? null : Math.round(sumRet / nRet * 100) / 100.0);
        m.put("relWin", relWin);
        m.put("relLoss", relLoss);
        m.put("relFlat", relFlat);
        m.put("relWinRate", relWin + relLoss == 0 ? null : Math.round(relWin * 1000.0 / (relWin + relLoss)) / 10.0);
        m.put("avgExcess", nEx == 0 ? null : Math.round(sumEx / nEx * 100) / 100.0);
        m.put("oldestPending", oldestPending == null ? null : oldestPending.toString());
        return m;
    }

    // ---------------------------------------------------------------- AI 帳戶

    private Map<String, Object> sim(long ownerId) {
        var account = sims.existing(ownerId);
        Map<String, Object> m = new LinkedHashMap<>();
        if (account.isEmpty()) {
            m.put("opened", false);
            return m;
        }
        long uid = account.get().userId();
        long start = account.get().startCash();
        // 用時間加權的報酬指數（起點 1,000,000）比，中途入金／出金不會被算成賺賠
        List<long[]> nav = new ArrayList<>();
        Double owner = null;
        for (Map<String, Object> p : sims.curve(account.get(), ownerId)) {
            Object b = p.get("benchmark");
            nav.add(new long[] { index(p.get("ai")), b == null ? -1 : index(b) });
            if (p.get("owner") instanceof Number o) {
                owner = o.doubleValue();
            }
        }
        m.put("opened", true);
        m.put("startDate", account.get().startDate().toString());
        m.put("startCash", start);
        m.put("mirror", account.get().mirror());
        m.put("days", Math.max(0, nav.size() - 1));
        m.putAll(race(nav, INDEX_START));
        if (account.get().mirror()) {
            // 影子帳戶：管理員自己帳戶（一般持股＋可投入）同期的時間加權報酬
            m.put("ownerReturnPct", owner);
        }
        Map<String, Object> orders = jdbc.queryForMap("""
                SELECT count(*) FILTER (WHERE status = 'FILLED' AND side = 'BUY') AS buys,
                       count(*) FILTER (WHERE status = 'FILLED' AND side = 'SELL') AS sells,
                       count(*) FILTER (WHERE status = 'EXPIRED') AS expired,
                       coalesce(sum(coalesce(fee, 0) + coalesce(tax, 0)) FILTER (WHERE status = 'FILLED'), 0) AS costs
                FROM sim_order WHERE user_id = ?
                """, uid);
        m.put("orders", orders);
        return m;
    }

    /**
     * 跟 0050 比：總報酬、最大回撤（從前高跌最多幾 %）、每天報酬贏過 0050 的天數比例。
     *
     * @param nav 每天 {總資產, 0050 對照（沒有是 -1）}，由舊到新
     */
    static Map<String, Object> race(List<long[]> nav, long start) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (nav.isEmpty()) {
            return m;
        }
        long[] last = nav.get(nav.size() - 1);
        m.put("returnPct", pct(last[0], start));
        m.put("benchmarkReturnPct", last[1] < 0 ? null : pct(last[1], start));
        m.put("maxDrawdownPct", drawdown(nav, 0));
        m.put("benchmarkMaxDrawdownPct", drawdown(nav, 1));
        int beat = 0;
        int compared = 0;
        for (int i = 1; i < nav.size(); i++) {
            long[] a = nav.get(i - 1);
            long[] b = nav.get(i);
            if (a[1] <= 0 || b[1] < 0 || a[0] <= 0) {
                continue;
            }
            double mine = (double) b[0] / a[0];
            double bench = (double) b[1] / a[1];
            if (mine == bench) {
                continue;
            }
            compared++;
            if (mine > bench) {
                beat++;
            }
        }
        m.put("comparedDays", compared);
        m.put("beatDays", beat);
        return m;
    }

    private static final long INDEX_START = 1_000_000;

    private static long index(Object pct) {
        return pct instanceof Number n ? Math.round(INDEX_START * (1 + n.doubleValue() / 100)) : -1;
    }

    private static Double pct(long v, long base) {
        return base == 0 ? null : Math.round((v - base) * 10000.0 / base) / 100.0;
    }

    /** 最大回撤（%，負數或 0） */
    private static Double drawdown(List<long[]> nav, int col) {
        long peak = -1;
        double worst = 0;
        for (long[] r : nav) {
            long v = r[col];
            if (v < 0) {
                continue;
            }
            peak = Math.max(peak, v);
            if (peak > 0) {
                worst = Math.min(worst, (double) v / peak - 1);
            }
        }
        return peak < 0 ? null : BigDecimal.valueOf(worst * 100).setScale(2, java.math.RoundingMode.HALF_UP)
                .doubleValue();
    }
}
