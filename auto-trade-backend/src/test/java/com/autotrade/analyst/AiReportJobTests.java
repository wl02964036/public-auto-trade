package com.autotrade.analyst;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.env.MockEnvironment;

import com.autotrade.job.JobContext;

class AiReportJobTests {

    private final JobContext ctx = new JobContext(t -> {
    });

    @Test
    void missingOrBrokenReportFailsTheRun(@TempDir Path dir) throws Exception {
        MockEnvironment env = new MockEnvironment();
        AiReportJob job = new AiReportJob.PostMarket(null, env);
        assertThatThrownBy(() -> job.run(ctx)).hasMessageContaining("只能由 GitHub Actions");

        env.setProperty("app.analyst.file", dir.resolve("report.json").toString());
        assertThatThrownBy(() -> job.run(ctx)).hasMessageContaining("沒有產生報告");

        Files.writeString(dir.resolve("report.json"), "{not json");
        assertThatThrownBy(() -> job.run(ctx)).hasMessageContaining("不是合法的 JSON");

        Files.writeString(dir.resolve("report.json"), "{\"kind\":\"PREMARKET\"}");
        assertThatThrownBy(() -> job.run(ctx)).hasMessageContaining("跟排程 POSTMARKET 不同");
    }
}
