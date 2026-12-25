package com.autotrade.events;

import java.sql.Date;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.boot.json.JsonParserFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import com.autotrade.job.JobService;

/**
 * 市場大事：管理員記的重大事件（國安基金進場、選舉結果、戰爭、央行意外動作…），AI 寫報告與回答問題時會讀。
 * <ul>
 * <li>手動填：直接生效（ACTIVE）</li>
 * <li>只打一句話：存成 RESEARCHING、啟動 GitHub Actions 的「AI 查市場大事」，Claude 上網查日期與細項 → PENDING（待確認）
 * 或 FAILED（查不到）。管理員確認（可以先改）才變 ACTIVE。AI 查的東西可能錯（例如抓到舊新聞），所以一定要人確認。</li>
 * <li>資料包只帶 ACTIVE、事件日在基準日 14 天內（含已發生的）、還沒過「有效到」的</li>
 * </ul>
 */
@Service
public class MarketNoteService {

    public static final String JOB_KEY = "ai-event";
    static final int DAILY_LIMIT = 10;
    static final int MAX_QUERY = 300;
    static final int MAX_TITLE = 200;
    static final int MAX_DETAIL = 2000;
    static final int DEFAULT_DAYS = 30;
    static final int MAX_DAYS = 180;

    private final JdbcTemplate jdbc;
    private final JobService jobs;

    public MarketNoteService(JdbcTemplate jdbc, JobService jobs) {
        this.jdbc = jdbc;
        this.jobs = jobs;
    }

    public record NoteInput(LocalDate eventDate, String title, String detail, LocalDate validUntil) {
    }

    private static final String COLUMNS = """
            id, query, to_char(event_date, 'YYYY-MM-DD') AS "eventDate", title, detail,
            to_char(valid_until, 'YYYY-MM-DD') AS "validUntil", sources::text AS sources, status,
            ai_comment AS "aiComment", created_at AS "createdAt", confirmed_at AS "confirmedAt"
            """;

    /** 最近的市場大事（還在研究、待確認的排前面，其他依事件日新到舊） */
    public List<Map<String, Object>> list(long userId) {
        failStale();
        return jdbc.queryForList("SELECT " + COLUMNS + """
                FROM market_note WHERE user_id = ?
                ORDER BY CASE status WHEN 'RESEARCHING' THEN 0 WHEN 'PENDING' THEN 1 ELSE 2 END,
                    event_date DESC NULLS FIRST, id DESC
                LIMIT 60
                """, userId).stream().map(MarketNoteService::withSources).toList();
    }

    /** 只打一句話：請 AI 查 */
    public Map<String, Object> research(long userId, String email, String query) {
        String q = query == null ? "" : query.strip();
        if (q.isEmpty() || q.length() > MAX_QUERY) {
            throw bad("請用 1～" + MAX_QUERY + " 字描述這件事");
        }
        failStale();
        Integer active = jdbc.queryForObject("SELECT count(*) FROM market_note WHERE status = 'RESEARCHING'",
                Integer.class);
        if (active != null && active > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "上一件還在查，請等它完成");
        }
        Integer today = jdbc.queryForObject("""
                SELECT count(*) FROM market_note WHERE user_id = ? AND query IS NOT NULL
                  AND created_at >= date_trunc('day', now() AT TIME ZONE 'Asia/Taipei') AT TIME ZONE 'Asia/Taipei'
                """, Integer.class, userId);
        if (today != null && today >= DAILY_LIMIT) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "今天已經查了 " + DAILY_LIMIT + " 件，明天再查");
        }
        long id = jdbc.queryForObject(
                "INSERT INTO market_note (user_id, query, status) VALUES (?, ?, 'RESEARCHING') RETURNING id", Long.class,
                userId, q);
        try {
            long runId = jobs.runNow(JOB_KEY, email);
            jdbc.update("UPDATE market_note SET run_id = ? WHERE id = ?", runId, id);
        } catch (RuntimeException e) {
            jdbc.update("UPDATE market_note SET status = 'FAILED', ai_comment = ?, updated_at = now() WHERE id = ?",
                    "無法啟動 AI（" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()) + "）", id);
        }
        return get(userId, id);
    }

    /** 手動填：直接生效 */
    public Map<String, Object> create(long userId, NoteInput in) {
        NoteInput v = validate(in);
        long id = jdbc.queryForObject("""
                INSERT INTO market_note (user_id, event_date, title, detail, valid_until, status, confirmed_at)
                VALUES (?, ?, ?, ?, ?, 'ACTIVE', now()) RETURNING id
                """, Long.class, userId, Date.valueOf(v.eventDate()), v.title(), v.detail(), Date.valueOf(v.validUntil()));
        return get(userId, id);
    }

    /** 修改內容（AI 查到的待確認資料也可以先改再確認）；confirm = true 時一起確認生效 */
    public Map<String, Object> update(long userId, long id, NoteInput in, boolean confirm) {
        Map<String, Object> note = get(userId, id);
        if ("RESEARCHING".equals(note.get("status"))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "AI 還在查，等它查完再改");
        }
        NoteInput v = validate(in);
        jdbc.update("""
                UPDATE market_note SET event_date = ?, title = ?, detail = ?, valid_until = ?, updated_at = now(),
                    status = CASE WHEN ? THEN 'ACTIVE' ELSE status END,
                    confirmed_at = CASE WHEN ? AND confirmed_at IS NULL THEN now() ELSE confirmed_at END
                WHERE id = ? AND user_id = ?
                """, Date.valueOf(v.eventDate()), v.title(), v.detail(), Date.valueOf(v.validUntil()), confirm, confirm,
                id, userId);
        return get(userId, id);
    }

    public void delete(long userId, long id) {
        if (jdbc.update("DELETE FROM market_note WHERE id = ? AND user_id = ?", id, userId) != 1) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到這件事");
        }
    }

    Map<String, Object> get(long userId, long id) {
        return jdbc.queryForList("SELECT " + COLUMNS + " FROM market_note WHERE id = ? AND user_id = ?", id, userId)
                .stream().findFirst().map(MarketNoteService::withSources)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到這件事"));
    }

    /** 超過 30 分鐘還在查（GitHub Actions 中途失敗）就當失敗 */
    void failStale() {
        jdbc.update("""
                UPDATE market_note SET status = 'FAILED', ai_comment = '逾時沒有查完', updated_at = now()
                WHERE status = 'RESEARCHING' AND created_at < now() - interval '30 minutes'
                """);
    }

    static NoteInput validate(NoteInput in) {
        if (in == null || in.eventDate() == null) {
            throw bad("請填日期");
        }
        String title = in.title() == null ? "" : in.title().strip();
        if (title.isEmpty() || title.length() > MAX_TITLE) {
            throw bad("標題要 1～" + MAX_TITLE + " 字");
        }
        String detail = in.detail() == null ? null : in.detail().strip();
        if (detail != null && detail.length() > MAX_DETAIL) {
            throw bad("細項最多 " + MAX_DETAIL + " 字");
        }
        LocalDate until = in.validUntil() == null ? in.eventDate().plusDays(DEFAULT_DAYS) : in.validUntil();
        if (until.isBefore(in.eventDate())) {
            throw bad("有效到不能早於事件日");
        }
        if (until.isAfter(in.eventDate().plusDays(MAX_DAYS))) {
            throw bad("有效期最多 " + MAX_DAYS + " 天");
        }
        return new NoteInput(in.eventDate(), title, detail == null || detail.isEmpty() ? null : detail, until);
    }

    private static Map<String, Object> withSources(Map<String, Object> row) {
        Map<String, Object> m = new LinkedHashMap<>(row);
        Object s = m.get("sources");
        m.put("sources", s == null ? List.of() : JsonParserFactory.getJsonParser().parseList(s.toString()));
        return m;
    }

    private static String str(Object o) {
        return o == null ? "" : o.toString().strip();
    }

    private static String trim(String s, int max) {
        return s.length() > max ? s.substring(0, max) : s;
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
