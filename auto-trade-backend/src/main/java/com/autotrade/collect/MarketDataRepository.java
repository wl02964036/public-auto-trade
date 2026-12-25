package com.autotrade.collect;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * 行情資料寫入。除了股票基本資料，全部都是「只新增、不覆蓋」：
 * 已經存在的資料一律不動，所以重複執行、追補都安全，也不會因為來源一時出錯而蓋掉好資料。
 */
@Repository
public class MarketDataRepository {

    private final JdbcTemplate jdbc;

    public MarketDataRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ------------------------------------------------------------ 批次寫入

    /** 一次送出幾列（GitHub Actions 到 Neon 一趟來回約 0.2 秒，一列一列寫，2,000 多列就要好幾分鐘） */
    static final int BATCH_SIZE = 500;

    /** 這個執行緒的批次：SQL → 參數（beginBatch 到 flushBatch 之間，insert 不立刻寫，先排隊） */
    private final ThreadLocal<Map<String, List<Object[]>>> batch = new ThreadLocal<>();

    /**
     * 開始批次：之後這個執行緒的 insert 先排隊（回傳 false），{@link #flushBatch()} 時整批送出。
     * 一定要在 finally 裡呼叫 flushBatch。
     */
    public void beginBatch() {
        batch.set(new java.util.LinkedHashMap<>());
    }

    /** 送出排隊的 insert，回傳實際新增幾列（其他是已存在） */
    public int flushBatch() {
        Map<String, List<Object[]>> pending = batch.get();
        batch.remove();
        if (pending == null) {
            return 0;
        }
        int inserted = 0;
        for (Map.Entry<String, List<Object[]>> e : pending.entrySet()) {
            List<Object[]> rows = e.getValue();
            for (int i = 0; i < rows.size(); i += BATCH_SIZE) {
                for (int count : jdbc.batchUpdate(e.getKey(), rows.subList(i, Math.min(rows.size(), i + BATCH_SIZE)))) {
                    if (count > 0 || count == java.sql.Statement.SUCCESS_NO_INFO) {
                        inserted++;
                    }
                }
            }
        }
        return inserted;
    }

    /** 寫一列：批次中先排隊（回傳 false，送出後再算）；不在批次中就立刻寫 */
    private boolean write(String sql, Object... args) {
        Map<String, List<Object[]>> pending = batch.get();
        if (pending == null) {
            return jdbc.update(sql, args) == 1;
        }
        pending.computeIfAbsent(sql, k -> new java.util.ArrayList<>()).add(args);
        return false;
    }

    public record Daily(String id, LocalDate date, BigDecimal open, BigDecimal high, BigDecimal low, BigDecimal close,
            BigDecimal change, Long volume, Long value, Long transactions) {
    }

    public record Margin(String stockId, LocalDate date, long marginBuy, long marginSell, long marginRepay,
            long marginPrev, long marginBalance, long marginLimit, long shortBuy, long shortSell, long shortRepay,
            long shortPrev, long shortBalance, long shortLimit, long offset, String note) {
    }

    /** @return true = 新增；false = 已存在 */
    public boolean insertStockDaily(Daily d) {
        return insertDaily("stock_daily", "stock_id", d);
    }

    public boolean insertIndexDaily(Daily d) {
        return insertDaily("index_daily", "index_id", d);
    }

    private boolean insertDaily(String table, String idColumn, Daily d) {
        return write("INSERT INTO " + table + " (" + idColumn
                + ", trade_date, open, high, low, close, change, volume_shares, turnover_value, transactions)"
                + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT DO NOTHING",
                d.id(), Date.valueOf(d.date()), d.open(), d.high(), d.low(), d.close(), d.change(), d.volume(),
                d.value(), d.transactions());
    }

    public boolean insertStockInstitutional(String stockId, LocalDate date, String investor, long buy, long sell) {
        return write("""
                INSERT INTO stock_institutional (stock_id, trade_date, investor, buy, sell)
                VALUES (?, ?, ?, ?, ?) ON CONFLICT DO NOTHING
                """, stockId, Date.valueOf(date), investor, buy, sell);
    }

    public boolean insertMarketInstitutional(LocalDate date, String investor, long buy, long sell) {
        return write("""
                INSERT INTO market_institutional (trade_date, investor, buy, sell)
                VALUES (?, ?, ?, ?) ON CONFLICT DO NOTHING
                """, Date.valueOf(date), investor, buy, sell);
    }

    public boolean insertStockMargin(Margin m) {
        return write("""
                INSERT INTO stock_margin (stock_id, trade_date, margin_buy, margin_sell, margin_cash_repayment,
                    margin_prev_balance, margin_balance, margin_limit, short_buy, short_sell, short_cash_repayment,
                    short_prev_balance, short_balance, short_limit, offset_loan_and_short, note)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT DO NOTHING
                """, m.stockId(), Date.valueOf(m.date()), m.marginBuy(), m.marginSell(), m.marginRepay(),
                m.marginPrev(), m.marginBalance(), m.marginLimit(), m.shortBuy(), m.shortSell(), m.shortRepay(),
                m.shortPrev(), m.shortBalance(), m.shortLimit(), m.offset(), m.note());
    }

    public record Shareholding(String stockId, LocalDate date, long foreignShares, BigDecimal foreignRatio,
            Long remainingShares, BigDecimal remainingRatio, BigDecimal upperLimitRatio, BigDecimal chineseUpperLimitRatio,
            long sharesIssued, String recentlyDeclareDate, String note) {
    }

    public boolean insertShareholding(Shareholding h) {
        return write("""
                INSERT INTO stock_shareholding (stock_id, trade_date, foreign_shares, foreign_ratio,
                    foreign_remaining_shares, foreign_remaining_ratio, foreign_upper_limit_ratio,
                    chinese_upper_limit_ratio, shares_issued, recently_declare_date, note)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT DO NOTHING
                """, h.stockId(), Date.valueOf(h.date()), h.foreignShares(), h.foreignRatio(), h.remainingShares(),
                h.remainingRatio(), h.upperLimitRatio(), h.chineseUpperLimitRatio(), h.sharesIssued(),
                h.recentlyDeclareDate(), h.note());
    }

    public record ShortBalance(String stockId, LocalDate date, long marginPrev, long marginSales, long marginCovering,
            long marginRedemption, long marginBalance, Long marginQuota, long sblPrev, long sblSales, long sblReturns,
            long sblAdjustments, Long sblCovering, long sblBalance, Long sblQuota) {
    }

    public boolean insertShortBalance(ShortBalance b) {
        return write("""
                INSERT INTO stock_short_balance (stock_id, trade_date, margin_short_prev, margin_short_sales,
                    margin_short_covering, margin_short_redemption, margin_short_balance, margin_short_quota,
                    sbl_prev, sbl_sales, sbl_returns, sbl_adjustments, sbl_covering, sbl_balance, sbl_quota)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT DO NOTHING
                """, b.stockId(), Date.valueOf(b.date()), b.marginPrev(), b.marginSales(), b.marginCovering(),
                b.marginRedemption(), b.marginBalance(), b.marginQuota(), b.sblPrev(), b.sblSales(), b.sblReturns(),
                b.sblAdjustments(), b.sblCovering(), b.sblBalance(), b.sblQuota());
    }

    public boolean insertDividendResult(String stockId, LocalDate exDate, BigDecimal before, BigDecimal after,
            BigDecimal reference, BigDecimal dividend, String kind) {
        return write("""
                INSERT INTO stock_dividend_result (stock_id, ex_date, before_price, after_price, reference_price,
                    dividend, kind)
                VALUES (?, ?, ?, ?, ?, ?, ?) ON CONFLICT DO NOTHING
                """, stockId, Date.valueOf(exDate), before, after, reference, dividend, kind);
    }

    public Set<LocalDate> dividendDates(String stockId, LocalDate start, LocalDate end) {
        Set<LocalDate> out = new HashSet<>();
        jdbc.queryForList("SELECT ex_date FROM stock_dividend_result WHERE stock_id = ? AND ex_date BETWEEN ? AND ?",
                Date.class, stockId, Date.valueOf(start), Date.valueOf(end)).forEach(d -> out.add(d.toLocalDate()));
        return out;
    }

    /** 一檔的日 K（還原與找跳空用），由舊到新 */
    public List<com.autotrade.screen.StockSeries.Bar> dailyBars(String stockId, LocalDate start, LocalDate end) {
        return jdbc.query("""
                SELECT trade_date, open, high, low, close, change FROM stock_daily
                WHERE stock_id = ? AND trade_date BETWEEN ? AND ? ORDER BY trade_date
                """, (rs, i) -> {
            Object change = rs.getObject(6);
            return new com.autotrade.screen.StockSeries.Bar(rs.getDate(1).toLocalDate(), rs.getDouble(2),
                    rs.getDouble(3), rs.getDouble(4), rs.getDouble(5), change == null ? null : rs.getDouble(6));
        }, stockId, Date.valueOf(start), Date.valueOf(end));
    }

    /** 一檔的除權息、面額變更等事件（還原用） */
    public List<com.autotrade.screen.StockSeries.Dividend> dividendEvents(String stockId, LocalDate start,
            LocalDate end) {
        return jdbc.query("""
                SELECT ex_date, before_price, after_price FROM stock_dividend_result
                WHERE stock_id = ? AND ex_date BETWEEN ? AND ? ORDER BY ex_date
                """, (rs, i) -> new com.autotrade.screen.StockSeries.Dividend(rs.getDate(1).toLocalDate(),
                rs.getDouble(2), rs.getDouble(3)), stockId, Date.valueOf(start), Date.valueOf(end));
    }

    public boolean insertMarketMargin(LocalDate date, String item, long buy, long sell, long repay, long prev,
            long balance) {
        return write("""
                INSERT INTO market_margin (trade_date, item, buy, sell, repayment, prev_balance, balance)
                VALUES (?, ?, ?, ?, ?, ?, ?) ON CONFLICT DO NOTHING
                """, Date.valueOf(date), item, buy, sell, repay, prev, balance);
    }

    public boolean insertValuation(String stockId, LocalDate date, BigDecimal per, BigDecimal pbr,
            BigDecimal dividendYield) {
        return write("""
                INSERT INTO stock_valuation (stock_id, trade_date, per, pbr, dividend_yield)
                VALUES (?, ?, ?, ?, ?) ON CONFLICT DO NOTHING
                """, stockId, Date.valueOf(date), per, pbr, dividendYield);
    }

    public boolean insertRevenue(String stockId, int year, int month, long revenue, LocalDate posted,
            LocalDate finmindCreated) {
        return write("""
                INSERT INTO stock_revenue (stock_id, revenue_year, revenue_month, revenue, posted_date, finmind_created)
                VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT DO NOTHING
                """, stockId, year, month, revenue, posted == null ? null : Date.valueOf(posted),
                finmindCreated == null ? null : Date.valueOf(finmindCreated));
    }

    public boolean insertFinancial(String stockId, LocalDate period, String item, java.math.BigDecimal value) {
        return write("""
                INSERT INTO stock_financial (stock_id, period, item, value) VALUES (?, ?, ?, ?) ON CONFLICT DO NOTHING
                """, stockId, Date.valueOf(period), item, value);
    }

    /**
     * 選股候選：最新一天熱門股排行前 n 名裡、不在追蹤清單也不在管理員自選股的股票（依名次；那些每天的盤後排程已經在收）。
     */
    public List<String> hotCandidates(int n) {
        return jdbc.queryForList("""
                SELECT h.stock_id FROM hot_rank h
                WHERE h.trade_date = (SELECT max(trade_date) FROM hot_rank)
                  AND NOT EXISTS (SELECT 1 FROM watch_stock w WHERE w.stock_id = h.stock_id)
                  AND NOT EXISTS (SELECT 1 FROM user_stock s JOIN app_user u ON u.id = s.user_id
                                  WHERE u.role = 'ADMIN' AND s.stock_id = h.stock_id AND s.archived_at IS NULL)
                ORDER BY h.rank LIMIT ?
                """, String.class, n);
    }

    /** 某檔月營收有幾個月 */
    public int revenueMonths(String stockId) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM stock_revenue WHERE stock_id = ?", Integer.class,
                stockId);
        return n == null ? 0 : n;
    }

    /** 最新一季的季底日（沒有就 null） */
    public LocalDate latestFinancialPeriod(String stockId) {
        return jdbc.query("SELECT max(period) FROM stock_financial WHERE stock_id = ?",
                rs -> rs.next() && rs.getDate(1) != null ? rs.getDate(1).toLocalDate() : null, stockId);
    }

    public boolean insertNews(String stockId, LocalDateTime publishedAt, String title, String source, String link) {
        return write("""
                INSERT INTO stock_news (stock_id, published_at, title, source, link)
                VALUES (?, ?, ?, ?, ?) ON CONFLICT DO NOTHING
                """, stockId, Timestamp.valueOf(publishedAt), title, source, link);
    }

    public boolean insertTradingDay(LocalDate date) {
        return write("INSERT INTO trading_day (trade_date) VALUES (?) ON CONFLICT DO NOTHING",
                Date.valueOf(date));
    }

    /** 股票基本資料是參考資料，允許更新（公司改名、轉上市等） */
    /** 股票基本資料：每列 {代號, 名稱, 市場, 產業}，一次批次寫入（這張表會更新，不是只新增） */
    public void upsertStockInfo(List<String[]> rows) {
        jdbc.batchUpdate("INSERT INTO stock_info (stock_id, stock_name, market, industry) VALUES (?, ?, ?, ?) "
                + "ON CONFLICT (stock_id) DO UPDATE SET stock_name = EXCLUDED.stock_name, market = EXCLUDED.market, "
                + "industry = EXCLUDED.industry, updated_at = now()", rows, 500, (ps, r) -> {
                    ps.setString(1, r[0]);
                    ps.setString(2, r[1]);
                    ps.setString(3, r[2]);
                    ps.setString(4, r[3]);
                });
    }

    public boolean stockExists(String stockId) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM stock_info WHERE stock_id = ?", Integer.class, stockId);
        return n != null && n > 0;
    }

    public int stockInfoCount() {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM stock_info", Integer.class);
        return n == null ? 0 : n;
    }


    /** 各資料表的筆數與日期範圍，給管理員檢查資料狀態用 */
    // ---------------------------------------------------------------- 回補用：查目前已經有哪些日期

    /** 依日期存放的資料表（名稱寫死在這裡，不接受外部輸入，避免 SQL injection） */
    public enum DatedTable {
        STOCK_DAILY("stock_daily", "stock_id", 1),
        INDEX_DAILY("index_daily", "index_id", 1),
        STOCK_INSTITUTIONAL("stock_institutional", "stock_id", 1),
        MARKET_INSTITUTIONAL("market_institutional", null, 1),
        STOCK_MARGIN("stock_margin", "stock_id", 1),
        /** 大盤融資融券每天 3 列（融資、融券、融資金額），少一列就當作那天不完整，回補會再查 */
        MARKET_MARGIN("market_margin", null, 3),
        STOCK_VALUATION("stock_valuation", "stock_id", 1),
        STOCK_SHAREHOLDING("stock_shareholding", "stock_id", 1),
        STOCK_SHORT_BALANCE("stock_short_balance", "stock_id", 1);

        final String table;
        final String idColumn;
        final int rowsPerDay;

        DatedTable(String table, String idColumn, int rowsPerDay) {
            this.table = table;
            this.idColumn = idColumn;
            this.rowsPerDay = rowsPerDay;
        }
    }

    public List<LocalDate> tradingDays(LocalDate start, LocalDate end) {
        return jdbc.queryForList("SELECT trade_date FROM trading_day WHERE trade_date BETWEEN ? AND ? ORDER BY trade_date",
                Date.class, Date.valueOf(start), Date.valueOf(end)).stream().map(Date::toLocalDate).toList();
    }

    /** 交易日曆最早涵蓋到哪一天（沒有資料為 null） */
    public LocalDate firstTradingDay() {
        Date d = jdbc.queryForObject("SELECT min(trade_date) FROM trading_day", Date.class);
        return d == null ? null : d.toLocalDate();
    }

    /** 某張表在區間內「資料完整」的日期；id 為 null 代表大盤資料 */
    public Set<LocalDate> presentDates(DatedTable t, String id, LocalDate start, LocalDate end) {
        String where = t.idColumn == null ? "" : t.idColumn + " = ? AND ";
        Object[] args = t.idColumn == null
                ? new Object[] { Date.valueOf(start), Date.valueOf(end), t.rowsPerDay }
                : new Object[] { id, Date.valueOf(start), Date.valueOf(end), t.rowsPerDay };
        List<Date> dates = jdbc.queryForList("SELECT trade_date FROM " + t.table + " WHERE " + where
                + "trade_date BETWEEN ? AND ? GROUP BY trade_date HAVING count(*) >= ?", Date.class, args);
        Set<LocalDate> result = new HashSet<>();
        dates.forEach(d -> result.add(d.toLocalDate()));
        return result;
    }

    // ---------------------------------------------------------------- 已知缺口

    /** 回補時重新確認已知缺口的間隔 */
    static final int KNOWN_GAP_RECHECK_DAYS = 90;

    /** 區間內的已知缺口（90 天內確認過的）；id 為 null 代表大盤資料 */
    public Set<LocalDate> knownGaps(String dataset, String id, LocalDate start, LocalDate end) {
        Set<LocalDate> result = new HashSet<>();
        jdbc.queryForList("""
                SELECT gap_date FROM known_gap WHERE dataset = ? AND item_id = ? AND gap_date BETWEEN ? AND ?
                  AND checked_at > now() - make_interval(days => ?)
                """, Date.class, dataset, id == null ? "" : id, Date.valueOf(start), Date.valueOf(end),
                KNOWN_GAP_RECHECK_DAYS).forEach(d -> result.add(d.toLocalDate()));
        return result;
    }

    /** 記錄查過但沒有資料的日期（已存在就更新確認時間） */
    public void recordGaps(String dataset, String id, Collection<LocalDate> dates) {
        if (dates.isEmpty()) {
            return;
        }
        String item = id == null ? "" : id;
        jdbc.batchUpdate("""
                INSERT INTO known_gap (dataset, item_id, gap_date) VALUES (?, ?, ?)
                ON CONFLICT (dataset, item_id, gap_date) DO UPDATE SET checked_at = now()
                """, List.copyOf(dates), 500, (ps, d) -> {
            ps.setString(1, dataset);
            ps.setString(2, item);
            ps.setDate(3, Date.valueOf(d));
        });
    }

    public Set<YearMonth> presentRevenueMonths(String stockId) {
        Set<YearMonth> result = new HashSet<>();
        jdbc.query("SELECT revenue_year, revenue_month FROM stock_revenue WHERE stock_id = ?",
                rs -> {
                    result.add(YearMonth.of(rs.getInt(1), rs.getInt(2)));
                }, stockId);
        return result;
    }

    public List<Map<String, Object>> status() {
        // 日期轉成文字（YYYY-MM-DD），避免前端收到含時區的時間戳記
        return jdbc.queryForList("""
                SELECT dataset, row_count, first_date::text AS first_date, last_date::text AS last_date FROM (
                  SELECT 'stock_daily' AS dataset, count(*) AS row_count, min(trade_date) AS first_date, max(trade_date) AS last_date FROM stock_daily
                  UNION ALL SELECT 'index_daily', count(*), min(trade_date), max(trade_date) FROM index_daily
                  UNION ALL SELECT 'stock_institutional', count(*), min(trade_date), max(trade_date) FROM stock_institutional
                  UNION ALL SELECT 'market_institutional', count(*), min(trade_date), max(trade_date) FROM market_institutional
                  UNION ALL SELECT 'stock_margin', count(*), min(trade_date), max(trade_date) FROM stock_margin
                  UNION ALL SELECT 'market_margin', count(*), min(trade_date), max(trade_date) FROM market_margin
                  UNION ALL SELECT 'stock_valuation', count(*), min(trade_date), max(trade_date) FROM stock_valuation
                  UNION ALL SELECT 'stock_shareholding', count(*), min(trade_date), max(trade_date) FROM stock_shareholding
                  UNION ALL SELECT 'stock_short_balance', count(*), min(trade_date), max(trade_date) FROM stock_short_balance
                  UNION ALL SELECT 'hot_rank', count(*), min(trade_date), max(trade_date) FROM hot_rank
                  UNION ALL SELECT 'stock_dividend_result', count(*), min(ex_date), max(ex_date) FROM stock_dividend_result
                  UNION ALL SELECT 'stock_revenue', count(*), min(make_date(revenue_year, revenue_month, 1)), max(make_date(revenue_year, revenue_month, 1)) FROM stock_revenue
                  UNION ALL SELECT 'stock_news', count(*), min(published_at)::date, max(published_at)::date FROM stock_news
                  UNION ALL SELECT 'trading_day', count(*), min(trade_date), max(trade_date) FROM trading_day
                ) t
                """);
    }
}
