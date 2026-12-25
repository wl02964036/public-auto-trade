package com.autotrade.collect;

import java.time.LocalDate;

import org.springframework.stereotype.Component;

import com.autotrade.job.JobContext;
import com.autotrade.job.JobDefinition;
import com.autotrade.watch.WatchlistRepository;

/**
 * 盤後股價（提早版）：FinMind 的日 K 約 17:30 更新，比法人（約 20:00）與融資融券（約 21:00）早，
 * 所以 17:50 先收指數與追蹤清單的日 K，畫面不用等到晚上。其餘資料仍由 21:40 的「每日盤後行情」收集。
 * 同樣查最近 14 天、只新增不覆蓋，重複執行安全。
 */
@Component
public class DailyPriceJob implements JobDefinition {

    private final MarketCollector collector;
    private final WatchlistRepository watchlist;

    public DailyPriceJob(MarketCollector collector, WatchlistRepository watchlist) {
        this.collector = collector;
        this.watchlist = watchlist;
    }

    @Override
    public String key() {
        return "daily-price";
    }

    @Override
    public String name() {
        return "盤後股價";
    }

    @Override
    public String description() {
        return "加權／櫃買指數與追蹤清單每檔的日 K（FinMind 約 17:30 更新，先收股價，法人與融資融券等 21:40）";
    }

    @Override
    public String defaultCron() {
        return "0 50 17 * * MON-FRI";
    }

    @Override
    public void run(JobContext ctx) {
        LocalDate end = Clock.today();
        LocalDate start = end.minusDays(DailyMarketJob.LOOKBACK_DAYS);
        CollectRun run = new CollectRun(ctx);
        ctx.log("區間 " + start + " ~ " + end);
        run.step("加權指數", () -> collector.indexPrice("TAIEX", start, end, ctx));
        run.step("櫃買指數", () -> collector.indexPrice("TPEx", start, end, ctx));
        for (String id : watchlist.allStockIds()) {
            run.step(id + " 日K", () -> collector.stockPrice(id, start, end, ctx));
        }
        run.finish();
    }
}
