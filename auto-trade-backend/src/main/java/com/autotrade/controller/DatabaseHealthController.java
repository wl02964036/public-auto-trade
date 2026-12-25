package com.autotrade.controller;

import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.autotrade.dto.DatabaseHealthResponse;

/**
 * 資料庫連線檢查。
 * 刻意和 /api/health 分開：外部監控（UptimeRobot）只 ping /api/health，
 * 不會碰資料庫，Neon 才能在沒人使用時休眠。
 */
@RestController
@RequestMapping("/api/health")
public class DatabaseHealthController {

    private static final Logger log = LoggerFactory.getLogger(DatabaseHealthController.class);

    private final JdbcTemplate jdbcTemplate;

    public DatabaseHealthController(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @GetMapping("/db")
    public ResponseEntity<DatabaseHealthResponse> database() {
        long start = System.nanoTime();
        try {
            String version = jdbcTemplate.queryForObject("SELECT version()", String.class);
            long latencyMs = (System.nanoTime() - start) / 1_000_000;
            return ResponseEntity.ok(new DatabaseHealthResponse(
                    "UP", shortVersion(version), latencyMs, "資料庫連線正常", Instant.now()));
        } catch (DataAccessException e) {
            // 詳細錯誤只寫在後端 log，不回傳給前端，避免洩漏主機或帳號資訊
            log.warn("Database health check failed", e);
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(new DatabaseHealthResponse(
                    "DOWN", null, null, "資料庫連線失敗", Instant.now()));
        }
    }

    /** "PostgreSQL 18.0 on x86_64-pc-linux-gnu, ..." → "PostgreSQL 18.0" */
    private static String shortVersion(String version) {
        if (version == null) {
            return null;
        }
        int idx = version.indexOf(" on ");
        return idx > 0 ? version.substring(0, idx) : version;
    }
}
