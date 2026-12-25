package com.autotrade.job;

import java.time.Instant;

/** 一次執行紀錄 */
public record JobRunView(
        long id,
        String jobKey,
        String jobName,
        String triggerType,
        String triggeredBy,
        String status,
        Instant startedAt,
        Instant finishedAt,
        String message,
        String runner) {
}
