package com.autotrade.collect;

import java.time.LocalDate;

import org.springframework.stereotype.Component;

import com.autotrade.job.JobContext;
import com.autotrade.job.JobDefinition;
import com.autotrade.watch.WatchlistRepository;

/**
 * 每日盤後行情：指數、大盤法人與融資融券、追蹤清單每檔的日 K、法人、融資融券、本益比、外資持股、借券賣出餘額。
 *
 * 追補式設計：每次都查「最近 14 天」，只新增不存在的資料。
 * 漏跑幾天、或某天 FinMind 還沒更新，下一次執行就會自動補齊，重複執行也安全。
 * FinMind 更新時間：法人 20:00、融資融券 21:00，所以排在 21:40。
 */
@Component
public class DailyMarketJob implements JobDefinition {

    static final int LOOKBACK_DAYS = 14;

    private final MarketCollector collector;
    private final WatchlistRepository watchlist;

    public DailyMarketJob(MarketCollector collector, WatchlistRepository watchlist) {
        this.collector = collector;
        this.watchlist = watchlist;
    }

    @Override
    public String key() {
        return "daily-market";
    }

    @Override
    public String name() {
        return "每日盤後行情";
    }

    @Override
    public String description() {
        return "指數、大盤三大法人與融資融券，以及追蹤清單每檔的日 K、法人、融資融券、本益比、外資持股、借券賣出餘額（自動補齊最近 14 天）";
    }

    @Override
    public String defaultCron() {
        return "0 40 21 * * MON-FRI";
    }

    @Override
    public void run(JobContext ctx) {
        LocalDate end = Clock.today();
        run(ctx, end.minusDays(LOOKBACK_DAYS), end, end.minusDays(LOOKBACK_DAYS));
    }

    /**
     * @param valuationStart 本益比的起始日（回補時可以抓更久）
     */
    void run(JobContext ctx, LocalDate start, LocalDate end, LocalDate valuationStart) {
        CollectRun run = new CollectRun(ctx);
        ctx.log("區間 " + start + " ~ " + end);
        run.step("加權指數", () -> collector.indexPrice("TAIEX", start, end, ctx));
        run.step("櫃買指數", () -> collector.indexPrice("TPEx", start, end, ctx));
        run.step("大盤三大法人", () -> collector.marketInstitutional(start, end, ctx));
        run.step("大盤融資融券", () -> collector.marketMargin(start, end, ctx));
        for (String id : watchlist.allStockIds()) {
            run.step(id + " 日K", () -> collector.stockPrice(id, start, end, ctx));
            run.step(id + " 法人", () -> collector.stockInstitutional(id, start, end, ctx));
            run.step(id + " 融資融券", () -> collector.stockMargin(id, start, end, ctx));
            run.step(id + " 本益比", () -> collector.valuation(id, valuationStart, end, ctx));
            run.step(id + " 外資持股", () -> collector.shareholding(id, start, end, ctx));
            run.step(id + " 借券賣出餘額", () -> collector.shortBalance(id, start, end, ctx));
        }
        run.finish();
    }
}
