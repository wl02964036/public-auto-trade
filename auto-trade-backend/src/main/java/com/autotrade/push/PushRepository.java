package com.autotrade.push;

import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** 推播訂閱、偏好、待送通知 */
@Repository
public class PushRepository {

    private final JdbcTemplate jdbc;

    public PushRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record Subscription(long id, long userId, String endpoint, String p256dh, String auth) {
    }

    public record Outbox(long id, String category, String audience, Long userId, String title, String body,
            String url, int attempts) {
    }

    public record Preferences(boolean jobDone, boolean jobFailed, boolean aiReport, boolean siteUpdate) {
        static final Preferences ALL = new Preferences(true, true, true, true);
    }

    // ------------------------------------------------------------ 訂閱

    /** 同一個 endpoint 換人登入時改掛到新的人 */
    /** 還有排程在排隊或執行中（GitHub Actions 跑完會寫推播） */
    public boolean jobsInFlight() {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM job_run WHERE status IN ('QUEUED', 'RUNNING')",
                Integer.class);
        return n != null && n > 0;
    }

    public void saveSubscription(long userId, String endpoint, String p256dh, String auth, String device) {
        jdbc.update("""
                INSERT INTO push_subscription (user_id, endpoint, p256dh, auth, device) VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (endpoint) DO UPDATE SET user_id = EXCLUDED.user_id, p256dh = EXCLUDED.p256dh,
                    auth = EXCLUDED.auth, device = EXCLUDED.device, failures = 0
                """, userId, endpoint, p256dh, auth, device);
    }

    public int subscriptionCount(long userId) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM push_subscription WHERE user_id = ?", Integer.class,
                userId);
        return n == null ? 0 : n;
    }

    /** 最舊的訂閱（超過上限時換掉它） */
    public void deleteOldestSubscription(long userId) {
        jdbc.update("""
                DELETE FROM push_subscription WHERE id = (
                    SELECT id FROM push_subscription WHERE user_id = ? ORDER BY coalesce(last_success_at, created_at) LIMIT 1)
                """, userId);
    }

    /** 這個人最近一次測試通知的時間（還沒送出的也算） */
    public boolean recentTest(long userId, int seconds) {
        Integer n = jdbc.queryForObject("""
                SELECT count(*) FROM push_outbox WHERE category = 'TEST' AND user_id = ?
                AND (sent_at IS NULL OR created_at > now() - make_interval(secs => ?))
                AND created_at > now() - interval '1 day'
                """, Integer.class, userId, seconds);
        return n != null && n > 0;
    }

    public boolean deleteSubscription(long userId, String endpoint) {
        return jdbc.update("DELETE FROM push_subscription WHERE user_id = ? AND endpoint = ?", userId, endpoint) == 1;
    }

    public void deleteSubscription(long id) {
        jdbc.update("DELETE FROM push_subscription WHERE id = ?", id);
    }

    public List<Map<String, Object>> devices(long userId) {
        return jdbc.queryForList("""
                SELECT device, created_at AS "createdAt", last_success_at AS "lastSuccessAt"
                FROM push_subscription WHERE user_id = ? ORDER BY created_at
                """, userId);
    }

    public boolean subscribed(long userId, String endpoint) {
        Integer n = jdbc.queryForObject(
                "SELECT count(*) FROM push_subscription WHERE user_id = ? AND endpoint = ?", Integer.class, userId,
                endpoint);
        return n != null && n > 0;
    }

    public void markSuccess(long id) {
        jdbc.update("UPDATE push_subscription SET failures = 0, last_success_at = now() WHERE id = ?", id);
    }

    /** 連續失敗太多次就刪掉（裝置可能換了） */
    public void markFailure(long id, int maxFailures) {
        jdbc.update("UPDATE push_subscription SET failures = failures + 1 WHERE id = ?", id);
        jdbc.update("DELETE FROM push_subscription WHERE id = ? AND failures >= ?", id, maxFailures);
    }

    // ------------------------------------------------------------ 偏好

    public Preferences preferences(long userId) {
        List<Preferences> list = jdbc.query("""
                SELECT job_done, job_failed, ai_report, site_update FROM push_preference WHERE user_id = ?
                """, (rs, i) -> new Preferences(rs.getBoolean(1), rs.getBoolean(2), rs.getBoolean(3),
                rs.getBoolean(4)), userId);
        return list.isEmpty() ? Preferences.ALL : list.get(0);
    }

    public void savePreferences(long userId, Preferences p) {
        jdbc.update("""
                INSERT INTO push_preference (user_id, job_done, job_failed, ai_report, site_update)
                VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (user_id) DO UPDATE SET job_done = EXCLUDED.job_done, job_failed = EXCLUDED.job_failed,
                    ai_report = EXCLUDED.ai_report, site_update = EXCLUDED.site_update
                """, userId, p.jobDone(), p.jobFailed(), p.aiReport(), p.siteUpdate());
    }

    // ------------------------------------------------------------ 待送通知

    public void enqueue(String category, String audience, Long userId, String title, String body, String url) {
        jdbc.update("""
                INSERT INTO push_outbox (category, audience, user_id, title, body, url) VALUES (?, ?, ?, ?, ?, ?)
                """, category, audience, userId, cut(title, 120), cut(body == null ? "" : body, 500),
                cut(url == null ? "" : url, 200));
    }

    /** 一天內還沒送出的（超過一天就不送了，過時的通知沒有意義） */
    public List<Outbox> pending(int limit, int maxAttempts) {
        return jdbc.query("""
                SELECT id, category, audience, user_id, title, body, url, attempts FROM push_outbox
                WHERE sent_at IS NULL AND attempts < ? AND created_at > now() - interval '1 day'
                ORDER BY audience = 'USER', id LIMIT ?
                """, (rs, i) -> new Outbox(rs.getLong(1), rs.getString(2), rs.getString(3),
                (Long) rs.getObject(4), rs.getString(5), rs.getString(6), rs.getString(7), rs.getInt(8)),
                maxAttempts, limit);
    }

    /** 收件人的訂閱：依對象與偏好過濾 */
    public List<Subscription> recipients(Outbox o) {
        String pref = switch (o.category()) {
            case "JOB_DONE" -> "job_done";
            case "JOB_FAILED" -> "job_failed";
            case "AI_REPORT" -> "ai_report";
            case "SITE_UPDATE" -> "site_update";
            default -> null; // TEST：一定送
        };
        String who = switch (o.audience()) {
            case "USER" -> "u.id = " + o.userId();
            case "ADMINS" -> "u.role = 'ADMIN'";
            default -> "true";
        };
        String sql = "SELECT s.id, s.user_id, s.endpoint, s.p256dh, s.auth FROM push_subscription s "
                + "JOIN app_user u ON u.id = s.user_id LEFT JOIN push_preference p ON p.user_id = s.user_id "
                + "WHERE " + who + (pref == null ? "" : " AND coalesce(p." + pref + ", true)");
        return jdbc.query(sql, (rs, i) -> new Subscription(rs.getLong(1), rs.getLong(2), rs.getString(3),
                rs.getString(4), rs.getString(5)));
    }

    public void markSent(long id, String result) {
        jdbc.update("UPDATE push_outbox SET sent_at = now(), attempts = attempts + 1, result = ? WHERE id = ?",
                cut(result, 300), id);
    }

    public void markAttempt(long id, String result) {
        jdbc.update("UPDATE push_outbox SET attempts = attempts + 1, result = ? WHERE id = ?", cut(result, 300), id);
    }

    private static String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }
}
