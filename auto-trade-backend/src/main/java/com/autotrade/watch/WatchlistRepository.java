package com.autotrade.watch;

import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class WatchlistRepository {

    private static final String SELECT = """
            SELECT w.stock_id, i.stock_name, i.market, i.industry, w.tier, w.note, w.created_at
            FROM watch_stock w LEFT JOIN stock_info i ON i.stock_id = w.stock_id
            """;
    private static final RowMapper<WatchStock> MAPPER = (rs, i) -> new WatchStock(rs.getString(1), rs.getString(2),
            rs.getString(3), rs.getString(4), WatchTier.valueOf(rs.getString(5)), rs.getString(6),
            toInstant(rs.getTimestamp(7)));

    private final JdbcTemplate jdbc;

    public WatchlistRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 重點觀察在前，同等級依代號排序 */
    public List<WatchStock> findAll() {
        return jdbc.query(SELECT + " ORDER BY CASE w.tier WHEN 'FOCUS' THEN 0 ELSE 1 END, w.stock_id", MAPPER);
    }

    public Optional<WatchStock> find(String stockId) {
        return jdbc.query(SELECT + " WHERE w.stock_id = ?", MAPPER, stockId).stream().findFirst();
    }

    /**
     * 排程要收資料的股票：追蹤清單＋管理員的自選股＋AI 帳戶的持股與還沒結算的掛單＋比較基準 0050
     * （AI 帳戶買的候選股之後可能掉出熱門榜，還是要有每天的股價才能估值、撮合）
     */
    public List<String> allStockIds() {
        return jdbc.queryForList("""
                SELECT stock_id FROM watch_stock
                UNION SELECT s.stock_id FROM user_stock s JOIN app_user u ON u.id = s.user_id WHERE u.role = 'ADMIN' AND s.archived_at IS NULL
                UNION SELECT l.stock_id FROM user_lot l JOIN app_user u ON u.id = l.user_id WHERE u.ai_owner_id IS NOT NULL
                UNION SELECT stock_id FROM sim_order WHERE status = 'OPEN'
                UNION SELECT benchmark FROM sim_account
                ORDER BY 1
                """, String.class);
    }

    public boolean insert(String stockId, WatchTier tier, String note) {
        return jdbc.update("INSERT INTO watch_stock (stock_id, tier, note) VALUES (?, ?, ?) ON CONFLICT DO NOTHING",
                stockId, tier.name(), note) == 1;
    }

    public boolean update(String stockId, WatchTier tier, String note) {
        return jdbc.update("UPDATE watch_stock SET tier = ?, note = ?, updated_at = now() WHERE stock_id = ?",
                tier.name(), note, stockId) == 1;
    }

    public boolean delete(String stockId) {
        return jdbc.update("DELETE FROM watch_stock WHERE stock_id = ?", stockId) == 1;
    }

    private static java.time.Instant toInstant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}
