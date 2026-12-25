package com.autotrade.analyst;

import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import com.autotrade.job.JobService;

/**
 * AI 對話：問題存起來、啟動 GitHub Actions 的「AI 對話」工作，Claude 讀資料包與最近幾則對話後回答。
 * Pro 訂閱額度有限：一次只處理一題，每人每天最多 {@value #DAILY_LIMIT} 題。
 */
@Service
public class ChatService {

    static final int DAILY_LIMIT = 20;
    static final int MAX_LENGTH = 1000;
    public static final String JOB_KEY = "ai-chat";

    private final JdbcTemplate jdbc;
    private final JobService jobs;

    public ChatService(JdbcTemplate jdbc, JobService jobs) {
        this.jdbc = jdbc;
        this.jobs = jobs;
    }

    /** 最近的對話（舊到新） */
    public List<Map<String, Object>> history(long userId, int limit) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT id, question, answer, status, error, created_at AS "createdAt", answered_at AS "answeredAt"
                FROM ai_question WHERE user_id = ? ORDER BY id DESC LIMIT ?
                """, userId, limit);
        java.util.Collections.reverse(rows);
        return rows;
    }

    public Map<String, Object> ask(long userId, String email, String question) {
        String q = question == null ? "" : question.strip();
        if (q.isEmpty() || q.length() > MAX_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "問題要 1～" + MAX_LENGTH + " 字");
        }
        // 超過 30 分鐘還沒回答（GitHub Actions 中途失敗）就當失敗，不要一直卡住
        jdbc.update("""
                UPDATE ai_question SET status = 'FAILED', error = '逾時沒有回答', answered_at = now()
                WHERE status = 'QUEUED' AND created_at < now() - interval '30 minutes'
                """);
        Integer active = jdbc.queryForObject("SELECT count(*) FROM ai_question WHERE status = 'QUEUED'",
                Integer.class);
        if (active != null && active > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "上一題還在回答，請等它完成");
        }
        Integer today = jdbc.queryForObject("""
                SELECT count(*) FROM ai_question
                WHERE user_id = ? AND created_at >= date_trunc('day', now() AT TIME ZONE 'Asia/Taipei') AT TIME ZONE 'Asia/Taipei'
                """, Integer.class, userId);
        if (today != null && today >= DAILY_LIMIT) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "今天已經問了 " + DAILY_LIMIT + " 題，明天再問");
        }
        Long id = jdbc.queryForObject(
                "INSERT INTO ai_question (user_id, question, status) VALUES (?, ?, 'QUEUED') RETURNING id", Long.class,
                userId, q);
        try {
            long runId = jobs.runNow(JOB_KEY, email);
            jdbc.update("UPDATE ai_question SET run_id = ? WHERE id = ?", runId, id);
        } catch (RuntimeException e) {
            jdbc.update("UPDATE ai_question SET status = 'FAILED', error = ?, answered_at = now() WHERE id = ?",
                    "無法啟動 AI（" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()) + "）",
                    id);
        }
        return jdbc.queryForMap("""
                SELECT id, question, answer, status, error, created_at AS "createdAt", answered_at AS "answeredAt"
                FROM ai_question WHERE id = ?
                """, id);
    }
}
