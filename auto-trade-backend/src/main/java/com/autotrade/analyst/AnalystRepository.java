package com.autotrade.analyst;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

/** AI 報告、判斷、筆記本 */
@Repository
public class AnalystRepository {

    private final JdbcTemplate jdbc;

    public AnalystRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 管理員（AI 分析師用他的自選股、持股、預算）；只有一位 */
    public Long adminUserId() {
        List<Long> ids = jdbc.queryForList("SELECT id FROM app_user WHERE role = 'ADMIN' ORDER BY id LIMIT 1",
                Long.class);
        return ids.isEmpty() ? null : ids.get(0);
    }

    // ------------------------------------------------------------ 報告

    public long insertReport(String kind, LocalDate dataDate, String status, String contentJson,
            String validationJson, String model) {
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            var ps = con.prepareStatement("""
                    INSERT INTO ai_report (kind, data_date, status, content, validation, model)
                    VALUES (?, ?, ?, ?::jsonb, ?::jsonb, ?)
                    """, new String[] { "id" });
            ps.setString(1, kind);
            ps.setDate(2, Date.valueOf(dataDate));
            ps.setString(3, status);
            ps.setString(4, contentJson);
            ps.setString(5, validationJson);
            ps.setString(6, model);
            return ps;
        }, keys);
        return keys.getKey().longValue();
    }

    /** 同一天同一種報告重跑：舊的標 SUPERSEDED，它的判斷不再計分 */
    public void supersede(String kind, LocalDate dataDate, long keepId) {
        jdbc.update("""
                UPDATE ai_report SET status = 'SUPERSEDED'
                WHERE kind = ? AND data_date = ? AND id <> ? AND status = 'PUBLISHED'
                """, kind, Date.valueOf(dataDate), keepId);
        jdbc.update("""
                UPDATE ai_call SET active = false
                WHERE report_id IN (SELECT id FROM ai_report WHERE kind = ? AND data_date = ? AND id <> ?)
                """, kind, Date.valueOf(dataDate), keepId);
    }

    /**
     * 報告列表。盤前報告的基準日是前一個交易日（資料的日期），{@code forDate} 是它要用的交易日（下一個交易日；
     * 交易日曆還沒有未來的日子就用下一個平日），畫面用它顯示「10/19 盤前」。
     */
    public List<Map<String, Object>> reports(int limit) {
        return jdbc.queryForList("""
                SELECT id, kind, to_char(data_date, 'YYYY-MM-DD') AS "dataDate", CASE WHEN kind = 'PREMARKET' THEN to_char(COALESCE(
                           (SELECT min(t.trade_date) FROM trading_day t WHERE t.trade_date > data_date),
                           data_date + CASE extract(isodow FROM data_date) WHEN 5 THEN 3 WHEN 6 THEN 2 ELSE 1 END),
                           'YYYY-MM-DD') END AS "forDate",
                       status, model, content ->> 'headline' AS headline, created_at AS "createdAt",
                       (SELECT count(*) FROM ai_call c WHERE c.report_id = r.id) AS calls,
                       jsonb_array_length(validation) AS rejected
                FROM ai_report r ORDER BY data_date DESC, created_at DESC LIMIT ?
                """, limit);
    }

    public Map<String, Object> report(long id) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT id, kind, to_char(data_date, 'YYYY-MM-DD') AS "dataDate", CASE WHEN kind = 'PREMARKET' THEN to_char(COALESCE(
                           (SELECT min(t.trade_date) FROM trading_day t WHERE t.trade_date > data_date),
                           data_date + CASE extract(isodow FROM data_date) WHEN 5 THEN 3 WHEN 6 THEN 2 ELSE 1 END),
                           'YYYY-MM-DD') END AS "forDate",
                       status, model, content::text AS content, validation::text AS validation, created_at AS "createdAt"
                FROM ai_report WHERE id = ?
                """, id);
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** 最新一份已發布的盤前／盤後報告 id（基準日新、同日取最後產生的；週報不算：週報沒有判斷與計畫） */
    public Long latestPublished() {
        List<Long> ids = jdbc.queryForList("""
                SELECT id FROM ai_report WHERE status = 'PUBLISHED' AND kind <> 'WEEKLY'
                ORDER BY data_date DESC, created_at DESC LIMIT 1
                """, Long.class);
        return ids.isEmpty() ? null : ids.get(0);
    }

    /**
     * 上一份盤前／盤後報告（id 比 latest 小、排序同 {@link #latestPublished}）每檔的判斷：今天頁用來標「跟上一份一樣」。
     * 只給畫面用，不進資料包。
     */
    public Map<String, Map<String, Object>> previousCalls(long latestId) {
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        jdbc.queryForList("""
                SELECT c.stock_id AS "stockId", c.action, c.entry_price AS "entryPrice", c.shares
                FROM ai_call c
                WHERE c.active AND c.report_id = (
                    SELECT r.id FROM ai_report r, ai_report l
                    WHERE l.id = ? AND r.status = 'PUBLISHED' AND r.kind <> 'WEEKLY' AND r.id <> l.id
                      AND (r.data_date, r.created_at) < (l.data_date, l.created_at)
                    ORDER BY r.data_date DESC, r.created_at DESC LIMIT 1)
                """, latestId).forEach(r -> out.put((String) r.get("stockId"), r));
        return out;
    }

    public int pendingRules() {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM ai_lesson WHERE kind = 'RULE' AND status = 'PROPOSED'",
                Integer.class);
        return n == null ? 0 : n;
    }

    /** 全部已定輸贏的判斷合計（今日推薦的成績欄） */
    public Map<String, Object> totals() {
        return jdbc.queryForMap("""
                SELECT count(*) FILTER (WHERE outcome NOT IN ('PENDING', 'NA')) AS decided,
                       count(*) FILTER (WHERE outcome = 'WIN') AS win,
                       count(*) FILTER (WHERE outcome = 'LOSS') AS loss,
                       count(*) FILTER (WHERE outcome = 'PENDING') AS pending,
                       round(avg(trade_ret) FILTER (WHERE trade_ret IS NOT NULL), 2) AS "avgTradeRet"
                FROM ai_call WHERE active
                """);
    }

    // ------------------------------------------------------------ 判斷

    /**
     * @param role 持股角色：CORE（核心，長期、定期定額）／SATELLITE（衛星，分批進出）／null
     * @param exit 分批賣出計畫 {targetPrice, targetShares, trailingPct, note}／null
     */
    public record NewCall(String stockId, String action, boolean pick, LocalDate dataDate, BigDecimal baseClose,
            BigDecimal entry, BigDecimal target, BigDecimal stop, Integer shares, int horizon, Integer confidence,
            String rationale, String conditions, PositionPlan plan, String role, Map<String, Object> exit) {
        public NewCall(String stockId, String action, boolean pick, LocalDate dataDate, BigDecimal baseClose,
                BigDecimal entry, BigDecimal target, BigDecimal stop, Integer shares, int horizon, Integer confidence,
                String rationale, String conditions) {
            this(stockId, action, pick, dataDate, baseClose, entry, target, stop, shares, horizon, confidence,
                    rationale, conditions, null, null, null);
        }

        public NewCall(String stockId, String action, boolean pick, LocalDate dataDate, BigDecimal baseClose,
                BigDecimal entry, BigDecimal target, BigDecimal stop, Integer shares, int horizon, Integer confidence,
                String rationale, String conditions, PositionPlan plan) {
            this(stockId, action, pick, dataDate, baseClose, entry, target, stop, shares, horizon, confidence,
                    rationale, conditions, plan, null, null);
        }

        public NewCall withPlan(PositionPlan p) {
            return new NewCall(stockId, action, pick, dataDate, baseClose, entry, target, stop, shares, horizon,
                    confidence, rationale, conditions, p, role, exit);
        }
    }

    public void insertCall(long reportId, NewCall c) {
        jdbc.update("""
                INSERT INTO ai_call (report_id, stock_id, action, pick, data_date, base_close, entry_price,
                    target_price, stop_price, shares, horizon_days, confidence, rationale, conditions, outcome, plan,
                    role, exit_plan)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'PENDING', ?::jsonb, ?, ?::jsonb)
                """, reportId, c.stockId(), c.action(), c.pick(), Date.valueOf(c.dataDate()), c.baseClose(),
                c.entry(), c.target(), c.stop(), c.shares(), c.horizon(), c.confidence(), c.rationale(),
                c.conditions(), c.plan() == null ? null : ReportService.json(c.plan().toMap()), c.role(),
                c.exit() == null ? null : ReportService.json(c.exit()));
    }

    /** 報告寫的時候的持股：股數與每股均價（沒有成本就只存股數） */
    public void saveHolding(long reportId, String stockId, long shares, BigDecimal avgCost) {
        jdbc.update("UPDATE ai_call SET held_shares = ?, avg_cost = ? WHERE report_id = ? AND stock_id = ?", shares,
                avgCost, reportId, stockId);
    }

    /** AI 帳戶的分批計畫（存在報告上；null = 沒有） */
    public void saveSimPlans(long reportId, List<Map<String, Object>> plans) {
        jdbc.update("UPDATE ai_report SET sim_plans = ?::jsonb WHERE id = ?",
                plans == null ? null : ReportService.json(plans), reportId);
    }

    /** 最新一份已發布報告裡，管理員持股的分批計畫 */
    public List<Map<String, Object>> latestPlans() {
        Long id = latestPublished();
        if (id == null) {
            return List.of();
        }
        return jdbc.queryForList("SELECT plan::text FROM ai_call WHERE report_id = ? AND plan IS NOT NULL ORDER BY id",
                String.class, id).stream().map(AnalystRepository::parseObject).toList();
    }

    /** 最新一份已發布報告裡，AI 帳戶的分批計畫 */
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> latestSimPlans() {
        Long id = latestPublished();
        if (id == null) {
            return List.of();
        }
        String text = jdbc.queryForObject("SELECT sim_plans::text FROM ai_report WHERE id = ?", String.class, id);
        if (text == null) {
            return List.of();
        }
        return (List<Map<String, Object>>) (List<?>) org.springframework.boot.json.JsonParserFactory.getJsonParser()
                .parseList(text);
    }

    private static Map<String, Object> parseObject(String text) {
        return org.springframework.boot.json.JsonParserFactory.getJsonParser().parseMap(text);
    }

    public List<Map<String, Object>> calls(long reportId) {
        return jdbc.queryForList("""
                SELECT c.id, c.stock_id AS "stockId", i.stock_name AS name, action, pick, base_close AS "baseClose",
                       entry_price AS "entryPrice", target_price AS "targetPrice", stop_price AS "stopPrice", shares,
                       horizon_days AS "horizonDays", confidence, rationale, conditions, outcome, ret_5d AS "ret5d",
                       ret_10d AS "ret10d", ret_20d AS "ret20d", trade_ret AS "tradeRet", active, plan::text AS plan,
                       role, exit_plan::text AS exit, held_shares AS "heldShares", avg_cost AS "avgCost"
                FROM ai_call c LEFT JOIN stock_info i ON i.stock_id = c.stock_id
                WHERE report_id = ? ORDER BY c.id
                """, reportId).stream().map(AnalystRepository::withPlan).toList();
    }

    /** plan 欄位（JSON 文字）轉成物件 */
    private static Map<String, Object> withPlan(Map<String, Object> row) {
        Map<String, Object> m = new java.util.LinkedHashMap<>(row);
        Object plan = m.get("plan");
        m.put("plan", plan == null ? null : parseObject(plan.toString()));
        if (m.containsKey("exit")) {
            Object exit = m.get("exit");
            m.put("exit", exit == null ? null : parseObject(exit.toString()));
        }
        return m;
    }

    /** 還沒對完答案的判斷（輸贏未定，或 20 日漲跌幅還沒有） */
    public List<Map<String, Object>> callsToEvaluate() {
        return jdbc.queryForList("""
                SELECT id, stock_id, action, data_date, base_close, entry_price, target_price, stop_price, horizon_days, role
                FROM ai_call WHERE active AND (outcome = 'PENDING' OR ret_20d IS NULL OR rel_outcome IS NULL
                    OR rel_outcome = 'PENDING' OR bench_ret_20d IS NULL)
                ORDER BY data_date
                """);
    }

    public void saveEvaluation(long id, CallEvaluator.Result r) {
        jdbc.update("""
                UPDATE ai_call SET ret_5d = ?, ret_10d = ?, ret_20d = ?, outcome = ?, filled_date = ?,
                    target_hit_date = ?, stop_hit_date = ?, trade_ret = ?, evaluated_through = ?
                WHERE id = ?
                """, r.ret5(), r.ret10(), r.ret20(), r.outcome(), date(r.filled()), date(r.targetHit()),
                date(r.stopHit()), r.tradeRet(), date(r.through()), id);
    }

    /** 判斷跟 0050 比：同期 0050 漲跌幅與相對輸贏 */
    public void saveRelative(long id, Double[] bench, String rel) {
        jdbc.update("UPDATE ai_call SET bench_ret_5d = ?, bench_ret_10d = ?, bench_ret_20d = ?, rel_outcome = ? WHERE id = ?",
                bench[0], bench[1], bench[2], rel, id);
    }

    /** d 當天（沒有就往前找）的收盤 */
    public Double closeOnOrBefore(String stockId, LocalDate d) {
        return jdbc.query("""
                SELECT close FROM stock_daily WHERE stock_id = ? AND trade_date <= ? AND close > 0
                ORDER BY trade_date DESC LIMIT 1
                """, rs -> rs.next() ? rs.getDouble(1) : null, stockId, Date.valueOf(d));
    }

    /** 基準日之後的日 K（最多 n 根） */
    public List<CallEvaluator.EvalBar> barsAfter(String stockId, LocalDate after, int n) {
        return jdbc.query("""
                SELECT trade_date, open, high, low, close FROM stock_daily
                WHERE stock_id = ? AND trade_date > ? AND close > 0 ORDER BY trade_date LIMIT ?
                """, (rs, i) -> new CallEvaluator.EvalBar(rs.getDate(1).toLocalDate(), rs.getDouble(2),
                rs.getDouble(3), rs.getDouble(4), rs.getDouble(5)), stockId, Date.valueOf(after), n);
    }

    // ------------------------------------------------------------ 給 AI 反省用

    /**
     * 計分用的判斷（當作 {@code FROM} 後面的資料表，別名 c）：同一檔股票連續講同一個動作（例如每份報告都說賣出）
     * 只算第一次，跟上一次隔超過 10 天才算新的一次。買進也一樣：同一批補倉每份報告換價重掛，是同一個決定
     * （2026-11-28 改；中間換成續抱再買，才算新的一批）。被取代的判斷不算。
     */
    public static final String DECISIONS = """
            (SELECT x.* FROM (
                SELECT c.*, (lag(c.action) OVER w IS DISTINCT FROM c.action
                        OR lag(c.data_date) OVER w < c.data_date - 10) AS fresh
                FROM ai_call c WHERE c.active
                WINDOW w AS (PARTITION BY c.stock_id ORDER BY c.data_date, c.id)
            ) x WHERE x.fresh) c
            """;

    /** 依動作統計已定輸贏的判斷（連續相同的判斷只算一次） */
    public List<Map<String, Object>> stats() {
        return jdbc.queryForList("""
                SELECT action, count(*) AS total,
                       count(*) FILTER (WHERE outcome = 'WIN') AS win,
                       count(*) FILTER (WHERE outcome = 'LOSS') AS loss,
                       count(*) FILTER (WHERE outcome = 'FLAT') AS flat,
                       count(*) FILTER (WHERE outcome = 'UNFILLED') AS unfilled,
                       count(*) FILTER (WHERE rel_outcome = 'WIN') AS "relWin",
                       count(*) FILTER (WHERE rel_outcome = 'LOSS') AS "relLoss",
                       count(*) FILTER (WHERE rel_outcome = 'FLAT') AS "relFlat",
                       round(avg(trade_ret), 2) AS "avgTradeRet",
                       round(avg(ret_5d), 2) AS "avgRet5d", round(avg(ret_20d), 2) AS "avgRet20d"
                FROM """ + DECISIONS + """
                WHERE outcome NOT IN ('PENDING', 'NA')
                GROUP BY action ORDER BY action
                """);
    }

    /** 最近已定輸贏的判斷（新到舊） */
    public List<Map<String, Object>> recentEvaluated(int limit) {
        return jdbc.queryForList("""
                SELECT stock_id AS "stockId", action, to_char(data_date, 'YYYY-MM-DD') AS "dataDate",
                       base_close AS "baseClose", entry_price AS "entryPrice", target_price AS "targetPrice",
                       stop_price AS "stopPrice", horizon_days AS "horizonDays", confidence, outcome,
                       trade_ret AS "tradeRet", ret_5d AS "ret5d", ret_10d AS "ret10d", ret_20d AS "ret20d",
                       CASE horizon_days WHEN 5 THEN ret_5d WHEN 10 THEN ret_10d ELSE ret_20d END AS "retAtHorizon", left(rationale, 200) AS rationale
                FROM ai_call WHERE active AND outcome NOT IN ('PENDING', 'NA')
                ORDER BY data_date DESC, id DESC LIMIT ?
                """, limit);
    }

    /** 還在期間內的判斷（AI 上次說了什麼，這次要延續或修正） */
    public List<Map<String, Object>> openCalls(int limit) {
        return jdbc.queryForList("""
                SELECT c.stock_id AS "stockId", i.stock_name AS name, action, pick,
                       to_char(data_date, 'YYYY-MM-DD') AS "dataDate", base_close AS "baseClose",
                       entry_price AS "entryPrice", target_price AS "targetPrice", stop_price AS "stopPrice", shares,
                       horizon_days AS "horizonDays", conditions, filled_date IS NOT NULL AS filled,
                       left(rationale, 200) AS rationale, plan::text AS plan, role, exit_plan::text AS exit
                FROM ai_call c LEFT JOIN stock_info i ON i.stock_id = c.stock_id
                WHERE active AND outcome = 'PENDING'
                ORDER BY data_date DESC, c.id DESC LIMIT ?
                """, limit).stream().map(AnalystRepository::withPlan).toList();
    }

    /** 最近一份週報（14 天內）自己訂的「下週要調整的做法」，放進每天的資料包；沒有就是 null */
    public Map<String, Object> latestWeeklyAdjustments() {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT to_char(data_date, 'YYYY-MM-DD') AS "dataDate",
                       (content -> 'weekly' -> 'adjustments')::text AS adjustments
                FROM ai_report WHERE status = 'PUBLISHED' AND kind = 'WEEKLY' AND data_date >= current_date - 14
                ORDER BY data_date DESC, id DESC LIMIT 1
                """);
        if (rows.isEmpty() || !(rows.get(0).get("adjustments") instanceof String text) || !text.startsWith("[")) {
            return null;
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("weeklyDate", rows.get(0).get("dataDate"));
        m.put("items", org.springframework.boot.json.JsonParserFactory.getJsonParser().parseList(text));
        return m;
    }

    // ------------------------------------------------------------ 筆記本

    public void insertLesson(Long reportId, String kind, String text, String evidence, Integer sampleSize,
            String status) {
        jdbc.update("""
                INSERT INTO ai_lesson (report_id, kind, text, evidence, sample_size, status)
                VALUES (?, ?, ?, ?, ?, ?)
                """, reportId, kind, text, evidence, sampleSize, status);
    }

    /** 給 AI 讀：核准的規則全部、最近的筆記 */
    public List<Map<String, Object>> lessonsForPack(int notes) {
        return jdbc.queryForList("""
                (SELECT id, kind, text, sample_size AS "sampleSize", status, to_char(created_at, 'YYYY-MM-DD') AS date
                 FROM ai_lesson WHERE kind = 'RULE' AND status = 'APPROVED')
                UNION ALL
                (SELECT id, kind, text, sample_size, status, to_char(created_at, 'YYYY-MM-DD')
                 FROM ai_lesson WHERE kind = 'NOTE' AND status = 'ACTIVE' ORDER BY created_at DESC LIMIT ?)
                """, notes);
    }

    public List<Map<String, Object>> lessons() {
        return jdbc.queryForList("""
                SELECT id, report_id AS "reportId", kind, text, evidence, sample_size AS "sampleSize", status,
                       created_at AS "createdAt", decided_at AS "decidedAt"
                FROM ai_lesson ORDER BY created_at DESC LIMIT 200
                """);
    }

    /** 管理員核准／駁回規則、封存筆記；回傳是否有更新 */
    public boolean decideLesson(long id, String status) {
        return jdbc.update("""
                UPDATE ai_lesson SET status = ?, decided_at = now()
                WHERE id = ? AND (
                    (kind = 'RULE' AND status IN ('PROPOSED', 'APPROVED') AND ? IN ('APPROVED', 'REJECTED', 'RETIRED'))
                    OR (kind = 'NOTE' AND status = 'ACTIVE' AND ? = 'RETIRED'))
                """, status, id, status, status) == 1;
    }

    private static Date date(LocalDate d) {
        return d == null ? null : Date.valueOf(d);
    }
}
