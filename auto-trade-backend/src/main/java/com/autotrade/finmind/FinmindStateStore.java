package com.autotrade.finmind;

import java.time.Instant;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * FinMind 相關狀態存在資料庫（app_setting），讓 GitHub Actions 每次執行與 Render 後台看到同一份：
 * - finmind.pause：保險絲暫停到何時、原因
 * - finmind.usage：最後一次查到的用量
 */
@Repository
public class FinmindStateStore {

    private static final String PAUSE = "finmind.pause";
    private static final String USAGE = "finmind.usage";

    private final JdbcTemplate jdbc;

    public FinmindStateStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record Usage(Integer used, Integer limit, Instant checkedAt) {
    }

    public FinmindGuard.Pause loadPause() {
        String v = read(PAUSE);
        if (v == null || v.isBlank()) {
            return null;
        }
        String[] parts = v.split("\\|", 2);
        return new FinmindGuard.Pause(Instant.parse(parts[0]), parts.length > 1 ? parts[1] : "");
    }

    public void savePause(FinmindGuard.Pause pause) {
        write(PAUSE, pause.until() + "|" + pause.reason(), "FinMind 保險絲暫停狀態");
    }

    public Usage loadUsage() {
        String v = read(USAGE);
        if (v == null || v.isBlank()) {
            return null;
        }
        String[] p = v.split("\\|", 3);
        return new Usage(Integer.valueOf(p[0]), Integer.valueOf(p[1]), Instant.parse(p[2]));
    }

    public void saveUsage(int used, int limit, Instant at) {
        write(USAGE, used + "|" + limit + "|" + at, "最後一次查到的 FinMind 用量");
    }

    private String read(String key) {
        List<String> v = jdbc.queryForList("SELECT setting_value FROM app_setting WHERE setting_key = ?",
                String.class, key);
        return v.isEmpty() ? null : v.get(0);
    }

    private void write(String key, String value, String description) {
        jdbc.update("""
                INSERT INTO app_setting (setting_key, setting_value, description) VALUES (?, ?, ?)
                ON CONFLICT (setting_key) DO UPDATE SET setting_value = EXCLUDED.setting_value, updated_at = now()
                """, key, value, description);
    }
}
