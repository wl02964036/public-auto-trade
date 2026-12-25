package com.autotrade.job;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.ExitCodeGenerator;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * GitHub Actions 用的進入點：設定 app.runner.job（環境變數 APP_RUNNER_JOB）時，
 * 程式啟動後執行那一個工作，結束後由 main 依結果決定 exit code。
 * app.runner.run-id（APP_RUNNER_RUN_ID）是後台「立即執行」建立的排隊紀錄。
 */
@Component
@ConditionalOnProperty(prefix = "app.runner", name = "job")
@Order(Integer.MAX_VALUE)
public class JobRunnerCommand implements ApplicationRunner, ExitCodeGenerator {

    private static final Logger log = LoggerFactory.getLogger(JobRunnerCommand.class);

    private final JobService jobService;
    private final RunnerProperties properties;
    private int exitCode;

    public JobRunnerCommand(JobService jobService, RunnerProperties properties) {
        this.jobService = jobService;
        this.properties = properties;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (properties.job() == null || properties.job().isBlank()) {
            return;
        }
        jobService.markRunnerProcess();
        // 排程設定要先存在（init 會建立預設值）
        jobService.init();
        Long runId = properties.runId() == null || properties.runId().isBlank() ? null
                : Long.valueOf(properties.runId().trim());
        log.info("Runner start: job={} runId={}", properties.job(), runId);
        exitCode = jobService.runFromRunner(properties.job(), runId) ? 0 : 1;
    }

    @Override
    public int getExitCode() {
        return exitCode;
    }
}
