package com.autotrade.job;

import java.time.Instant;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.scheduling.support.CronTrigger;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * 排程管理，有兩種模式（app.jobs.mode）：
 * <ul>
 * <li>local：排程在這個程式裡依 cron 執行，「立即執行」也在這裡跑（本機開發、測試）</li>
 * <li>github：正式環境。Render 不呼叫 FinMind，只負責「什麼時候跑」：時間到了（或後台按「立即執行」）
 * 就建立一筆排隊中的紀錄，再透過 GitHub API 啟動 workflow，由 GitHub Actions 實際執行。
 * （不用 GitHub 自己的 schedule：它常延遲甚至漏跑；Render 有 UptimeRobot 保持喚醒，時間準）</li>
 * </ul>
 * 同一個工作同時間只會有一個在跑。
 */
@Service
public class JobService {

    public static final ZoneId ZONE = ZoneId.of("Asia/Taipei");
    /** 排程時間設為 "-" 代表只能手動執行 */
    public static final String MANUAL_ONLY = "-";
    private static final Logger log = LoggerFactory.getLogger(JobService.class);

    private final Map<String, JobDefinition> jobs = new LinkedHashMap<>();
    private final JobRepository repository;
    private final TaskScheduler scheduler;
    private final JobsProperties properties;
    private final GithubDispatcher dispatcher;
    private final Map<String, ScheduledFuture<?>> scheduled = new ConcurrentHashMap<>();
    private final Set<String> running = ConcurrentHashMap.newKeySet();
    private final ObjectProvider<FinmindUsageProbe> usageProbe;
    private final ObjectProvider<com.autotrade.push.Notifier> notifier;
    private final com.autotrade.config.DbActivity activity;
    /** GitHub Actions 執行單一工作的程式：不排定任何排程 */
    private volatile boolean runnerProcess;

    public JobService(List<JobDefinition> definitions, JobRepository repository, TaskScheduler jobTaskScheduler,
            JobsProperties properties, GithubDispatcher dispatcher, ObjectProvider<FinmindUsageProbe> usageProbe,
            ObjectProvider<com.autotrade.push.Notifier> notifier, com.autotrade.config.DbActivity activity) {
        this.activity = activity;
        definitions.stream().sorted(Comparator.comparing(JobDefinition::key)).forEach(d -> jobs.put(d.key(), d));
        this.repository = repository;
        this.scheduler = jobTaskScheduler;
        this.properties = properties;
        this.dispatcher = dispatcher;
        this.usageProbe = usageProbe;
        this.notifier = notifier;
    }

    /** 啟動時從 job_setting 讀出每個排程的啟用狀態與時間（直接改資料庫的話，要重新部署才會生效） */
    @EventListener(ApplicationReadyEvent.class)
    public void init() {
        jobs.values().forEach(job -> repository.ensureSetting(job.key(), job.defaultCron()));
        if (properties.github()) {
            repository.failStaleRuns();
            if (!runnerProcess) {
                jobs.keySet().forEach(this::reschedule);
            }
            return;
        }
        int interrupted = repository.failInterruptedRuns(properties.runner());
        if (interrupted > 0) {
            log.warn("Marked {} interrupted job runs as FAILED", interrupted);
        }
        jobs.keySet().forEach(this::reschedule);
    }

    /** GitHub Actions 執行單一工作的程式呼叫：這個程式不排定排程、不觸發 workflow */
    public void markRunnerProcess() {
        runnerProcess = true;
    }

    public List<JobView> list() {
        if (properties.github()) {
            repository.failStaleRuns();
        }
        return jobs.values().stream().map(this::view).toList();
    }

    public JobView get(String key) {
        return view(require(key));
    }

    public List<JobRunView> runs(String jobKey, int limit) {
        if (jobKey != null) {
            require(jobKey);
        }
        return repository.findRuns(jobKey, Math.min(Math.max(limit, 1), 200), this::nameOf);
    }

    public JobRunView run(long runId) {
        return repository.findRun(runId, this::nameOf)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到執行紀錄"));
    }

    /** 修改啟用狀態或排程時間，立即生效（github 模式下排程時間寫在 workflow，不能從這裡改） */
    public JobView update(String key, Boolean enabled, String cron, String updatedBy) {
        require(key);
        JobRepository.Setting current = repository.findSetting(key).orElseThrow();
        String newCron = cron == null ? current.cron() : cron.trim();
        if (!MANUAL_ONLY.equals(newCron) && !CronExpression.isValidExpression(newCron)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "排程時間格式不正確");
        }
        boolean newEnabled = enabled == null ? current.enabled() : enabled;
        repository.updateSetting(key, newEnabled, newCron, updatedBy);
        if (!runnerProcess) {
            reschedule(key);
        }
        return get(key);
    }

    /** 立即執行，馬上回傳執行紀錄 ID（local：背景執行；github：啟動 GitHub Actions） */
    public long runNow(String key, String triggeredBy) {
        JobDefinition job = require(key);
        if (properties.github()) {
            repository.failStaleRuns();
            if (repository.hasActiveRun(key)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "這個排程正在排隊或執行中");
            }
            try {
                return dispatch(key, "MANUAL", triggeredBy);
            } catch (IllegalStateException e) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "無法啟動 GitHub Actions，請看執行紀錄");
            }
        }
        if (!running.add(key)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "這個排程正在執行中");
        }
        long runId;
        try {
            runId = repository.startRun(key, "MANUAL", triggeredBy, properties.runner());
        } catch (RuntimeException e) {
            running.remove(key);
            throw e;
        }
        scheduler.schedule(() -> execute(job, runId, null), Instant.now());
        return runId;
    }

    /** 測試或內部使用：在目前執行緒同步執行 */
    public long runBlocking(String key, String triggeredBy) {
        JobDefinition job = require(key);
        if (!running.add(key)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "這個排程正在執行中");
        }
        long runId = repository.startRun(key, "MANUAL", triggeredBy, properties.runner());
        execute(job, runId, null);
        return runId;
    }

    /**
     * GitHub Actions 呼叫：執行一個工作後結束。
     *
     * @param runId 後台「立即執行」建立的排隊紀錄；定時排程為 null
     * @return true = 成功或略過；false = 失敗
     */
    public boolean runFromRunner(String key, Long runId) {
        JobDefinition job = require(key);
        runnerProcess = true;
        repository.failStaleRuns();
        long id;
        String previous = null;
        if (runId != null) {
            if (repository.claimRun(runId, key, properties.runner())) {
                id = runId;
            } else if (repository.isPrepared(runId, key, properties.runner())) {
                // AI 報告／對話：準備步驟已經認領，接續它的紀錄
                id = runId;
                previous = repository.message(runId);
            } else {
                log.warn("Run {} of {} is not queued any more; skip", runId, key);
                return true;
            }
        } else {
            JobRepository.Setting setting = repository.findSetting(key).orElse(null);
            if (setting != null && !setting.enabled()) {
                log.info("Job {} is disabled; skip", key);
                return true;
            }
            if (repository.hasActiveRun(key)) {
                log.info("Job {} is already queued or running; skip", key);
                return true;
            }
            id = repository.startRun(key, "SCHEDULED", null, properties.runner());
        }
        running.add(key);
        return execute(job, id, previous);
    }

    /**
     * AI 報告／對話的準備步驟（匯出資料包）呼叫：先認領排隊紀錄，Claude 撰寫的 5～30 分鐘裡後台顯示「執行中」，
     * 也不會因為排隊超過 30 分鐘被當成逾時。最後一步（{@link #runFromRunner}）接續這筆紀錄。
     *
     * @return false = 紀錄已不是排隊中（逾時、已被執行），不要繼續
     */
    public boolean prepareRun(String key, long runId, String note) {
        require(key);
        runnerProcess = true;
        repository.failStaleRuns();
        if (!repository.claimRun(runId, key, properties.runner())) {
            log.warn("Run {} of {} is not queued any more; skip", runId, key);
            return false;
        }
        noteRun(runId, note);
        return true;
    }

    /** 準備步驟的進度，加在執行紀錄後面 */
    public void noteRun(long runId, String note) {
        try {
            repository.appendMessage(runId, stamp(note));
        } catch (RuntimeException e) {
            log.warn("Cannot update job run message", e);
        }
    }

    /** 準備步驟失敗：紀錄標成失敗並推播（最後一步不會執行） */
    public void failPrepared(String key, long runId, String reason) {
        JobDefinition job = require(key);
        repository.appendMessage(runId, stamp("失敗：" + reason));
        repository.finishRun(runId, "FAILED", repository.message(runId));
        JobContext context = new JobContext(text -> {
        });
        context.log(reason);
        notify(job, runId, false, context);
    }

    private static String stamp(String text) {
        return java.time.LocalTime.now(ZONE).format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss")) + " "
                + text;
    }

    /** 建立排隊紀錄並啟動 GitHub Actions；失敗時紀錄標成失敗並丟出 IllegalStateException */
    private long dispatch(String key, String triggerType, String triggeredBy) {
        // GitHub Actions 約 1 分鐘後才開始；之後推播送信會看到「排程執行中」自己延長
        activity.wake(java.time.Duration.ofMinutes(10));
        long runId = repository.queueRun(key, triggerType, triggeredBy);
        try {
            dispatcher.dispatch(key, runId);
        } catch (RuntimeException e) {
            repository.finishRun(runId, "FAILED", "無法啟動 GitHub Actions：" + e.getMessage());
            throw new IllegalStateException(e.getMessage(), e);
        }
        return runId;
    }

    /** 測試用：模擬排程時間到了 */
    void triggerScheduled(String key) {
        runScheduled(require(key));
    }

    private void runScheduled(JobDefinition job) {
        if (properties.github()) {
            try {
                repository.failStaleRuns();
                if (repository.hasActiveRun(job.key())) {
                    log.info("Skip scheduled dispatch of {}: already queued or running", job.key());
                    return;
                }
                dispatch(job.key(), "SCHEDULED", null);
            } catch (RuntimeException e) {
                log.error("Scheduled dispatch of {} failed", job.key(), e);
            }
            return;
        }
        if (!running.add(job.key())) {
            log.info("Skip scheduled run of {}: already running", job.key());
            return;
        }
        long runId;
        try {
            runId = repository.startRun(job.key(), "SCHEDULED", null, properties.runner());
        } catch (RuntimeException e) {
            running.remove(job.key());
            log.error("Cannot start job {}", job.key(), e);
            return;
        }
        execute(job, runId, null);
    }

    /**
     * 執行中的紀錄最多每幾秒寫回資料庫一次（每一行都寫的話，GitHub Actions 到 Neon 每趟約 0.2 秒，
     * 幾百行就是好幾十秒；結束時 finishRun 會寫完整紀錄，不會漏）
     */
    static final long LOG_FLUSH_NANOS = java.util.concurrent.TimeUnit.SECONDS.toNanos(5);

    private boolean execute(JobDefinition job, long runId, String previous) {
        long[] lastFlush = { Long.MIN_VALUE };
        JobContext context = new JobContext(text -> {
            long now = System.nanoTime();
            if (lastFlush[0] == Long.MIN_VALUE || now - lastFlush[0] >= LOG_FLUSH_NANOS) {
                lastFlush[0] = now;
                safeUpdate(runId, text);
            }
        });
        context.restore(previous);
        try {
            context.log("開始執行：" + job.name() + "（" + properties.runner() + "）");
            FinmindUsageProbe probe = usageProbe.getIfAvailable();
            FinmindUsageProbe.Snapshot before = probe == null ? null : probe.snapshot();
            if (before != null) {
                context.log("FinMind 用量（開始）：" + before.describe());
            }
            try {
                job.run(context);
            } finally {
                if (before != null) {
                    FinmindUsageProbe.Snapshot after = probe.snapshot();
                    context.log("FinMind 用量（結束）：" + after.describe() + "；本次送出 "
                            + (after.sent() - before.sent()) + " 次請求"
                            + (after.used() != null && before.used() != null
                                    ? "，FinMind 計數增加 " + (after.used() - before.used()) : ""));
                }
            }
            context.log("完成");
            repository.finishRun(runId, "SUCCESS", context.text());
            notify(job, runId, true, context);
            return true;
        } catch (Exception e) {
            log.error("Job {} failed", job.key(), e);
            context.log("失敗：" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
            repository.finishRun(runId, "FAILED", context.text());
            notify(job, runId, false, context);
            return false;
        } finally {
            running.remove(job.key());
            if (runnerProcess) {
                writeRunnerSummary(context.text());
            }
        }
    }

    /** 推播：手動執行的結果、任何失敗（寫進 outbox，由 Render 送出） */
    private void notify(JobDefinition job, long runId, boolean success, JobContext context) {
        com.autotrade.push.Notifier n = notifier.getIfAvailable();
        if (n == null) {
            return;
        }
        try {
            String text = context.text();
            String[] lines = text == null ? new String[0] : text.strip().split("\n");
            String last = "";
            for (int i = lines.length - 1; i >= 0; i--) {
                String l = lines[i].replaceFirst("^\\d{2}:\\d{2}:\\d{2} ", "");
                if (!l.equals("完成") && !l.startsWith("FinMind 用量")) {
                    last = l;
                    break;
                }
            }
            n.jobFinished(job.name(), repository.isManual(runId), success, last);
        } catch (RuntimeException e) {
            log.warn("Cannot notify job result", e);
        }
    }

    /** GitHub Actions 讀這個檔案，把執行紀錄貼到 Actions 頁面（Job summary 與 annotation） */
    private static void writeRunnerSummary(String text) {
        try {
            java.nio.file.Files.writeString(java.nio.file.Path.of("run-summary.txt"), text == null ? "" : text);
        } catch (java.io.IOException | RuntimeException e) {
            log.warn("Cannot write run-summary.txt", e);
        }
    }

    private void safeUpdate(long runId, String text) {
        try {
            repository.updateMessage(runId, text);
        } catch (RuntimeException e) {
            log.warn("Cannot update job run message", e);
        }
    }

    private synchronized void reschedule(String key) {
        ScheduledFuture<?> old = scheduled.remove(key);
        if (old != null) {
            old.cancel(false);
        }
        JobRepository.Setting setting = repository.findSetting(key).orElse(null);
        if (setting == null || !setting.enabled() || MANUAL_ONLY.equals(setting.cron())) {
            return;
        }
        JobDefinition job = jobs.get(key);
        scheduled.put(key, scheduler.schedule(() -> runScheduled(job), new CronTrigger(setting.cron(), ZONE)));
    }

    private JobView view(JobDefinition job) {
        JobRepository.Setting setting = repository.findSetting(job.key())
                .orElse(new JobRepository.Setting(job.key(), true, job.defaultCron()));
        String cron = setting.cron();
        Instant next = null;
        if (setting.enabled() && !MANUAL_ONLY.equals(cron) && CronExpression.isValidExpression(cron)) {
            var nextTime = CronExpression.parse(cron).next(java.time.ZonedDateTime.now(ZONE));
            next = nextTime == null ? null : nextTime.toInstant();
        }
        boolean isRunning = properties.github() ? repository.hasActiveRun(job.key()) : running.contains(job.key());
        return new JobView(job.key(), job.name(), job.description(), cron, job.defaultCron(), setting.enabled(),
                isRunning, next, repository.findLastRun(job.key(), this::nameOf).orElse(null), true);
    }

    private JobDefinition require(String key) {
        JobDefinition job = jobs.get(key);
        if (job == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到這個排程");
        }
        return job;
    }

    private String nameOf(String key) {
        JobDefinition job = jobs.get(key);
        return job == null ? key : job.name();
    }
}
