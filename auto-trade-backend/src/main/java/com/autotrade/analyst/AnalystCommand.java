package com.autotrade.analyst;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.ExitCodeGenerator;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import com.autotrade.job.JobRepository;

/**
 * GitHub Actions 產生 AI 報告的第一步（APP_ANALYST_COMMAND=export-pack）：把管理員的資料包寫成 JSON 檔給 Claude 讀。
 * 每日盤後行情、選股候選資料還在跑就先等（最多 {@link #WAIT}），避免拿到收一半的資料。
 */
@Component
@ConditionalOnProperty(prefix = "app.analyst", name = "command")
@Order(Integer.MAX_VALUE)
public class AnalystCommand implements ApplicationRunner, ExitCodeGenerator {

    private static final Logger log = LoggerFactory.getLogger(AnalystCommand.class);
    static final Duration WAIT = Duration.ofMinutes(25);
    static final String[] WAIT_FOR = { "daily-market", "candidate-data" };

    private final DataPackService packs;
    private final AnalystRepository repository;
    private final JobRepository jobs;
    private final com.autotrade.job.JobService jobService;
    private final org.springframework.core.env.Environment env;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    private final SimService sims;
    private final ScorecardService scorecard;
    private int exitCode;

    public AnalystCommand(DataPackService packs, AnalystRepository repository, JobRepository jobs,
            com.autotrade.job.JobService jobService, org.springframework.core.env.Environment env,
            org.springframework.jdbc.core.JdbcTemplate jdbc, SimService sims, ScorecardService scorecard) {
        this.sims = sims;
        this.scorecard = scorecard;
        this.jdbc = jdbc;
        this.packs = packs;
        this.repository = repository;
        this.jobs = jobs;
        this.jobService = jobService;
        this.env = env;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        // 這個程式只匯出資料包：不排定排程、不觸發 workflow
        jobService.markRunnerProcess();
        String command = env.getProperty("app.analyst.command");
        String file = env.getProperty("app.analyst.file");
        if (!"export-pack".equals(command) || file == null || file.isBlank()) {
            log.error("Unknown analyst command {} or missing app.analyst.file", command);
            exitCode = 2;
            return;
        }
        // 後台建立的排隊紀錄（app.analyst.job / app.analyst.run-id）：現在就認領，Claude 撰寫期間顯示「執行中」
        String job = env.getProperty("app.analyst.job");
        String runIdText = env.getProperty("app.analyst.run-id");
        Long runId = null;
        if (job != null && !job.isBlank() && runIdText != null && !runIdText.isBlank()) {
            try {
                runId = Long.valueOf(runIdText.trim());
            } catch (NumberFormatException e) {
                log.error("Bad run id {}", runIdText);
                exitCode = 2;
                return;
            }
            if (!jobService.prepareRun(job, runId, "開始準備資料包")) {
                // 已逾時或已被執行：不要再叫 Claude 寫
                exitCode = 3;
                return;
            }
        }
        try {
            export(file, runId);
        } catch (Exception e) {
            log.error("Export failed", e);
            if (runId != null) {
                jobService.failPrepared(job, runId,
                        "匯出資料包失敗：" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
            }
            exitCode = 1;
        }
    }

    private DebateService debates;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setDebates(DebateService debates) {
        this.debates = debates;
    }

    private ReportDayCheck dayCheck;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setDayCheck(ReportDayCheck dayCheck) {
        this.dayCheck = dayCheck;
    }

    /** 休市日不寫盤前／盤後報告：留下 skip.txt（collect.yml 看到就不叫 Claude），存檔那一步也會照同樣規則跳過 */
    private boolean skipToday(Path out, Long runId) throws java.io.IOException {
        String job = env.getProperty("app.analyst.job");
        String kind = "ai-report-postmarket".equals(job) || DebateJob.KEY.equals(job) ? "POSTMARKET" : "ai-report-premarket".equals(job) ? "PREMARKET" : null;
        if (kind == null || dayCheck == null || dryRun()) {
            return false;
        }
        java.util.Optional<String> reason = dayCheck.skipReason(kind);
        if (reason.isEmpty()) {
            return false;
        }
        Files.writeString(out.resolveSibling("skip.txt"), reason.get() + "\n");
        log.info("Skip: {}", reason.get());
        if (runId != null) {
            jobService.noteRun(runId, reason.get());
        }
        return true;
    }

    private void export(String file, Long runId) throws Exception {
        if (com.autotrade.events.MarketNoteService.JOB_KEY.equals(env.getProperty("app.analyst.job"))) {
            exportEvent(Path.of(file), runId);
            return;
        }
        // AI 對話不用等（app.analyst.wait=false），報告要等資料收齊
        boolean wait = !"false".equalsIgnoreCase(env.getProperty("app.analyst.wait"));
        long deadline = System.currentTimeMillis() + (wait ? WAIT.toMillis() : 0);
        for (String key : WAIT_FOR) {
            boolean noted = false;
            while (jobs.hasActiveRun(key) && System.currentTimeMillis() < deadline) {
                if (!noted && runId != null) {
                    jobService.noteRun(runId, "等「" + key + "」跑完（最多 " + WAIT.toMinutes() + " 分鐘）");
                    noted = true;
                }
                log.info("Waiting for {} to finish", key);
                Thread.sleep(30_000);
            }
        }
        Long admin = repository.adminUserId();
        if (admin == null) {
            throw new IllegalStateException("找不到管理員帳號");
        }
        // AI 帳戶先結算（今天的掛單成交了沒、除權息），資料包才是最新的帳戶狀態
        try {
            for (String line : sims.settle(admin)) {
                log.info(line);
                if (runId != null) {
                    jobService.noteRun(runId, line);
                }
            }
        } catch (RuntimeException e) {
            log.warn("Sim settlement failed", e);
            if (runId != null) {
                jobService.noteRun(runId, "AI 帳戶結算失敗：" + e.getMessage());
            }
        }
        Path out = Path.of(file);
        if (out.getParent() != null) {
            Files.createDirectories(out.getParent());
        }
        if (skipToday(out, runId)) {
            return;
        }
        boolean weekly = WEEKLY_JOB.equals(env.getProperty("app.analyst.job"));
        // 候選另存一檔，主檔比較好讀（週報不需要候選股）
        java.util.Map<String, Object> pack = new java.util.LinkedHashMap<>(packs.build(admin, !weekly));
        if (DebateJob.KEY.equals(env.getProperty("app.analyst.job"))) {
            // 多空辯論：只給篩過的檔案，不寫出原本 AI 的判斷、帳戶與成績
            for (String line : dryRun() ? debates.prepareDry(out.toAbsolutePath().getParent(), admin, pack)
                    : debates.prepare(out.toAbsolutePath().getParent(), admin, pack)) {
                log.info(line);
                if (runId != null) {
                    jobService.noteRun(runId, line);
                }
            }
            java.util.Set<String> sites = new java.util.TreeSet<>();
            collectHosts(pack, sites);
            Files.writeString(out.resolveSibling("fetch-domains.txt"), String.join("\n", sites) + "\n");
            if (runId != null) {
                jobService.noteRun(runId, "辯論資料已匯出，交給 Claude 主持（約 10～30 分鐘）");
            }
            return;
        }
        Object candidates = pack.remove("candidates");
        Files.writeString(out, ReportService.prettyJson(pack));
        Path cand = out.resolveSibling("candidates.json");
        Files.writeString(cand, ReportService.prettyJson(candidates == null ? java.util.List.of() : candidates));
        log.info("Pack written to {} ({} bytes), candidates {} bytes", out, Files.size(out), Files.size(cand));
        // AI 只能打開這些網域（資料包新聞連結實際出現的網域）；固定名單在 analyst/news-domains.txt
        java.util.Set<String> hosts = new java.util.TreeSet<>();
        collectHosts(pack, hosts);
        collectHosts(candidates, hosts);
        Files.writeString(out.resolveSibling("fetch-domains.txt"), String.join("\n", hosts) + "\n");
        // AI 對話：待回答的問題與最近的對話
        java.util.Map<String, Object> chat = new java.util.LinkedHashMap<>();
        chat.put("pending", jdbc.queryForList(
                "SELECT id, question FROM ai_question WHERE status = 'QUEUED' ORDER BY id LIMIT 3"));
        List<java.util.Map<String, Object>> history = jdbc.queryForList("""
                SELECT question, left(answer, 1500) AS answer, to_char(created_at AT TIME ZONE 'Asia/Taipei',
                    'YYYY-MM-DD HH24:MI') AS time
                FROM ai_question WHERE status = 'DONE' ORDER BY id DESC LIMIT 6
                """);
        java.util.Collections.reverse(history);
        chat.put("history", history);
        Files.writeString(out.resolveSibling("chat.json"), ReportService.prettyJson(chat));
        if (weekly) {
            Files.writeString(out.resolveSibling("weekly.json"), ReportService.prettyJson(weekly(admin)));
        }
        if (runId != null) {
            jobService.noteRun(runId, "資料包已匯出，交給 Claude 撰寫（約 5～30 分鐘）");
        }
    }

    /** 多空辯論試跑：休市日也跑、資料庫的變動全部還原，結果只看不存 */
    private boolean dryRun() {
        return DebateJob.KEY.equals(env.getProperty("app.analyst.job"))
                && "true".equalsIgnoreCase(env.getProperty("app.analyst.dry-run"));
    }

    static final String WEEKLY_JOB = "ai-report-weekly";

    /** AI 查市場大事：只匯出待查的事與最近已記的大事（不用資料包、不結算 AI 帳戶） */
    private void exportEvent(Path out, Long runId) throws java.io.IOException {
        if (out.getParent() != null) {
            Files.createDirectories(out.getParent());
        }
        java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("today", java.time.LocalDate.now(java.time.ZoneId.of("Asia/Taipei")).toString());
        m.put("pending", jdbc.queryForList("""
                SELECT id, query, to_char(created_at AT TIME ZONE 'Asia/Taipei', 'YYYY-MM-DD HH24:MI') AS "askedAt"
                FROM market_note WHERE status = 'RESEARCHING' ORDER BY id LIMIT 3
                """));
        m.put("recent", jdbc.queryForList("""
                SELECT to_char(event_date, 'YYYY-MM-DD') AS date, title FROM market_note
                WHERE status IN ('ACTIVE', 'PENDING') AND event_date >= current_date - 90 ORDER BY event_date DESC LIMIT 20
                """));
        Files.writeString(out.resolveSibling("event.json"), ReportService.prettyJson(m));
        if (runId != null) {
            jobService.noteRun(runId, "待查的市場大事已匯出，交給 Claude 上網查");
        }
    }

    /**
     * 週報的材料：成績單、這週的報告（總結、反省、AI 帳戶策略）、這週定出輸贏的判斷、AI 帳戶這週的成交、上一份週報。
     */
    java.util.Map<String, Object> weekly(long admin) {
        java.util.Map<String, Object> w = new java.util.LinkedHashMap<>();
        w.put("scorecard", scorecard.scorecard(admin));
        w.put("reports", jdbc.queryForList("""
                SELECT id, kind, to_char(data_date, 'YYYY-MM-DD') AS "dataDate", content ->> 'headline' AS headline,
                       left(content ->> 'reflection', 1500) AS reflection, left(content ->> 'simPlan', 600) AS "simPlan",
                       left(content -> 'allocation' ->> 'summary', 1200) AS allocation
                FROM ai_report WHERE status = 'PUBLISHED' AND kind <> 'WEEKLY' AND data_date >= current_date - 7
                ORDER BY data_date, id
                """));
        w.put("decidedThisWeek", jdbc.queryForList("""
                SELECT c.stock_id AS "stockId", i.stock_name AS name, c.action, c.pick, to_char(c.data_date, 'YYYY-MM-DD') AS "dataDate",
                       c.confidence, c.horizon_days AS "horizonDays", c.entry_price AS "entryPrice",
                       c.target_price AS "targetPrice", c.stop_price AS "stopPrice", c.outcome, c.trade_ret AS "tradeRet",
                       c.ret_5d AS "ret5d", c.ret_20d AS "ret20d", left(c.rationale, 300) AS rationale
                FROM """ + AnalystRepository.DECISIONS + """
                LEFT JOIN stock_info i ON i.stock_id = c.stock_id
                WHERE c.outcome NOT IN ('PENDING', 'NA') AND c.evaluated_through >= current_date - 7
                ORDER BY c.data_date, c.id
                """));
        w.put("simOrdersThisWeek", jdbc.queryForList("""
                SELECT o.stock_id AS "stockId", o.side, o.order_type AS type, o.price, o.shares, o.status,
                       to_char(o.trade_date, 'YYYY-MM-DD') AS "tradeDate", o.fill_price AS "fillPrice", o.note,
                       left(o.reason, 200) AS reason
                FROM sim_order o JOIN app_user u ON u.id = o.user_id
                WHERE u.ai_owner_id = ? AND o.base_date >= current_date - 9
                ORDER BY o.base_date, o.id
                """, admin));
        w.put("previousWeekly", jdbc.queryForList("""
                SELECT to_char(data_date, 'YYYY-MM-DD') AS "dataDate", content -> 'weekly' AS weekly
                FROM ai_report WHERE status = 'PUBLISHED' AND kind = 'WEEKLY' ORDER BY data_date DESC LIMIT 1
                """).stream().map(r -> {
            java.util.Map<String, Object> m = new java.util.LinkedHashMap<>(r);
            Object v = m.get("weekly");
            m.put("weekly", v == null ? null : org.springframework.boot.json.JsonParserFactory.getJsonParser()
                    .parseMap(v.toString()));
            return m;
        }).findFirst().orElse(null));
        return w;
    }

    private static final java.util.regex.Pattern HOST = java.util.regex.Pattern.compile("[a-z0-9.-]{1,100}");

    /** 資料包裡新聞連結（link／url 欄位）的網域，只收 https */
    static void collectHosts(Object o, java.util.Set<String> hosts) {
        if (o instanceof java.util.Map<?, ?> m) {
            for (var e : m.entrySet()) {
                if (("link".equals(e.getKey()) || "url".equals(e.getKey())) && e.getValue() instanceof String s
                        && s.startsWith("https://")) {
                    try {
                        String host = java.net.URI.create(s).getHost();
                        if (host != null && HOST.matcher(host.toLowerCase()).matches() && hosts.size() < 200) {
                            hosts.add(host.toLowerCase());
                        }
                    } catch (IllegalArgumentException ignored) {
                        // 不合法的網址就不放
                    }
                } else {
                    collectHosts(e.getValue(), hosts);
                }
            }
        } else if (o instanceof java.util.List<?> l) {
            l.forEach(x -> collectHosts(x, hosts));
        }
    }

    @Override
    public int getExitCode() {
        return exitCode;
    }
}
