package com.autotrade.collect;

import java.time.LocalDate;
import java.util.List;

import org.springframework.stereotype.Component;

import com.autotrade.collect.MarketDataRepository.DatedTable;
import com.autotrade.job.JobContext;
import com.autotrade.job.JobDefinition;

/**
 * 選股候選資料：熱門股排行前 {@value #TOP} 名裡不在追蹤清單的股票，補齊 AI 判斷需要的資料
 * （法人、融資融券、本益比、月營收、季報、新聞；日 K 由「選股資料」排程收）。
 * <p>
 * 第一次出現的股票多抓一點：法人與融資 {@value #FIRST_DAYS} 天（湊滿 20 個交易日）、月營收 15 個月（算年增）、季報 9 季。
 * 之後每天只追最近 {@value #LOOKBACK_DAYS} 天。
 */
@Component
public class CandidateDataJob implements JobDefinition {

    public static final int TOP = 20;
    static final int LOOKBACK_DAYS = 14;
    static final int FIRST_DAYS = 45;

    private final MarketCollector collector;
    private final MarketDataRepository repository;

    public CandidateDataJob(MarketCollector collector, MarketDataRepository repository) {
        this.collector = collector;
        this.repository = repository;
    }

    @Override
    public String key() {
        return "candidate-data";
    }

    @Override
    public String name() {
        return "選股候選資料";
    }

    @Override
    public String description() {
        return "熱門股前 " + TOP + " 名（不在追蹤清單的）補齊法人、融資融券、本益比、月營收、季報、新聞，給 AI 每日選股用";
    }

    @Override
    public String defaultCron() {
        // 跟每日盤後行情同時（不同的 GitHub Actions 機器）；AI 盤後報告會等兩者都跑完
        return "0 40 21 * * MON-FRI";
    }

    @Override
    public void run(JobContext ctx) {
        LocalDate today = Clock.today();
        List<String> ids = repository.hotCandidates(TOP);
        ctx.log("候選 " + ids.size() + " 檔：" + String.join("、", ids));
        CollectRun run = new CollectRun(ctx);
        LocalDate want = Quarters.lastEnded(today);
        for (String id : ids) {
            LocalDate recent = today.minusDays(LOOKBACK_DAYS);
            boolean first = repository.presentDates(DatedTable.STOCK_INSTITUTIONAL, id, today.minusDays(FIRST_DAYS),
                    today).size() < 15;
            LocalDate start = first ? today.minusDays(FIRST_DAYS) : recent;
            run.step(id + " 日K", () -> collector.stockPrice(id, recent, today, ctx));
            run.step(id + " 法人", () -> collector.stockInstitutional(id, start, today, ctx));
            run.step(id + " 融資融券", () -> collector.stockMargin(id, start, today, ctx));
            run.step(id + " 本益比", () -> collector.valuation(id, recent, today, ctx));
            LocalDate revStart = repository.revenueMonths(id) < 13 ? today.minusMonths(15).withDayOfMonth(1)
                    : today.minusMonths(4);
            run.step(id + " 月營收", () -> collector.revenue(id, revStart, today, ctx));
            LocalDate latestQ = repository.latestFinancialPeriod(id);
            if (latestQ == null || latestQ.isBefore(want)) {
                LocalDate finStart = today.minusMonths(QuarterlyFinancialsJob.HISTORY_MONTHS).withDayOfMonth(1);
                run.step(id + " 季報", () -> collector.financials(id, finStart, today, ctx));
            }
            run.step(id + " 新聞", () -> collector.news(id, today, ctx));
            run.step(id + " 昨日新聞", () -> collector.news(id, today.minusDays(1), ctx));
        }
        run.finish();
    }
}
