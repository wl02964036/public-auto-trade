package com.autotrade.screen;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.autotrade.collect.MarketDataRepository;
import com.autotrade.job.JobContext;
import com.autotrade.job.JobDefinition;
import com.autotrade.screen.OfficialQuotes.Parsed;
import com.autotrade.screen.OfficialQuotes.Quote;

/**
 * 熱門股排行：每個交易日上市＋上櫃普通股依成交金額合計的前 100 名（選股清單的來源）。
 * <p>
 * 資料來自證交所與櫃買中心的全市場收盤行情（每天每個市場 1 個請求，FinMind 免費帳號查不到全市場），
 * 只存代號、排名、市場、成交金額；個股的股價、法人等詳細資料一律另外向 FinMind 查。
 * <p>
 * 自動補齊最近一年缺的交易日（第一次執行約 500 個請求、25 分鐘；之後每天只查新的一天），只新增不覆蓋。
 * 兩個市場都通過驗證才寫入那一天，避免只有一個市場的排名。收到 403／429 立刻停止。
 */
@Component
public class HotRankJob implements JobDefinition {

    public static final int TOP_N = 100;
    /** 回補範圍（日曆天）：約一年，回測用 */
    static final int LOOKBACK_DAYS = 380;
    /** 已知缺口的資料集名稱 */
    static final String GAP = "HOT_RANK";
    /** 最近幾天查不到資料可能只是還沒公布，不記為已知缺口 */
    static final int RECENT_DAYS = 3;

    private final OfficialClient client;
    private final HotRankRepository repository;
    private final MarketDataRepository market;

    public HotRankJob(OfficialClient client, HotRankRepository repository, MarketDataRepository market) {
        this.client = client;
        this.repository = repository;
        this.market = market;
    }

    @Override
    public String key() {
        return "hot-rank";
    }

    @Override
    public String name() {
        return "熱門股排行";
    }

    @Override
    public String description() {
        return "證交所＋櫃買中心全市場收盤行情，依成交金額取前 100 名普通股（只存代號；自動補齊最近一年，第一次約 25 分鐘）";
    }

    @Override
    public String defaultCron() {
        return "0 30 16 * * MON-FRI";
    }

    @Override
    public void run(JobContext ctx) {
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Taipei"));
        LocalDate start = today.minusDays(LOOKBACK_DAYS);
        List<LocalDate> calendar = market.tradingDays(start, today);
        if (calendar.isEmpty()) {
            throw new IllegalStateException("交易日曆是空的，請先執行一次「參考資料」");
        }
        Set<LocalDate> present = repository.presentDates(start, today);
        Set<LocalDate> known = market.knownGaps(GAP, null, start, today);
        // 新的日子先做，今天的排行最快出現
        List<LocalDate> todo = calendar.stream().filter(d -> !present.contains(d) && !known.contains(d))
                .sorted(Comparator.reverseOrder()).toList();
        ctx.log("交易日 " + calendar.size() + " 天，已有 " + present.size() + " 天，已知缺口 " + known.size()
                + " 天，這次要查 " + todo.size() + " 天（每天 2 個請求，間隔 3 秒）");

        int written = 0;
        int skipped = 0;
        for (LocalDate day : todo) {
            try {
                Parsed twse = OfficialQuotes.parseTwse(client.get(OfficialQuotes.twseUrl(day)), day);
                Parsed tpex = twse.valid() ? OfficialQuotes.parseTpex(client.get(OfficialQuotes.tpexUrl(day)), day)
                        : null;
                if (twse.valid() && tpex.valid()) {
                    List<Quote> top = OfficialQuotes.top(twse.quotes(), tpex.quotes(), TOP_N);
                    repository.insertDay(day, top);
                    written++;
                    ctx.log(day + "：上市 " + twse.quotes().size() + "、上櫃 " + tpex.quotes().size()
                            + " 檔普通股，第 1 名 " + top.get(0).stockId() + " " + top.get(0).name());
                    continue;
                }
                skipped++;
                Parsed failed = twse.valid() ? tpex : twse;
                String side = twse.valid() ? "上櫃" : "上市";
                boolean recent = day.isAfter(today.minusDays(RECENT_DAYS));
                if (failed.noData() && !recent) {
                    market.recordGaps(GAP, null, List.of(day));
                    ctx.log(day + "：" + side + "沒有資料（" + failed.problem() + "），記為已知缺口");
                } else {
                    ctx.log((failed.noData() ? "" : "WARN ") + day + "：" + side + (failed.noData() ? "尚未公布" : "驗證不過")
                            + "（" + failed.problem() + "），下次再查");
                }
            } catch (OfficialException e) {
                if (e.isBlocked()) {
                    ctx.log("官方端點拒絕請求（403／429），立刻停止；已寫入 " + written + " 天");
                    throw e;
                }
                skipped++;
                ctx.log("WARN " + day + "：" + e.getMessage() + "，下次再查");
            }
        }
        ctx.log("完成：寫入 " + written + " 天、略過 " + skipped + " 天");
    }
}
