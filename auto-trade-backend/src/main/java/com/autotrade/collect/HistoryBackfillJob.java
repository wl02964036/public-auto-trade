package com.autotrade.collect;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiFunction;

import org.springframework.stereotype.Component;

import com.autotrade.collect.GapPlanner.Range;
import com.autotrade.collect.MarketDataRepository.DatedTable;
import com.autotrade.job.JobContext;
import com.autotrade.job.JobDefinition;
import com.autotrade.watch.WatchlistRepository;

/**
 * 歷史回補（只能手動執行）：追蹤清單每檔 3 年的行情與外資持股、5 年的本益比、2 年的月營收。
 * <p>
 * 只補缺的：先比對交易日曆與資料庫，只向 FinMind 查「還沒有資料的區間」。
 * 資料齊全的項目完全不送請求，所以補齊之後再按一次只會用掉很少的額度。
 * 最近 14 天交給每日盤後排程，這裡不處理。只新增不覆蓋，重複執行安全。
 * <p>
 * 查過但來源確定沒有的日期（ETF 沒有本益比、停牌日…）記為「已知缺口」，之後跳過，90 天後再確認一次。
 */
@Component
public class HistoryBackfillJob implements JobDefinition {

    /**
     * 一次最多跑多久：GitHub Actions 按分鐘收費、單次最多 5 小時 40 分（2026-10-20 一次補 20 幾檔跑到逾時）。
     * 時間到就停，資料已經寫進去的不會白費，再執行一次只補還缺的。
     */
    static final java.time.Duration MAX_RUNTIME = java.time.Duration.ofMinutes(60);


    /** 一次查詢最長的區間（FinMind 對很長的區間比較慢） */
    static final int MAX_SPAN_DAYS = 730;
    /** 月營收在已知缺口表的名稱 */
    static final String REVENUE_GAP = "STOCK_REVENUE";

    private final MarketCollector collector;
    private final MarketDataRepository repository;
    private final WatchlistRepository watchlist;

    public HistoryBackfillJob(MarketCollector collector, MarketDataRepository repository,
            WatchlistRepository watchlist) {
        this.collector = collector;
        this.repository = repository;
        this.watchlist = watchlist;
    }

    @Override
    public String key() {
        return "history-backfill";
    }

    @Override
    public String name() {
        return "歷史資料回補";
    }

    @Override
    public String description() {
        return "追蹤清單每檔 3 年日 K／法人／融資融券／外資持股／借券賣出餘額、5 年本益比、2 年月營收；只查資料庫缺的區間（新增股票後手動執行）";
    }

    /** "-" = 不自動排程，只能手動執行 */
    @Override
    public String defaultCron() {
        return "-";
    }

    @Override
    public void run(JobContext ctx) {
        LocalDate today = Clock.today();
        LocalDate end = today.minusDays(DailyMarketJob.LOOKBACK_DAYS);
        LocalDate marketStart = today.minusYears(3);
        LocalDate valuationStart = today.minusYears(5);

        List<LocalDate> calendar = calendar(valuationStart, end, ctx);
        List<LocalDate> market = calendar.stream().filter(d -> !d.isBefore(marketStart)).toList();
        Plan plan = new Plan(ctx);
        ctx.log("== 行情 " + marketStart + " ~ " + end + "、本益比 " + valuationStart + " ~ " + end);

        plan.dated("加權指數", DatedTable.INDEX_DAILY, "TAIEX", market,
                (s, e) -> collector.indexPrice("TAIEX", s, e, ctx));
        plan.dated("櫃買指數", DatedTable.INDEX_DAILY, "TPEx", market,
                (s, e) -> collector.indexPrice("TPEx", s, e, ctx));
        plan.dated("大盤三大法人", DatedTable.MARKET_INSTITUTIONAL, null, market,
                (s, e) -> collector.marketInstitutional(s, e, ctx));
        plan.dated("大盤融資融券", DatedTable.MARKET_MARGIN, null, market,
                (s, e) -> collector.marketMargin(s, e, ctx));
        List<String> ids = watchlist.allStockIds();
        long deadline = System.nanoTime() + MAX_RUNTIME.toNanos();
        for (String id : ids) {
            if (System.nanoTime() > deadline) {
                ctx.log("已執行超過 " + MAX_RUNTIME.toMinutes() + " 分鐘，先停在 " + id + " 之前；再執行一次會從缺的地方繼續補");
                break;
            }
            plan.dated(id + " 日K", DatedTable.STOCK_DAILY, id, market, (s, e) -> collector.stockPrice(id, s, e, ctx));
            plan.dated(id + " 法人", DatedTable.STOCK_INSTITUTIONAL, id, market,
                    (s, e) -> collector.stockInstitutional(id, s, e, ctx));
            plan.dated(id + " 融資融券", DatedTable.STOCK_MARGIN, id, market,
                    (s, e) -> collector.stockMargin(id, s, e, ctx));
            plan.dated(id + " 本益比", DatedTable.STOCK_VALUATION, id, calendar,
                    (s, e) -> collector.valuation(id, s, e, ctx));
            plan.dated(id + " 外資持股", DatedTable.STOCK_SHAREHOLDING, id, market,
                    (s, e) -> collector.shareholding(id, s, e, ctx));
            plan.dated(id + " 借券賣出餘額", DatedTable.STOCK_SHORT_BALANCE, id, market,
                    (s, e) -> collector.shortBalance(id, s, e, ctx));
        }

        ctx.log("== 月營收（2 年）");
        List<YearMonth> months = expectedRevenueMonths(today);
        for (String id : ids) {
            if (System.nanoTime() > deadline) {
                break;
            }
            plan.revenue(id, months);
        }
        plan.finish();
    }

    /**
     * 應該有資料的日期：用交易日曆；日曆沒涵蓋的部分（例如還沒跑過參考資料）先用平日代替，
     * 假日會被當成缺口多查一次，不影響正確性。
     */
    private List<LocalDate> calendar(LocalDate start, LocalDate end, JobContext ctx) {
        List<LocalDate> days = new ArrayList<>(repository.tradingDays(start, end));
        LocalDate first = repository.firstTradingDay();
        LocalDate coveredFrom = first == null ? end.plusDays(1) : first;
        if (coveredFrom.isAfter(start)) {
            ctx.log("WARN 交易日曆只涵蓋到 " + (first == null ? "（無）" : first) + "，之前的日期先用平日代替；"
                    + "請執行一次「參考資料」排程");
            for (LocalDate d = start; d.isBefore(coveredFrom) && !d.isAfter(end); d = d.plusDays(1)) {
                if (d.getDayOfWeek() != DayOfWeek.SATURDAY && d.getDayOfWeek() != DayOfWeek.SUNDAY) {
                    days.add(d);
                }
            }
        }
        return days.stream().sorted().toList();
    }

    /** 月營收：M 月的營收在 M+1 月 10 日前公布，所以只期待「公布日已過」的月份 */
    static List<YearMonth> expectedRevenueMonths(LocalDate today) {
        YearMonth last = YearMonth.from(today.minusDays(11)).minusMonths(1);
        List<YearMonth> months = new ArrayList<>();
        for (YearMonth m = YearMonth.from(today).minusYears(2); !m.isAfter(last); m = m.plusMonths(1)) {
            months.add(m);
        }
        return months;
    }

    /** 日期清單的簡短描述：少的列出日期，多的只寫天數與範圍 */
    static String describe(List<LocalDate> dates) {
        if (dates.size() <= 3) {
            return String.join("、", dates.stream().map(LocalDate::toString).toList());
        }
        return dates.size() + " 天（" + dates.get(0) + " ~ " + dates.get(dates.size() - 1) + "）";
    }

    private final class Plan {
        private final JobContext ctx;
        private final CollectRun run;
        private int complete;
        private int requests;
        private int knownSkipped;

        Plan(JobContext ctx) {
            this.ctx = ctx;
            this.run = new CollectRun(ctx);
        }

        void dated(String label, DatedTable table, String id, List<LocalDate> expected,
                BiFunction<LocalDate, LocalDate, CollectResult> fetch) {
            if (expected.isEmpty()) {
                return;
            }
            LocalDate first = expected.get(0);
            LocalDate last = expected.get(expected.size() - 1);
            Set<LocalDate> present = repository.presentDates(table, id, first, last);
            // 已知缺口（查過、來源確定沒有）不再查
            Set<LocalDate> known = repository.knownGaps(table.name(), id, first, last);
            known.removeAll(present);
            knownSkipped += known.size();
            List<LocalDate> todo = expected.stream().filter(d -> !known.contains(d)).toList();
            List<Range> ranges = GapPlanner.plan(todo, present, MAX_SPAN_DAYS);
            if (ranges.isEmpty()) {
                complete++;
                return;
            }
            ctx.log(label + "：缺 " + GapPlanner.missingDays(ranges) + " 天，查 " + ranges);
            for (Range r : ranges) {
                requests++;
                if (run.step(label + " " + r, () -> fetch.apply(r.start(), r.end()))) {
                    rememberEmpty(label, table, id, r, todo);
                }
            }
        }

        /** 查詢成功，但區間內仍然沒有資料的日期 → 記為已知缺口（查詢失敗時不記，下次會重查） */
        private void rememberEmpty(String label, DatedTable table, String id, Range r, List<LocalDate> todo) {
            Set<LocalDate> nowPresent = repository.presentDates(table, id, r.start(), r.end());
            List<LocalDate> empty = todo.stream()
                    .filter(d -> !d.isBefore(r.start()) && !d.isAfter(r.end()) && !nowPresent.contains(d))
                    .toList();
            if (!empty.isEmpty()) {
                repository.recordGaps(table.name(), id, empty);
                ctx.log(label + "：" + describe(empty) + " 查無資料，記為已知缺口（"
                        + MarketDataRepository.KNOWN_GAP_RECHECK_DAYS + " 天後再查）");
            }
        }

        void revenue(String id, List<YearMonth> expected) {
            if (expected.isEmpty()) {
                return;
            }
            Set<YearMonth> present = repository.presentRevenueMonths(id);
            Set<YearMonth> known = new HashSet<>();
            repository.knownGaps(REVENUE_GAP, id, expected.get(0).atDay(1),
                    expected.get(expected.size() - 1).atDay(1)).forEach(d -> known.add(YearMonth.from(d)));
            List<YearMonth> missing = expected.stream()
                    .filter(m -> !present.contains(m) && !known.contains(m)).toList();
            knownSkipped += (int) expected.stream().filter(m -> known.contains(m) && !present.contains(m)).count();
            if (missing.isEmpty()) {
                complete++;
                return;
            }
            // FinMind 的月營收以「公布月的 1 日」為日期
            LocalDate start = missing.get(0).plusMonths(1).atDay(1);
            LocalDate end = missing.get(missing.size() - 1).plusMonths(1).atDay(1);
            ctx.log(id + " 月營收：缺 " + missing.size() + " 個月，查 " + start + "~" + end);
            requests++;
            if (run.step(id + " 月營收", () -> collector.revenue(id, start, end, ctx))) {
                Set<YearMonth> nowPresent = repository.presentRevenueMonths(id);
                List<LocalDate> empty = missing.stream().filter(m -> !nowPresent.contains(m))
                        .map(m -> m.atDay(1)).toList();
                if (!empty.isEmpty()) {
                    repository.recordGaps(REVENUE_GAP, id, empty);
                    ctx.log(id + " 月營收：" + empty.size() + " 個月查無資料，記為已知缺口（"
                            + MarketDataRepository.KNOWN_GAP_RECHECK_DAYS + " 天後再查）");
                }
            }
        }

        void finish() {
            ctx.log("資料完整、略過 " + complete + " 項；已知缺口略過 " + knownSkipped + " 天；送出 " + requests + " 次查詢");
            run.finish();
        }
    }
}
