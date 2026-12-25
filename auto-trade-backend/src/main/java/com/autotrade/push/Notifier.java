package com.autotrade.push;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 產生通知（寫進 outbox，由 Render 上的 {@link PushSender} 送出）。寫失敗只記 log，不影響原本的工作。
 */
@Component
public class Notifier {

    private static final Logger log = LoggerFactory.getLogger(Notifier.class);

    private final PushRepository repository;

    public Notifier(PushRepository repository) {
        this.repository = repository;
    }

    /** 排程結束：手動執行的成功或失敗通知管理員；定時排程只有失敗才通知 */
    public void jobFinished(String jobName, boolean manual, boolean success, String lastLine) {
        // AI 對話成功時另外通知「AI 回答了你的問題」，不重複
        if (success && (!manual || jobName.equals("AI 對話"))) {
            return;
        }
        enqueue(success ? "JOB_DONE" : "JOB_FAILED", "ADMINS", null,
                (success ? "✓ " : "✗ ") + jobName + (success ? " 完成" : " 失敗"),
                lastLine == null ? "" : lastLine, "schedules/history");
    }

    public void aiReport(String kindLabel, String dataDate, String headline, int calls) {
        enqueue("AI_REPORT", "ADMINS", null, "AI " + kindLabel + "報告 " + dataDate,
                (headline == null ? "" : headline) + "（判斷 " + calls + " 筆）", "picks");
    }

    public void aiWeekly(String dataDate, String headline) {
        enqueue("AI_REPORT", "ADMINS", null, "AI 每週反省 " + dataDate, headline == null ? "" : headline,
                "analyst/reports");
    }

    public void chatAnswered(long userId, String answer) {
        String body = answer.replaceAll("\\s+", " ").strip();
        enqueue("AI_REPORT", "USER", userId, "AI 回答了你的問題", body.length() > 120 ? body.substring(0, 119) + "…" : body,
                "analyst/chat");
    }

    public void test(long userId) {
        enqueue("TEST", "USER", userId, "測試通知", "收到這則代表推播設定成功", "settings/notifications");
    }

    private void enqueue(String category, String audience, Long userId, String title, String body, String url) {
        try {
            repository.enqueue(category, audience, userId, title, body, url);
        } catch (RuntimeException e) {
            log.warn("Cannot enqueue push {}", category, e);
        }
    }
}
