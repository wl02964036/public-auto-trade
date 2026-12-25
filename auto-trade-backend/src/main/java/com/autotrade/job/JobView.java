package com.autotrade.job;

import java.time.Instant;

/**
 * 排程列表回傳給前端的資料
 *
 * @param cronEditable false = 排程時間寫在 GitHub Actions 的 workflow 裡，後台不能改
 */
public record JobView(
        String key,
        String name,
        String description,
        String cron,
        String defaultCron,
        boolean enabled,
        boolean running,
        Instant nextRunAt,
        JobRunView lastRun,
        boolean cronEditable) {
}
