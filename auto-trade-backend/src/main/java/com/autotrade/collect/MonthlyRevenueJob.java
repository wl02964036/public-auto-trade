package com.autotrade.collect;

import java.time.LocalDate;

import org.springframework.stereotype.Component;

import com.autotrade.job.JobContext;
import com.autotrade.job.JobDefinition;
import com.autotrade.watch.WatchlistRepository;

/** 月營收：每天查最近 4 個月，公司一公布就會收進來（只新增不覆蓋） */
@Component
public class MonthlyRevenueJob implements JobDefinition {

    private final MarketCollector collector;
    private final WatchlistRepository watchlist;

    public MonthlyRevenueJob(MarketCollector collector, WatchlistRepository watchlist) {
        this.collector = collector;
        this.watchlist = watchlist;
    }

    @Override
    public String key() {
        return "monthly-revenue";
    }

    @Override
    public String name() {
        return "月營收";
    }

    @Override
    public String description() {
        return "追蹤清單每檔最近 4 個月的月營收（每月 10 日前後陸續公布）";
    }

    @Override
    public String defaultCron() {
        return "0 10 22 * * *";
    }

    @Override
    public void run(JobContext ctx) {
        LocalDate end = Clock.today();
        run(ctx, end.minusMonths(4), end);
    }

    void run(JobContext ctx, LocalDate start, LocalDate end) {
        CollectRun run = new CollectRun(ctx);
        for (String id : watchlist.allStockIds()) {
            run.step(id + " 月營收", () -> collector.revenue(id, start, end, ctx));
        }
        run.finish();
    }
}
