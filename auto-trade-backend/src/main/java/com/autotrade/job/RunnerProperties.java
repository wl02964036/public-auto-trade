package com.autotrade.job;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * app.runner.*：GitHub Actions 執行單一工作時使用
 *
 * @param job   要執行的工作（例如 daily-market）
 * @param runId 後台「立即執行」建立的排隊紀錄 ID；定時排程留空
 */
@ConfigurationProperties(prefix = "app.runner")
public record RunnerProperties(String job, String runId) {
}
