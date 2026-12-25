package com.autotrade.collect;

import java.time.LocalDate;

import org.springframework.stereotype.Component;

import com.autotrade.job.JobContext;
import com.autotrade.job.JobDefinition;
import com.autotrade.watch.WatchlistRepository;

/** 個股新聞標題：追蹤清單每檔「今天＋昨天」，只存標題與原文連結 */
@Component
public class StockNewsJob implements JobDefinition {

    private final MarketCollector collector;
    private final WatchlistRepository watchlist;

    public StockNewsJob(MarketCollector collector, WatchlistRepository watchlist) {
        this.collector = collector;
        this.watchlist = watchlist;
    }

    @Override
    public String key() {
        return "stock-news";
    }

    @Override
    public String name() {
        return "個股新聞";
    }

    @Override
    public String description() {
        return "追蹤清單每檔今天與昨天的新聞標題與連結（FinMind TaiwanStockNews）";
    }

    @Override
    public String defaultCron() {
        return "0 30 7,13,22 * * *";
    }

    @Override
    public void run(JobContext ctx) {
        LocalDate today = Clock.today();
        CollectRun run = new CollectRun(ctx);
        for (String id : watchlist.allStockIds()) {
            run.step(id + " 新聞（昨天）", () -> collector.news(id, today.minusDays(1), ctx));
            run.step(id + " 新聞（今天）", () -> collector.news(id, today, ctx));
        }
        run.finish();
    }
}
