package com.autotrade.screen;

import java.sql.Date;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.autotrade.screen.OfficialQuotes.Quote;

/** 熱門股排行（只新增不覆蓋） */
@Repository
public class HotRankRepository {

    private final JdbcTemplate jdbc;

    public HotRankRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 寫入一天的排行；那天已經有資料就整天不動 */
    public int insertDay(LocalDate day, List<Quote> ranked) {
        if (exists(day)) {
            return 0;
        }
        int[][] counts = jdbc.batchUpdate("""
                INSERT INTO hot_rank (trade_date, rank, stock_id, market, trade_value)
                VALUES (?, ?, ?, ?, ?) ON CONFLICT DO NOTHING
                """, ranked, 100, (ps, q) -> {
            ps.setDate(1, Date.valueOf(day));
            ps.setInt(2, ranked.indexOf(q) + 1);
            ps.setString(3, q.stockId());
            ps.setString(4, q.market());
            ps.setLong(5, q.tradeValue());
        });
        int n = 0;
        for (int[] batch : counts) {
            for (int c : batch) {
                n += Math.max(c, 0);
            }
        }
        return n;
    }

    public boolean exists(LocalDate day) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM hot_rank WHERE trade_date = ?", Integer.class,
                Date.valueOf(day));
        return n != null && n > 0;
    }

    public Set<LocalDate> presentDates(LocalDate start, LocalDate end) {
        Set<LocalDate> out = new HashSet<>();
        jdbc.queryForList("SELECT DISTINCT trade_date FROM hot_rank WHERE trade_date BETWEEN ? AND ?", Date.class,
                Date.valueOf(start), Date.valueOf(end)).forEach(d -> out.add(d.toLocalDate()));
        return out;
    }

    /** 某一天的排行（rank 由小到大），含股票名稱（取自股票基本資料） */
    public List<Map<String, Object>> day(LocalDate day) {
        return jdbc.queryForList("""
                SELECT h.rank, h.stock_id, i.stock_name, h.market, h.trade_value
                FROM hot_rank h LEFT JOIN stock_info i ON i.stock_id = h.stock_id
                WHERE h.trade_date = ? ORDER BY h.rank
                """, Date.valueOf(day));
    }

    /**
     * 選股池：區間內進過排行的股票與第一次進榜日。
     * 最新一天在榜的排前面（依名次），其餘依最後在榜日由新到舊。
     */
    public java.util.LinkedHashMap<String, LocalDate> pool(LocalDate start, LocalDate end) {
        java.util.LinkedHashMap<String, LocalDate> out = new java.util.LinkedHashMap<>();
        jdbc.query("""
                SELECT stock_id, min(trade_date) AS first_day, max(trade_date) AS last_day,
                       min(rank) FILTER (WHERE trade_date = (SELECT max(trade_date) FROM hot_rank
                                                             WHERE trade_date BETWEEN ? AND ?)) AS today_rank
                FROM hot_rank WHERE trade_date BETWEEN ? AND ?
                GROUP BY stock_id
                ORDER BY today_rank NULLS LAST, last_day DESC, stock_id
                """, rs -> {
            out.put(rs.getString("stock_id"), rs.getDate("first_day").toLocalDate());
        }, Date.valueOf(start), Date.valueOf(end), Date.valueOf(start), Date.valueOf(end));
        return out;
    }

    public LocalDate latestDate() {
        Date d = jdbc.queryForObject("SELECT max(trade_date) FROM hot_rank", Date.class);
        return d == null ? null : d.toLocalDate();
    }
}
