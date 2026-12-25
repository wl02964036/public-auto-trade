package com.autotrade.job;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 觸發 GitHub Actions 用（app.github.*）
 *
 * @param token    fine-grained token，只開這個 repo 的 Actions 讀寫權限（環境變數 APP_GITHUB_TOKEN）
 * @param repo     owner/repo
 * @param workflow workflow 檔名
 * @param ref      workflow 所在分支
 */
@ConfigurationProperties(prefix = "app.github")
public record GithubProperties(String token, String repo, String workflow, String ref) {

    public GithubProperties {
        repo = repo == null || repo.isBlank() ? "wl02964036/automated-trading-system" : repo;
        workflow = workflow == null || workflow.isBlank() ? "collect.yml" : workflow;
        ref = ref == null || ref.isBlank() ? "main" : ref;
    }

    public boolean hasToken() {
        return token != null && !token.isBlank();
    }
}
