package com.autotrade.analyst;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.springframework.boot.json.JsonParserFactory;

import com.autotrade.job.JobContext;
import com.autotrade.job.JobDefinition;

/**
 * AI 報告（盤後／盤前）。在 GitHub Actions 上：collect.yml 先匯出資料包、讓 Claude 寫報告，
 * 這個工作是最後一步：讀報告檔（app.analyst.file），經過程式驗證後存進資料庫。
 */
public abstract class AiReportJob implements JobDefinition {

    private final ReportService reports;
    private final org.springframework.core.env.Environment env;

    protected AiReportJob(ReportService reports, org.springframework.core.env.Environment env) {
        this.reports = reports;
        this.env = env;
    }

    private ReportDayCheck dayCheck;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setDayCheck(ReportDayCheck dayCheck) {
        this.dayCheck = dayCheck;
    }

    protected abstract String kind();

    @Override
    public void run(JobContext ctx) {
        String file = env.getProperty("app.analyst.file");
        if (file == null || file.isBlank()) {
            throw new IllegalStateException("沒有報告檔（只能由 GitHub Actions 執行：匯出資料包 → Claude 寫報告 → 存檔）");
        }
        Path path = Path.of(file);
        // 休市日：匯出資料包那一步已經決定不寫（沒叫 Claude），這裡照同樣規則結束，不算失敗
        if (!Files.exists(path) && dayCheck != null) {
            java.util.Optional<String> skip = dayCheck.skipReason(kind());
            if (skip.isPresent()) {
                ctx.log(skip.get());
                return;
            }
        }
        if (!Files.exists(path)) {
            throw new IllegalStateException("AI 沒有產生報告檔，請看 GitHub Actions 的 Claude 步驟");
        }
        Map<String, Object> report;
        try {
            report = JsonParserFactory.getJsonParser().parseMap(Files.readString(path));
        } catch (java.io.IOException | RuntimeException e) {
            throw new IllegalStateException("報告不是合法的 JSON：" + e.getClass().getSimpleName());
        }
        if (!kind().equals(report.get("kind"))) {
            throw new IllegalStateException("報告種類 " + report.get("kind") + " 跟排程 " + kind() + " 不同");
        }
        ReportService.Stored r = reports.store(report);
        ctx.log("報告 #" + r.id() + "：" + r.status() + "，收下 " + r.calls() + " 筆判斷");
        if (r.simOrders() >= 0) {
            ctx.log("AI 帳戶掛單 " + r.simOrders() + " 筆（下一個交易日有效）");
        }
        for (String p : r.problems()) {
            ctx.log("拿掉：" + p);
        }
        if (r.status().equals("REJECTED")) {
            throw new IllegalStateException("報告驗證不過，整份不採用");
        }
    }

    @org.springframework.stereotype.Component
    public static class PostMarket extends AiReportJob {
        public PostMarket(ReportService reports, org.springframework.core.env.Environment env) {
            super(reports, env);
        }

        @Override
        protected String kind() {
            return "POSTMARKET";
        }

        @Override
        public String key() {
            return "ai-report-postmarket";
        }

        @Override
        public String name() {
            return "AI 盤後報告";
        }

        @Override
        public String description() {
            return "Claude 讀資料包寫盤後復盤、個股判斷、每日選股與持股分配；程式驗證價格、預算與資料齊全度後才存";
        }

        @Override
        public String defaultCron() {
            return "0 0 22 * * MON-FRI";
        }
    }

    @org.springframework.stereotype.Component
    public static class PreMarket extends AiReportJob {
        public PreMarket(ReportService reports, org.springframework.core.env.Environment env) {
            super(reports, env);
        }

        @Override
        protected String kind() {
            return "PREMARKET";
        }

        @Override
        public String key() {
            return "ai-report-premarket";
        }

        @Override
        public String name() {
            return "AI 盤前報告";
        }

        @Override
        public String description() {
            return "Claude 讀資料包（含隔夜美股、美債）寫開盤前提醒與判斷調整；程式驗證後才存";
        }

        @Override
        public String defaultCron() {
            return "0 40 7 * * MON-FRI";
        }
    }

    /** 每週反省（週六）：看這週的判斷成績與 AI 帳戶，寫做對做錯與下週調整；沒有判斷與掛單 */
    @org.springframework.stereotype.Component
    public static class Weekly extends AiReportJob {
        public Weekly(ReportService reports, org.springframework.core.env.Environment env) {
            super(reports, env);
        }

        @Override
        protected String kind() {
            return ReportService.WEEKLY;
        }

        @Override
        public String key() {
            return "ai-report-weekly";
        }

        @Override
        public String name() {
            return "AI 每週反省";
        }

        @Override
        public String description() {
            return "Claude 讀這週的報告、判斷成績與 AI 帳戶，寫做對做錯、成績解讀與下週調整（筆記規則照常要核准）";
        }

        @Override
        public String defaultCron() {
            return "0 0 10 * * SAT";
        }
    }
}
