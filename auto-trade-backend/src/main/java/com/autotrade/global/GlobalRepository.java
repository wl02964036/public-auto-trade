package com.autotrade.global;

import java.sql.Date;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class GlobalRepository {

    private final JdbcTemplate jdbc;

    public GlobalRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 新增暫定值（已存在就不動） */
    public boolean insertProvisional(String symbol, LocalDate date, double close, Double pct) {
        return jdbc.update("""
                INSERT INTO global_daily (symbol, trade_date, close, change_pct, source, settled)
                VALUES (?, ?, ?, ?, 'yahoo', false) ON CONFLICT DO NOTHING
                """, symbol, Date.valueOf(date), close, pct) == 1;
    }

    /** 官方值定案：只覆蓋未定案的列；沒有那一列就新增為已定案。回傳 0 = 已定案沒動 */
    public int settle(String symbol, LocalDate date, double close, Double pct, String source) {
        int updated = jdbc.update("""
                UPDATE global_daily SET close = ?, change_pct = COALESCE(?, change_pct), source = ?, settled = true, updated_at = now()
                WHERE symbol = ? AND trade_date = ? AND NOT settled
                """, close, pct, source, symbol, Date.valueOf(date));
        if (updated > 0) {
            return updated;
        }
        return jdbc.update("""
                INSERT INTO global_daily (symbol, trade_date, close, change_pct, source, settled)
                VALUES (?, ?, ?, ?, ?, true) ON CONFLICT DO NOTHING
                """, symbol, Date.valueOf(date), close, pct, source);
    }

    /** 每個代號最近 n 筆（資料包用） */
    public List<Map<String, Object>> latest(String symbol, int n) {
        return jdbc.queryForList("""
                SELECT to_char(trade_date, 'YYYY-MM-DD') AS date, close, change_pct AS "changePct", source, settled
                FROM global_daily WHERE symbol = ? ORDER BY trade_date DESC LIMIT ?
                """, symbol, n);
    }
}
