package com.autotrade.collect;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.NavigableSet;
import java.util.Set;
import java.util.TreeSet;

import org.springframework.stereotype.Component;

import com.autotrade.collect.GapPlanner.Range;
import com.autotrade.collect.MarketDataRepository.DatedTable;
import com.autotrade.job.JobContext;
import com.autotrade.job.JobDefinition;
import com.autotrade.screen.HotRankRepository;
import com.autotrade.screen.StockSeries;
import com.autotrade.screen.StockSeries.Bar;
import com.autotrade.screen.StockSeries.Jump;

/**
 * 選股資料：近一年進過熱門股排行的每一檔，向 FinMind 補日 K 與除權息結果（選股清單與回測用）。
 * <p>
 * - 日 K：從第一次進榜前約一年（算 MA60、一年高點需要）到今天，只查缺的日子，查過沒有的記為已知缺口
 * - 除權息：只在股價「跳空」的日子查（FinMind 的漲跌跟收盤差對不上 = 可能是除權息日），不必每檔都查；
 *   對不上的再查面額變更／分割；都查不到的記為已知缺口，計算時改用 FinMind 參考價還原（見 StockSeries）
 * - 每次最多送 {@value #MAX_REQUESTS} 個請求，避免跟其他排程一起用完每小時額度；沒做完的下次繼續
 * - 今天在榜的先做（依名次），其餘依最後在榜日由新到舊
 */
@Component
public class ScreenDataJob implements JobDefinition {

    /** 選股池範圍：近一年進過榜（日曆天） */
    static final int POOL_DAYS = 380;
    /** 第一次進榜前要多抓幾天（日曆天）：MA60 約需 3 個月、一年高點要一年，留餘裕 */
    static final int HISTORY_BEFORE_DAYS = 380;
    /** 每次執行最多送出幾個 FinMind 請求 */
    static final int MAX_REQUESTS = 400;
    /** 已知缺口：跳空但查不到除權息結果的日子（例如減資、或其實不是除權息） */
    static final String JUMP_GAP = "PRICE_JUMP";

    private final MarketCollector collector;
    private final MarketDataRepository repository;
    private final HotRankRepository hotRank;

    public ScreenDataJob(MarketCollector collector, MarketDataRepository repository, HotRankRepository hotRank) {
        this.collector = collector;
        this.repository = repository;
        this.hotRank = hotRank;
    }

    @Override
    public String key() {
        return "screen-data";
    }

    @Override
    public String name() {
        return "選股資料";
    }

    @Override
    public String description() {
        return "近一年進過熱門股排行的每一檔：FinMind 日 K（只補缺的）與除權息、面額變更（只在股價跳空時查）；"
                + "每次最多 " + MAX_REQUESTS + " 個請求，沒做完下次繼續";
    }

    @Override
    public String defaultCron() {
        return "0 10 18 * * MON-FRI";
    }

    @Override
    public void run(JobContext ctx) {
        LocalDate today = Clock.today();
        Map<String, LocalDate> pool = hotRank.pool(today.minusDays(POOL_DAYS), today);
        if (pool.isEmpty()) {
            ctx.log("還沒有熱門股排行，請先執行「熱門股排行」");
            return;
        }
        CollectRun run = new CollectRun(ctx);
        int requests = 0;
        int complete = 0;
        int done = 0;
        ctx.log("選股池 " + pool.size() + " 檔；本次最多 " + MAX_REQUESTS + " 個請求");

        for (var entry : pool.entrySet()) {
            String id = entry.getKey();
            LocalDate from = entry.getValue().minusDays(HISTORY_BEFORE_DAYS);
            List<LocalDate> expected = repository.tradingDays(from, today);
            if (expected.isEmpty()) {
                continue;
            }
            // 日 K：只查缺的日子
            Set<LocalDate> present = repository.presentDates(DatedTable.STOCK_DAILY, id, from, today);
            Set<LocalDate> known = repository.knownGaps(DatedTable.STOCK_DAILY.name(), id, from, today);
            List<LocalDate> todo = expected.stream().filter(d -> !known.contains(d)).toList();
            List<Range> ranges = GapPlanner.plan(todo, present, HistoryBackfillJob.MAX_SPAN_DAYS);

            NavigableSet<LocalDate> calendar = new TreeSet<>(expected);
            Set<LocalDate> jumpKnown = repository.knownGaps(JUMP_GAP, id, from, today);
            List<Jump> jumps = pendingJumps(id, from, today, calendar, jumpKnown);

            int need = ranges.size() + (jumps.isEmpty() ? 0 : 1);
            if (need == 0) {
                complete++;
                continue;
            }
            if (requests + need > MAX_REQUESTS) {
                ctx.log("已送出 " + requests + " 個請求，達到本次上限；剩下的下次繼續（已完成 " + (complete + done)
                        + " / " + pool.size() + " 檔）");
                run.finish();
                return;
            }
            for (Range r : ranges) {
                requests++;
                if (run.step(id + " 日K " + r, () -> collector.stockPrice(id, r.start(), r.end(), ctx))) {
                    Set<LocalDate> now = repository.presentDates(DatedTable.STOCK_DAILY, id, r.start(), r.end());
                    List<LocalDate> empty = todo.stream()
                            .filter(d -> !d.isBefore(r.start()) && !d.isAfter(r.end()) && !now.contains(d)).toList();
                    repository.recordGaps(DatedTable.STOCK_DAILY.name(), id, GapPlanner.settled(empty, today));
                }
            }
            // 日 K 補完之後重新找跳空（新抓的日子也可能有除權息）：先查除權息，對不上的再查面額變更／分割
            jumps = pendingJumps(id, from, today, calendar, jumpKnown);
            if (!jumps.isEmpty() && requests < MAX_REQUESTS) {
                requests++;
                lookUp(run, id, jumps, "除權息結果", (s, e) -> collector.dividendResult(id, s, e, ctx));
                jumps = pendingJumps(id, from, today, calendar, jumpKnown);
            }
            if (!jumps.isEmpty() && requests < MAX_REQUESTS) {
                requests++;
                if (lookUp(run, id, jumps, "面額變更／分割", (s, e) -> collector.splitPrice(id, s, e, ctx))) {
                    jumps = pendingJumps(id, from, today, calendar, jumpKnown);
                    if (!jumps.isEmpty()) {
                        // 最近幾天的跳空先不記：前面缺的日 K 或除權息資料可能晚一點才出來，下次再查
                        repository.recordGaps(JUMP_GAP, id,
                                GapPlanner.settled(jumps.stream().map(Jump::date).toList(), today));
                        List<LocalDate> implied = jumps.stream().filter(Jump::implied).map(Jump::date).toList();
                        List<LocalDate> broken = jumps.stream().filter(j -> !j.implied()).map(Jump::date).toList();
                        if (!implied.isEmpty()) {
                            ctx.log(id + "：" + HistoryBackfillJob.describe(implied)
                                    + " 股價跳空、查不到除權息或面額變更，改用 FinMind 參考價（收盤 − 漲跌）還原");
                        }
                        if (!broken.isEmpty()) {
                            ctx.log(id + "：" + HistoryBackfillJob.describe(broken)
                                    + " 股價跳空、前面又缺資料，無法還原（跨過這幾天的計算會略過）"
                                    + missingBefore(id, jumps.stream().filter(j -> !j.implied()).toList(), calendar,
                                            from, today));
                        }
                    }
                }
            }
            done++;
        }
        ctx.log("選股池全部完成：" + pool.size() + " 檔，本次補 " + done + " 檔、原本就完整 " + complete + " 檔，送出 "
                + requests + " 個請求");
        run.finish();
    }

    /** 還需要查事件資料的跳空（排除已知缺口） */
    private List<Jump> pendingJumps(String id, LocalDate from, LocalDate to, NavigableSet<LocalDate> calendar,
            Set<LocalDate> known) {
        List<Bar> bars = StockSeries.listedOnly(repository.dailyBars(id, from, to));
        return StockSeries.jumps(bars, repository.dividendEvents(id, from, to), calendar).stream()
                .filter(j -> !known.contains(j.date())).toList();
    }

    /** 斷點前面缺的交易日是怎麼缺的（已知缺口／還沒查／有資料但不像正式交易），方便查原因 */
    private String missingBefore(String id, List<Jump> broken, NavigableSet<LocalDate> calendar, LocalDate from,
            LocalDate to) {
        Set<LocalDate> known = repository.knownGaps(DatedTable.STOCK_DAILY.name(), id, from, to);
        Set<LocalDate> present = repository.presentDates(DatedTable.STOCK_DAILY, id, from, to);
        List<String> parts = new java.util.ArrayList<>();
        for (Jump j : broken) {
            for (LocalDate d : calendar.subSet(j.prev(), false, j.date(), false)) {
                parts.add(d + (known.contains(d) ? " 已知缺口" : present.contains(d) ? " 有資料但價格不在升降單位上" : " 沒有資料"));
            }
        }
        return parts.isEmpty() ? "" : "；缺：" + String.join("、", parts.subList(0, Math.min(parts.size(), 5)))
                + (parts.size() > 5 ? " 等 " + parts.size() + " 天" : "");
    }

    /** 查涵蓋所有跳空的區間：第一個跳空的前一筆之後，到最後一個跳空（事件日可能剛好休市） */
    private static boolean lookUp(CollectRun run, String id, List<Jump> jumps, String label,
            java.util.function.BiFunction<LocalDate, LocalDate, CollectResult> fetch) {
        LocalDate s = jumps.get(0).prev().plusDays(1);
        LocalDate e = jumps.get(jumps.size() - 1).date();
        return run.step(id + " " + label + " " + s + "~" + e, () -> fetch.apply(s, e));
    }
}
