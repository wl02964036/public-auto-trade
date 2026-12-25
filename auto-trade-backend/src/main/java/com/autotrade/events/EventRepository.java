package com.autotrade.events;

import java.sql.Date;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** 行事曆（market_event） */
@Repository
public class EventRepository {

    private final JdbcTemplate jdbc;

    public EventRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 用這次收到的事件取代 from 之後、這些種類（stockId 不是 null 時只限這一檔）的事件；from 之前的保留當紀錄。
     * 來源成功才呼叫，失敗的來源保留上次的資料。
     *
     * @return 寫入幾筆
     */
    @Transactional
    public int replace(Collection<String> kinds, String stockId, LocalDate from, List<MarketEvent> events) {
        if (kinds.isEmpty()) {
            return 0;
        }
        List<Object> a = new java.util.ArrayList<>();
        a.add(Date.valueOf(from));
        a.addAll(kinds);
        String sql = "DELETE FROM market_event WHERE event_date >= ? AND kind IN (" + placeholders(kinds.size()) + ")";
        if (stockId != null) {
            sql += " AND stock_id = ?";
            a.add(stockId);
        }
        jdbc.update(sql, a.toArray());
        List<MarketEvent> keep = events.stream()
                .filter(e -> !e.date().isBefore(from) && kinds.contains(e.kind())
                        && (stockId == null || stockId.equals(e.stockId())))
                .toList();
        return upsert(keep);
    }

    /** 新增或更新（不刪除） */
    @Transactional
    public int upsert(List<MarketEvent> events) {
        int n = 0;
        for (MarketEvent e : events) {
            n += jdbc.update("""
                    INSERT INTO market_event (event_date, kind, stock_id, title, detail, amount, time_text, source, url)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT (event_date, kind, stock_id, title) DO UPDATE SET detail = EXCLUDED.detail,
                        amount = EXCLUDED.amount, time_text = EXCLUDED.time_text, source = EXCLUDED.source,
                        url = EXCLUDED.url, updated_at = now()
                    """, Date.valueOf(e.date()), e.kind(), e.stockId() == null ? "" : e.stockId(), cut(e.title(), 200),
                    cut(e.detail(), 1000), e.amount(), cut(e.timeText(), 40), e.source(), cut(e.url(), 500));
        }
        return n;
    }

    /** 期間內的事件（日期、種類排序），附股票名稱 */
    public List<Map<String, Object>> between(LocalDate from, LocalDate to) {
        return jdbc.queryForList("""
                SELECT to_char(e.event_date, 'YYYY-MM-DD') AS date, e.kind, nullif(e.stock_id, '') AS "stockId",
                       i.stock_name AS name, e.title, e.detail, e.amount, e.time_text AS time, e.source, e.url
                FROM market_event e LEFT JOIN stock_info i ON i.stock_id = e.stock_id
                WHERE e.event_date BETWEEN ? AND ?
                ORDER BY e.event_date, CASE WHEN e.stock_id = '' THEN 0 ELSE 1 END, e.kind, e.stock_id
                """, Date.valueOf(from), Date.valueOf(to));
    }

    private static String placeholders(int n) {
        return String.join(",", java.util.Collections.nCopies(n, "?"));
    }

    private static String cut(String s, int max) {
        return s == null ? null : s.length() > max ? s.substring(0, max) : s;
    }
}
