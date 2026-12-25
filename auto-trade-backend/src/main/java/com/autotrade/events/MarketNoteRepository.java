package com.autotrade.events;

import java.sql.Date;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * 市場大事的資料庫存取（不依賴排程服務）：資料包讀生效中的大事、AI 查完存成待確認。
 * 跟 {@link MarketNoteService} 分開，避免「排程服務 → 工作 → 服務 → 排程服務」的循環相依。
 */
@Repository
public class MarketNoteRepository {

    private static final ZoneId TAIPEI = ZoneId.of("Asia/Taipei");

    private final JdbcTemplate jdbc;

    public MarketNoteRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 資料包用：生效中、事件日在 d 之後 14 天內（含已發生的）、還沒過有效期 */
    public List<Map<String, Object>> forPack(long userId, LocalDate d) {
        return jdbc.queryForList("""
                SELECT to_char(event_date, 'YYYY-MM-DD') AS date, title, detail,
                       to_char(valid_until, 'YYYY-MM-DD') AS "validUntil"
                FROM market_note
                WHERE user_id = ? AND status = 'ACTIVE' AND event_date <= ? AND valid_until >= ?
                ORDER BY event_date, id
                """, userId, Date.valueOf(d.plusDays(14)), Date.valueOf(d));
    }

    /**
     * AI 查完的結果（analyst-out/report.json 的 notes）：查到的變 PENDING（待確認），查不到或格式錯的變 FAILED。
     *
     * @return {查到幾件, 查不到幾件}
     */
    @SuppressWarnings("unchecked")
    public int[] saveResearch(Map<String, Object> out, List<String> log) {
        Map<Long, Boolean> pending = new LinkedHashMap<>();
        jdbc.queryForList("SELECT id FROM market_note WHERE status = 'RESEARCHING'", Long.class)
                .forEach(id -> pending.put(id, true));
        int found = 0;
        int failed = 0;
        Object notes = out == null ? null : out.get("notes");
        if (notes instanceof List<?> list) {
            for (Object o : list) {
                if (!(o instanceof Map<?, ?> m)) {
                    continue;
                }
                Map<String, Object> n = (Map<String, Object>) m;
                Long id = n.get("id") instanceof Number num ? num.longValue() : null;
                if (id == null || pending.remove(id) == null) {
                    continue;
                }
                String comment = trim(str(n.get("comment")), 1000);
                if (!Boolean.TRUE.equals(n.get("found"))) {
                    fail(id, comment.isEmpty() ? "AI 查不到這件事" : comment);
                    failed++;
                    continue;
                }
                try {
                    LocalDate date = LocalDate.parse(str(n.get("eventDate")));
                    LocalDate today = LocalDate.now(TAIPEI);
                    if (date.isBefore(today.minusYears(1)) || date.isAfter(today.plusYears(1))) {
                        throw new IllegalArgumentException("日期離今天超過一年：" + date);
                    }
                    String untilText = str(n.get("validUntil"));
                    LocalDate until = untilText.isEmpty() ? null : LocalDate.parse(untilText);
                    if (until != null && until.isAfter(date.plusDays(MarketNoteService.MAX_DAYS))) {
                        until = date.plusDays(MarketNoteService.MAX_DAYS);
                    }
                    if (until != null && until.isBefore(date)) {
                        until = null;
                    }
                    MarketNoteService.NoteInput v = MarketNoteService.validate(new MarketNoteService.NoteInput(date, trim(str(n.get("title")), MarketNoteService.MAX_TITLE),
                            trim(str(n.get("detail")), MarketNoteService.MAX_DETAIL), until));
                    jdbc.update("""
                            UPDATE market_note SET event_date = ?, title = ?, detail = ?, valid_until = ?, sources = ?::jsonb,
                                ai_comment = ?, status = 'PENDING', updated_at = now()
                            WHERE id = ? AND status = 'RESEARCHING'
                            """, Date.valueOf(v.eventDate()), v.title(), v.detail(), Date.valueOf(v.validUntil()),
                            sourcesJson(n.get("sources")), comment.isEmpty() ? null : comment, id);
                    found++;
                } catch (RuntimeException e) {
                    fail(id, "AI 給的資料格式不對（" + e.getMessage() + "）");
                    failed++;
                }
            }
        }
        for (Long id : pending.keySet()) {
            fail(id, "AI 沒有回覆這件事");
            failed++;
        }
        log.add("市場大事：查到 " + found + " 件（待確認）、查不到 " + failed + " 件");
        return new int[] { found, failed };
    }

    private void fail(long id, String why) {
        jdbc.update("""
                UPDATE market_note SET status = 'FAILED', ai_comment = ?, updated_at = now()
                WHERE id = ? AND status = 'RESEARCHING'
                """, trim(why, 1000), id);
    }

    /** 來源只收 https 網址，最多 5 筆 */
    static String sourcesJson(Object raw) {
        List<String> items = new ArrayList<>();
        if (raw instanceof List<?> list) {
            for (Object o : list) {
                if (!(o instanceof Map<?, ?> m) || items.size() >= 5) {
                    continue;
                }
                String url = str(m.get("url"));
                if (!url.startsWith("https://") || url.length() > 500 || url.contains("\"") || url.contains("\\")) {
                    continue;
                }
                String title = trim(str(m.get("title")), 200);
                items.add("{\"title\":" + quote(title) + ",\"url\":" + quote(url) + "}");
            }
        }
        return "[" + String.join(",", items) + "]";
    }

    private static String quote(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                case '\r' -> b.append("\\r");
                case '\t' -> b.append("\\t");
                default -> {
                    if (c < 0x20) {
                        b.append(String.format("\\u%04x", (int) c));
                    } else {
                        b.append(c);
                    }
                }
            }
        }
        return b.append('"').toString();
    }

    private static String str(Object o) {
        return o == null ? "" : o.toString().strip();
    }

    private static String trim(String s, int max) {
        return s.length() > max ? s.substring(0, max) : s;
    }
}
