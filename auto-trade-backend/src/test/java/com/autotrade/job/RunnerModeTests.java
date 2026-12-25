package com.autotrade.job;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import com.autotrade.collect.FakeFinmindConfig;

/**
 * GitHub Actions 的執行方式：runner profile、不開網頁伺服器，啟動後執行 APP_RUNNER_JOB 指定的工作。
 * （正式執行時 migration 由 Render 負責；這裡為了測試資料庫打開 Flyway）
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = { "spring.flyway.enabled=true", "app.runner.job=monthly-revenue" })
@ActiveProfiles("runner")
@Import(FakeFinmindConfig.class)
class RunnerModeTests {

    @Autowired
    private ApplicationContext context;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void runsTheJobOnStartupWithoutAWebServer() {
        assertThat(context.getBeansOfType(JobRunnerCommand.class)).hasSize(1);
        assertThat(context.getBean(JobRunnerCommand.class).getExitCode()).isZero();
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM job_run WHERE job_key = 'monthly-revenue' AND runner = 'github-actions' "
                        + "AND status = 'SUCCESS'", Integer.class)).isPositive();
    }
}
