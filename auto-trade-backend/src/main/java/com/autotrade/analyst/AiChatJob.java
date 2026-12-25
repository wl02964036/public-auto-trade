package com.autotrade.analyst;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.boot.json.JsonParserFactory;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.autotrade.job.JobContext;
import com.autotrade.job.JobDefinition;
import com.autotrade.push.Notifier;

/**
 * AI 對話（只能由對話頁觸發）。GitHub Actions 上：匯出資料包與待回答的問題 → Claude 寫回答 →
 * 這個工作讀回答檔（app.analyst.file）存起來並推播。沒回答到的問題標失敗。
 */
@Component
public class AiChatJob implements JobDefinition {

    static final int MAX_ANSWER = 8000;

    private final JdbcTemplate jdbc;
    private final Environment env;
    private final Notifier notifier;

    public AiChatJob(JdbcTemplate jdbc, Environment env, Notifier notifier) {
        this.jdbc = jdbc;
        this.env = env;
        this.notifier = notifier;
    }

    @Override
    public String key() {
        return ChatService.JOB_KEY;
    }

    @Override
    public String name() {
        return "AI 對話";
    }

    @Override
    public String description() {
        return "回答「AI 分析師 › 對話」的問題（由對話頁觸發，不定時執行）";
    }

    @Override
    public String defaultCron() {
        return "-";
    }

    @Override
    @SuppressWarnings("unchecked")
    public void run(JobContext ctx) {
        Map<Long, Long> pending = new HashMap<>();
        jdbc.query("SELECT id, user_id FROM ai_question WHERE status = 'QUEUED'",
                rs -> {
                    pending.put(rs.getLong(1), rs.getLong(2));
                });
        if (pending.isEmpty()) {
            ctx.log("沒有待回答的問題");
            return;
        }
        String file = env.getProperty("app.analyst.file");
        Map<String, Object> out = null;
        try {
            if (file != null && Files.exists(Path.of(file))) {
                out = JsonParserFactory.getJsonParser().parseMap(Files.readString(Path.of(file)));
            }
        } catch (java.io.IOException | RuntimeException e) {
            ctx.log("回答檔不是合法的 JSON：" + e.getClass().getSimpleName());
        }
        int answered = 0;
        if (out != null && out.get("answers") instanceof List<?> list) {
            for (Object o : list) {
                if (!(o instanceof Map<?, ?> m)) {
                    continue;
                }
                Map<String, Object> a = (Map<String, Object>) m;
                Long id = a.get("id") instanceof Number n ? n.longValue() : null;
                String text = a.get("answer") == null ? "" : a.get("answer").toString().strip();
                if (id == null || !pending.containsKey(id) || text.isEmpty()) {
                    continue;
                }
                if (text.length() > MAX_ANSWER) {
                    text = text.substring(0, MAX_ANSWER) + "…";
                }
                jdbc.update("""
                        UPDATE ai_question SET answer = ?, status = 'DONE', answered_at = now()
                        WHERE id = ? AND status = 'QUEUED'
                        """, text, id);
                notifier.chatAnswered(pending.remove(id), text);
                answered++;
            }
        }
        for (Map.Entry<Long, Long> e : pending.entrySet()) {
            jdbc.update("""
                    UPDATE ai_question SET status = 'FAILED', error = 'AI 沒有產生回答', answered_at = now()
                    WHERE id = ? AND status = 'QUEUED'
                    """, e.getKey());
        }
        ctx.log("回答 " + answered + " 題" + (pending.isEmpty() ? "" : "，" + pending.size() + " 題沒有回答"));
        if (answered == 0) {
            throw new IllegalStateException("AI 沒有產生回答，請看 GitHub Actions 的 Claude 步驟");
        }
    }
}
