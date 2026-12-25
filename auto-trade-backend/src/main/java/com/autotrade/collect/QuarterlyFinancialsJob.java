package com.autotrade.collect;

import java.time.LocalDate;

import org.springframework.stereotype.Component;

import com.autotrade.analyst.PriceMath;
import com.autotrade.job.JobContext;
import com.autotrade.job.JobDefinition;
import com.autotrade.watch.WatchlistRepository;

/**
 * 季報：追蹤清單每檔（ETF 除外）的綜合損益表。已經有最近一個結束的季度就不查（不花額度），
 * 所以平常每天只會在財報季（季底後到申報期限）送出請求。
 */
@Component
public class QuarterlyFinancialsJob implements JobDefinition {

    /** 第一次抓 9 季（算得出近 5 季與去年同季比） */
    static final int HISTORY_MONTHS = 27;

    private final MarketCollector collector;
    private final MarketDataRepository repository;
    private final WatchlistRepository watchlist;

    public QuarterlyFinancialsJob(MarketCollector collector, MarketDataRepository repository,
            WatchlistRepository watchlist) {
        this.collector = collector;
        this.repository = repository;
        this.watchlist = watchlist;
    }

    @Override
    public String key() {
        return "quarterly-financials";
    }

    @Override
    public String name() {
        return "季報";
    }

    @Override
    public String description() {
        return "追蹤清單每檔（ETF 除外）的季報損益表：營收、毛利、營業利益、稅後淨利、EPS；"
                + "已有最近一季的股票不查";
    }

    @Override
    public String defaultCron() {
        return "0 40 6 * * *";
    }

    @Override
    public void run(JobContext ctx) {
        LocalDate today = Clock.today();
        LocalDate want = Quarters.lastEnded(today);
        LocalDate start = today.minusMonths(HISTORY_MONTHS).withDayOfMonth(1);
        CollectRun run = new CollectRun(ctx);
        int skipped = 0;
        for (String id : watchlist.allStockIds()) {
            if (PriceMath.isEtf(id)) {
                continue;
            }
            LocalDate latest = repository.latestFinancialPeriod(id);
            if (latest != null && !latest.isBefore(want)) {
                skipped++;
                continue;
            }
            run.step(id + " 季報", () -> collector.financials(id, start, today, ctx));
        }
        ctx.log("已有 " + Quarters.label(want) + " 季報、略過 " + skipped + " 檔");
        run.finish();
    }
}
