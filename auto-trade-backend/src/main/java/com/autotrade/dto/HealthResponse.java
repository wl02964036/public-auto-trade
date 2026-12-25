package com.autotrade.dto;

import java.time.Instant;

/**
 * GET /api/health 的回傳內容，前端以此判斷後端是否連線正常。
 */
public record HealthResponse(
        String status,
        String application,
        String version,
        String message,
        Instant timestamp) {
}
