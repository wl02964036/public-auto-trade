package com.autotrade.job;

import java.net.URI;
import java.util.Map;

import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** 透過 GitHub API 啟動收集資料的 workflow（workflow_dispatch） */
@Component
public class GithubDispatcher {

    private final GithubProperties properties;
    private final RestClient restClient = RestClient.create();

    public GithubDispatcher(GithubProperties properties) {
        this.properties = properties;
    }

    /**
     * repo 是 owner/repo，中間的斜線不能被編碼成 %2F（用 URI 樣板變數會被編碼，GitHub 就回 404），
     * 所以直接組字串。
     */
    static URI dispatchUri(GithubProperties p) {
        return URI.create("https://api.github.com/repos/" + p.repo() + "/actions/workflows/" + p.workflow()
                + "/dispatches");
    }

    /** @throws IllegalStateException 沒設定 token 或 GitHub 拒絕 */
    public void dispatch(String jobKey, long runId) {
        if (!properties.hasToken()) {
            throw new IllegalStateException("尚未設定 APP_GITHUB_TOKEN，無法啟動 GitHub Actions");
        }
        try {
            restClient.post()
                    .uri(dispatchUri(properties))
                    .headers(h -> {
                        h.setBearerAuth(properties.token());
                        h.set("Accept", "application/vnd.github+json");
                        h.set("X-GitHub-Api-Version", "2022-11-28");
                    })
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("ref", properties.ref(),
                            "inputs", Map.of("job", jobKey, "run_id", String.valueOf(runId))))
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientException e) {
            throw new IllegalStateException("GitHub 拒絕啟動 workflow：" + e.getMessage(), e);
        }
    }
}
