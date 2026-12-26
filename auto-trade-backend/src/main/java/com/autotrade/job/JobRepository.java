package com.autotrade.job;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

/** 排程設定與執行紀錄的資料存取 */
@Repository
public class JobRepository {

    private final JdbcTemplate jdbc;

    public JobRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record Setting(String jobKey, boolean enabled, String cron) {
    }

    /** 沒有設定時用預設值建立 */
    public void ensureSetting(String jobKey, String defaultCron) {
        jdbc.update("INSERT INTO job_setting (job_key, enabled, cron) VALUES (?, TRUE, ?) ON CONFLICT (job_key) DO NOTHING",
                jobKey, defaultCron);
    }

    public Optional<Setting> findSetting(String jobKey) {
        return jdbc.query("SELECT job_key, enabled, cron FROM job_setting WHERE job_key = ?",
                (rs, i) -> new Setting(rs.getString(1), rs.getBoolean(2), rs.getString(3)), jobKey)
                .stream().findFirst();
    }

    public void updateSetting(String jobKey, boolean enabled, String cron, String updatedBy) {
        jdbc.update("UPDATE job_setting SET enabled = ?, cron = ?, updated_at = now(), updated_by = ? WHERE job_key = ?",
                enabled, cron, updatedBy, jobKey);
    }

    public long startRun(String jobKey, String triggerType, String triggeredBy, String runner) {
        return insertRun(jobKey, triggerType, triggeredBy, "RUNNING", runner);
    }

    /** 已送出給 GitHub Actions、還沒開始執行 */
    public long queueRun(String jobKey, String triggerType, String triggeredBy) {
        return insertRun(jobKey, triggerType, triggeredBy, "QUEUED", null);
    }

    private long insertRun(String jobKey, String triggerType, String triggeredBy, String status, String runner) {
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            var ps = con.prepareStatement(
                    "INSERT INTO job_run (job_key, trigger_type, triggered_by, status, runner) VALUES (?, ?, ?, ?, ?)",
                    new String[] { "id" });
            ps.setString(1, jobKey);
            ps.setString(2, triggerType);
            ps.setString(3, triggeredBy);
            ps.setString(4, status);
            ps.setString(5, runner);
            return ps;
        }, keys);
        return keys.getKey().longValue();
    }

    /** GitHub Actions 開始執行排隊中的紀錄；不是 QUEUED（例如已逾時）就回傳 false */
    public boolean claimRun(long runId, String jobKey, String runner) {
        return jdbc.update("UPDATE job_run SET status = 'RUNNING', started_at = now(), runner = ? "
                + "WHERE id = ? AND job_key = ? AND status = 'QUEUED'", runner, runId, jobKey) == 1;
    }

    /**
     * 已經由 AI 報告／對話的準備步驟認領（{@link #claimRun} 過、還在執行中）：最後一步接著執行，不用再認領。
     */
    public boolean isPrepared(long runId, String jobKey, String runner) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM job_run WHERE id = ? AND job_key = ? "
                + "AND status = 'RUNNING' AND runner = ?", Integer.class, runId, jobKey, runner);
        return n != null && n == 1;
    }

    /** 在執行紀錄後面加一行（不覆蓋） */
    public void appendMessage(long runId, String line) {
        jdbc.update("UPDATE job_run SET message = COALESCE(message || E'\\n', '') || ? WHERE id = ?", line, runId);
    }

    public String message(long runId) {
        List<String> m = jdbc.queryForList("SELECT message FROM job_run WHERE id = ?", String.class, runId);
        return m.isEmpty() ? null : m.get(0);
    }

    public boolean isManual(long runId) {
        java.util.List<String> t = jdbc.queryForList("SELECT trigger_type FROM job_run WHERE id = ?", String.class,
                runId);
        return !t.isEmpty() && "MANUAL".equals(t.get(0));
    }

    /** 這個排程是否有排隊中或執行中的紀錄 */
    public boolean hasActiveRun(String jobKey) {
        Integer n = jdbc.queryForObject(
                "SELECT count(*) FROM job_run WHERE job_key = ? AND status IN ('QUEUED', 'RUNNING')", Integer.class,
                jobKey);
        return n != null && n > 0;
    }

    /**
     * 太久沒結束的紀錄標成失敗（GitHub Actions 單次最多 6 小時；排隊 30 分鐘還沒開始代表 workflow 沒啟動）。
     * AI 報告／對話在匯出資料包時就開始執行，最多等資料 25 分鐘＋Claude 30 分鐘，超過 90 分鐘代表 workflow 中途停了
     * （例如被取消、驗證執行檔失敗），不用等 6 小時。
     */
    public int failStaleRuns() {
        return jdbc.update("UPDATE job_run SET status = 'FAILED', finished_at = now(), "
                + "message = COALESCE(message || E'\\n', '') || CASE status "
                + "WHEN 'QUEUED' THEN 'GitHub Actions 沒有開始執行（逾時）' ELSE '執行逾時或中斷' END "
                + "WHERE (status = 'QUEUED' AND started_at < now() - interval '30 minutes') "
                + "OR (status = 'RUNNING' AND started_at < now() - interval '6 hours') "
                + "OR (status = 'RUNNING' AND job_key IN ('ai-report-postmarket', 'ai-report-premarket', 'ai-report-weekly', 'ai-chat', 'ai-event', 'ai-debate') "
                + "AND started_at < now() - interval '90 minutes')");
    }

    public void updateMessage(long runId, String message) {
        jdbc.update("UPDATE job_run SET message = ? WHERE id = ?", message, runId);
    }

    public void finishRun(long runId, String status, String message) {
        jdbc.update("UPDATE job_run SET status = ?, finished_at = now(), message = ? WHERE id = ?",
                status, message, runId);
    }

    /** 服務重啟時，把這個程式上次沒跑完的紀錄標成失敗（只限同一個執行者，不動 GitHub Actions 的） */
    public int failInterruptedRuns(String runner) {
        return jdbc.update("UPDATE job_run SET status = 'FAILED', finished_at = now(), "
                + "message = COALESCE(message || E'\\n', '') || '服務重新啟動，執行中斷' "
                + "WHERE status = 'RUNNING' AND (runner = ? OR runner IS NULL)", runner);
    }

    public Optional<JobRunView> findLastRun(String jobKey, Function<String, String> nameOf) {
        return jdbc.query("SELECT * FROM job_run WHERE job_key = ? ORDER BY started_at DESC LIMIT 1",
                (rs, i) -> map(rs, nameOf), jobKey).stream().findFirst();
    }

    public Optional<JobRunView> findRun(long id, Function<String, String> nameOf) {
        return jdbc.query("SELECT * FROM job_run WHERE id = ?", (rs, i) -> map(rs, nameOf), id).stream().findFirst();
    }

    public List<JobRunView> findRuns(String jobKey, int limit, Function<String, String> nameOf) {
        if (jobKey == null) {
            return jdbc.query("SELECT * FROM job_run ORDER BY started_at DESC LIMIT ?",
                    (rs, i) -> map(rs, nameOf), limit);
        }
        return jdbc.query("SELECT * FROM job_run WHERE job_key = ? ORDER BY started_at DESC LIMIT ?",
                (rs, i) -> map(rs, nameOf), jobKey, limit);
    }

    public Map<String, Object> raw(long id) {
        return jdbc.queryForMap("SELECT * FROM job_run WHERE id = ?", id);
    }

    private static JobRunView map(ResultSet rs, Function<String, String> nameOf) throws SQLException {
        String key = rs.getString("job_key");
        return new JobRunView(rs.getLong("id"), key, nameOf.apply(key), rs.getString("trigger_type"),
                rs.getString("triggered_by"), rs.getString("status"), instant(rs.getTimestamp("started_at")),
                instant(rs.getTimestamp("finished_at")), rs.getString("message"), rs.getString("runner"));
    }

    private static Instant instant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}
