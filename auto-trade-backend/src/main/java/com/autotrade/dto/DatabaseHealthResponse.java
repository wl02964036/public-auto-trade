package com.autotrade.dto;

import java.time.Instant;

/**
 * GET /api/health/db 的回傳內容
 *
 * @param status    UP / DOWN
 * @param database  資料庫版本，例如 PostgreSQL 18.0；連線失敗時為 null
 * @param latencyMs 查詢花費的毫秒數（Neon 休眠剛被喚醒時會比較久）
 */
public record DatabaseHealthResponse(
        String status,
        String database,
        Long latencyMs,
        String message,
        Instant timestamp) {
}
