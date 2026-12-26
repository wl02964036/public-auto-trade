package com.autotrade.analyst;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;

import org.springframework.boot.json.JsonParserFactory;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import com.autotrade.job.JobContext;
import com.autotrade.job.JobDefinition;

/**
 * 多空辯論的最後一步（collect.yml：匯出辯論資料 → Claude 主持辯論 → 這裡驗證後存檔並替辯論帳戶掛單）。
 * 跟盤後報告分開：辯論失敗不影響正常報告，也可以單獨重跑。
 */
@Component
public class DebateJob implements JobDefinition {

    public static final String KEY = "ai-debate";

    private final DebateService debates;
    private final ReportDayCheck dayCheck;
    private final Environment env;

    public DebateJob(DebateService debates, ReportDayCheck dayCheck, Environment env) {
        this.debates = debates;
        this.dayCheck = dayCheck;
        this.env = env;
    }

    @Override
    public String key() {
        return KEY;
    }

    @Override
    public String name() {
        return "AI 多空辯論";
    }

    @Override
    public String description() {
        return "唱多、唱空兩個 AI 各自提理由再互相反駁，由主持人裁決，替獨立的辯論帳戶（模擬資金）掛單；"
                + "跟原本的 AI 帳戶比，結果不給原本的 AI 看";
    }

    @Override
    public String defaultCron() {
        return "0 20 22 * * MON-FRI";
    }

    @Override
    public void run(JobContext ctx) {
        String file = env.getProperty("app.analyst.file");
        if (file == null || file.isBlank()) {
            throw new IllegalStateException("沒有辯論結果檔（只能由 GitHub Actions 執行）");
        }
        Path path = Path.of(file);
        if (!Files.exists(path)) {
            Optional<String> skip = dayCheck.skipReason("POSTMARKET");
            if (skip.isPresent()) {
                ctx.log(skip.get());
                return;
            }
            throw new IllegalStateException("AI 沒有產生辯論結果，請看 log 的 Claude 段落");
        }
        Map<String, Object> report;
        try {
            report = JsonParserFactory.getJsonParser().parseMap(Files.readString(path));
        } catch (java.io.IOException | RuntimeException e) {
            throw new IllegalStateException("辯論結果不是合法的 JSON：" + e.getClass().getSimpleName());
        }
        DebateService.Stored r = debates.store(report);
        ctx.log("辯論 #" + r.id() + "：" + r.items() + " 檔，辯論帳戶掛單 " + r.orders() + " 筆（下一個交易日有效）");
        r.problems().forEach(p -> ctx.log("拿掉：" + p));
        if (!r.published()) {
            throw new IllegalStateException("辯論結果驗證不過，整份不採用");
        }
    }
}
