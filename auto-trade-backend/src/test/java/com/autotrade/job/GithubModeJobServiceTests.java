package com.autotrade.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.server.ResponseStatusException;

import com.autotrade.collect.FakeFinmindConfig;

/** 正式環境模式：後台「立即執行」→ 排隊 → GitHub Actions 認領並執行 */
@SpringBootTest(properties = { "app.jobs.mode=github", "app.jobs.runner=test-runner" })
@Import(FakeFinmindConfig.class)
class GithubModeJobServiceTests {

    @Autowired
    private JobService jobService;
    @Autowired
    private JdbcTemplate jdbc;
    @MockitoBean
    private GithubDispatcher dispatcher;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM job_run WHERE job_key IN ('monthly-revenue', 'ai-chat')");
    }

    private String status(long runId) {
        return jdbc.queryForObject("SELECT status FROM job_run WHERE id = ?", String.class, runId);
    }

    @Test
    void runNowQueuesAndDispatchesThenTheRunnerClaimsIt() {
        long runId = jobService.runNow("monthly-revenue", "admin@example.com");
        assertThat(status(runId)).isEqualTo("QUEUED");
        verify(dispatcher).dispatch("monthly-revenue", runId);

        // 排隊中不能再按一次
        assertThatThrownBy(() -> jobService.runNow("monthly-revenue", "admin@example.com"))
                .isInstanceOf(ResponseStatusException.class);

        assertThat(jobService.runFromRunner("monthly-revenue", runId)).isTrue();
        assertThat(status(runId)).isEqualTo("SUCCESS");
        assertThat(jdbc.queryForObject("SELECT runner FROM job_run WHERE id = ?", String.class, runId))
                .isEqualTo("test-runner");
    }

    @Test
    void failedDispatchMarksTheRunFailed() {
        doThrow(new IllegalStateException("bad token")).when(dispatcher).dispatch(eq("monthly-revenue"), anyLong());
        assertThatThrownBy(() -> jobService.runNow("monthly-revenue", "admin@example.com"))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(jdbc.queryForObject("SELECT status FROM job_run WHERE job_key = 'monthly-revenue'", String.class))
                .isEqualTo("FAILED");
    }

    @Test
    void renderDispatchesScheduledRunsAndTheRunnerSkipsDisabledJobs() {
        jobService.triggerScheduled("monthly-revenue");
        Long runId = jdbc.queryForObject(
                "SELECT id FROM job_run WHERE job_key = 'monthly-revenue' AND trigger_type = 'SCHEDULED'", Long.class);
        assertThat(status(runId)).isEqualTo("QUEUED");
        verify(dispatcher).dispatch("monthly-revenue", runId);

        // 已在排隊中：時間再到也不會重複觸發
        jobService.triggerScheduled("monthly-revenue");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM job_run WHERE job_key = 'monthly-revenue'",
                Integer.class)).isEqualTo(1);

        jdbc.update("DELETE FROM job_run WHERE job_key = 'monthly-revenue'");
        jobService.update("monthly-revenue", false, null, "admin@example.com");
        try {
            assertThat(jobService.runFromRunner("monthly-revenue", null)).isTrue();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM job_run WHERE job_key = 'monthly-revenue'",
                    Integer.class)).isZero();
            assertThat(jobService.get("monthly-revenue").cronEditable()).isTrue();
        } finally {
            jobService.update("monthly-revenue", true, null, "admin@example.com");
        }
    }

    @Test
    void preparedRunShowsRunningAndTheLastStepContinuesIt() {
        long runId = jobService.runNow("monthly-revenue", "admin@example.com");
        assertThat(jobService.prepareRun("monthly-revenue", runId, "開始準備資料包")).isTrue();
        assertThat(status(runId)).isEqualTo("RUNNING");
        jobService.noteRun(runId, "資料包已匯出");
        // 排隊超過 30 分鐘的規則不適用：已經在執行中
        jdbc.update("UPDATE job_run SET started_at = now() - interval '40 minutes' WHERE id = ?", runId);
        jobService.list();
        assertThat(status(runId)).isEqualTo("RUNNING");
        // 執行中不能再按
        assertThatThrownBy(() -> jobService.runNow("monthly-revenue", "admin@example.com"))
                .isInstanceOf(ResponseStatusException.class);
        // 不能認領第二次
        assertThat(jobService.prepareRun("monthly-revenue", runId, "again")).isFalse();

        assertThat(jobService.runFromRunner("monthly-revenue", runId)).isTrue();
        assertThat(status(runId)).isEqualTo("SUCCESS");
        String message = jdbc.queryForObject("SELECT message FROM job_run WHERE id = ?", String.class, runId);
        assertThat(message).contains("開始準備資料包").contains("資料包已匯出").contains("完成");
        assertThat(message.indexOf("開始準備資料包")).isLessThan(message.indexOf("完成"));
    }

    @Test
    void failedPreparationMarksTheRunFailed() {
        long runId = jobService.runNow("monthly-revenue", "admin@example.com");
        jobService.prepareRun("monthly-revenue", runId, "開始準備資料包");
        jobService.failPrepared("monthly-revenue", runId, "匯出資料包失敗：boom");
        assertThat(status(runId)).isEqualTo("FAILED");
        assertThat(jdbc.queryForObject("SELECT message FROM job_run WHERE id = ?", String.class, runId))
                .contains("開始準備資料包").contains("boom");
        // 最後一步不會再執行它
        assertThat(jobService.runFromRunner("monthly-revenue", runId)).isTrue();
        assertThat(status(runId)).isEqualTo("FAILED");
    }

    @Test
    void stuckAiRunsFailAfter90Minutes() {
        long ai = jobService.runNow("ai-chat", "admin@example.com");
        jobService.prepareRun("ai-chat", ai, "開始準備資料包");
        long other = jobService.runNow("monthly-revenue", "admin@example.com");
        jobService.prepareRun("monthly-revenue", other, "x");
        jdbc.update("UPDATE job_run SET started_at = now() - interval '100 minutes' WHERE id IN (?, ?)", ai, other);
        jobService.list();
        assertThat(status(ai)).isEqualTo("FAILED");
        assertThat(status(other)).isEqualTo("RUNNING");
        jdbc.update("DELETE FROM job_run WHERE id = ?", other);
    }
}
