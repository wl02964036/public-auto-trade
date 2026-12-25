package com.autotrade.events;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.boot.json.JsonParserFactory;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import com.autotrade.job.JobContext;
import com.autotrade.job.JobDefinition;

/**
 * AI 查市場大事（只能由行事曆頁觸發）。GitHub Actions 上：匯出待查的事（analyst-in/event.json）→ Claude 上網查 →
 * 這個工作讀結果檔存成「待確認」，管理員確認後才會進資料包。
 */
@Component
public class AiEventJob implements JobDefinition {

    private final MarketNoteRepository notes;
    private final Environment env;

    public AiEventJob(MarketNoteRepository notes, Environment env) {
        this.notes = notes;
        this.env = env;
    }

    @Override
    public String key() {
        return MarketNoteService.JOB_KEY;
    }

    @Override
    public String name() {
        return "AI 查市場大事";
    }

    @Override
    public String description() {
        return "管理員在行事曆打一句話（例如「國安基金進場」），Claude 上網查日期與細項，存成待確認（由行事曆頁觸發，不定時執行）";
    }

    @Override
    public String defaultCron() {
        return "-";
    }

    @Override
    public void run(JobContext ctx) {
        String file = env.getProperty("app.analyst.file");
        Map<String, Object> out = null;
        try {
            if (file != null && Files.exists(Path.of(file))) {
                out = JsonParserFactory.getJsonParser().parseMap(Files.readString(Path.of(file)));
            }
        } catch (java.io.IOException | RuntimeException e) {
            ctx.log("結果檔不是合法的 JSON：" + e.getClass().getSimpleName());
        }
        List<String> log = new ArrayList<>();
        int[] r = notes.saveResearch(out, log);
        log.forEach(ctx::log);
        if (r[0] + r[1] > 0 && out == null) {
            throw new IllegalStateException("AI 沒有產生結果檔，請看 GitHub Actions 的 Claude 步驟");
        }
    }
}
