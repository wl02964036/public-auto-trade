package com.autotrade.job;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 對應 application.yml 的 app.jobs.*
 *
 * @param mode   local = 排程在這個程式裡執行（本機開發、測試）；
 *               github = 排程由 GitHub Actions 執行，這個程式只負責觸發與顯示（Render 正式環境）
 * @param runner 這個程式的身分，寫進執行紀錄（例如 render、github-actions、local）
 */
@ConfigurationProperties(prefix = "app.jobs")
public record JobsProperties(String mode, String runner) {

    public JobsProperties {
        mode = mode == null || mode.isBlank() ? "local" : mode.trim().toLowerCase();
        runner = runner == null || runner.isBlank() ? "local" : runner.trim();
    }

    public boolean github() {
        return "github".equals(mode);
    }
}
