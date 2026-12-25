package com.autotrade.collect;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.autotrade.events.EventRepository;
import com.autotrade.events.EventRules;
import com.autotrade.events.MarketEvent;
import com.autotrade.events.MopsConferences;
import com.autotrade.events.MopsFetcher;
import com.autotrade.finmind.FinmindClient;
import com.autotrade.job.JobContext;
import com.autotrade.job.JobDefinition;
import com.autotrade.watch.WatchlistRepository;

/**
 * 行事曆：會影響股價的事件。
 * - 除權息、現金股利發放：追蹤清單＋管理員的我的股票，每檔查一次 FinMind TaiwanStockDividend
 * - 法說會：公開資訊觀測站「法人說明會一覽表」（上市、上櫃各一次；只留追蹤的股票與熱門股前 100 名）
 * - 月營收、財報公布期限、休市：依法規與交易日曆
 * - FOMC、美國 CPI、台灣央行：官方時程（resources/events/macro-events.json，每年手動更新）
 * 每個來源成功才取代它未來的事件；失敗的保留上次的資料。
 */
@Component
public class MarketEventsJob implements JobDefinition {

    /** 已過的除權息也重新整理一個月（行事曆會顯示這個月已經過的） */
    static final int PAST_DAYS = 31;
    static final int CONFERENCE_PAST_DAYS = 7;
    static final int CONFERENCE_AHEAD_DAYS = 120;
    /** 每檔除權息從多久以前查（公告日可能比除息日早半年以上） */
    static final int DIVIDEND_LOOKBACK_DAYS = 400;
    static final int RULE_MONTHS = 12;
    static final String MACRO_FILE = "events/macro-events.json";

    private final FinmindClient finmind;
    private final WatchlistRepository watchlist;
    private final EventRepository events;
    private final MopsFetcher mops;
    private final JdbcTemplate jdbc;

    public MarketEventsJob(FinmindClient finmind, WatchlistRepository watchlist, EventRepository events,
            MopsFetcher mops, JdbcTemplate jdbc) {
        this.finmind = finmind;
        this.watchlist = watchlist;
        this.events = events;
        this.mops = mops;
        this.jdbc = jdbc;
    }

    @Override
    public String key() {
        return "market-events";
    }

    @Override
    public String name() {
        return "行事曆";
    }

    @Override
    public String description() {
        return "除權息、股利發放、法說會、月營收／財報期限、休市、FOMC／美國 CPI／央行理監事會、選舉";
    }

    @Override
    public String defaultCron() {
        return "0 25 6 * * MON-FRI";
    }

    @Override
    public void run(JobContext ctx) {
        run(ctx, Clock.today());
    }

    void run(JobContext ctx, LocalDate today) {
        CollectRun run = new CollectRun(ctx);
        LocalDate until = today.plusMonths(RULE_MONTHS);

        run.step("法規期限與休市", () -> {
            List<MarketEvent> rules = new ArrayList<>(EventRules.revenue(today, RULE_MONTHS));
            rules.addAll(EventRules.financial(today, until));
            int n = events.replace(List.of(MarketEvent.REVENUE, MarketEvent.FINANCIAL), null, today, rules);
            List<LocalDate> days = jdbc.queryForList(
                    "SELECT trade_date FROM trading_day WHERE trade_date >= ? ORDER BY 1", LocalDate.class,
                    java.sql.Date.valueOf(today));
            List<MarketEvent> holidays = EventRules.holidays(today, days);
            // 交易日曆還沒有未來的日子：保留舊的休市資料
            if (!days.isEmpty() && days.get(days.size() - 1).isAfter(today)) {
                n += events.replace(List.of(MarketEvent.HOLIDAY), null, today, holidays);
            }
            return new CollectResult(rules.size() + holidays.size(), n, 0, 0);
        });

        run.step("總經時程", () -> {
            List<MarketEvent> macro = EventRules.macro(readMacro());
            int n = events.replace(List.of(MarketEvent.FOMC, MarketEvent.US_CPI, MarketEvent.CBC, MarketEvent.ELECTION), null,
                    today, macro);
            LocalDate last = macro.stream().map(MarketEvent::date).max(LocalDate::compareTo).orElse(today);
            if (last.isBefore(today.plusMonths(3))) {
                ctx.log("提醒：" + MACRO_FILE + " 的總經時程只到 " + last + "，請更新（聯準會、勞工統計局、央行公布的明年時程）");
            }
            return new CollectResult(macro.size(), n, 0, 0);
        });

        Set<String> tracked = tracked();
        LocalDate divFrom = today.minusDays(PAST_DAYS);
        List<String> kinds = List.of(MarketEvent.EX_DIVIDEND, MarketEvent.EX_RIGHT, MarketEvent.DIV_PAY);
        for (String id : tracked) {
            run.step(id + " 除權息", () -> {
                List<Map<String, Object>> rows = finmind.fetch("TaiwanStockDividend", Map.of("data_id", id,
                        "start_date", today.minusDays(DIVIDEND_LOOKBACK_DAYS).toString()));
                List<MarketEvent> list = new ArrayList<>();
                for (Map<String, Object> row : rows) {
                    Object rowId = row.get("stock_id");
                    if (rowId != null && !id.equals(rowId.toString())) {
                        continue;
                    }
                    list.addAll(EventRules.dividend(id, row));
                }
                return new CollectResult(rows.size(), events.replace(kinds, id, divFrom, list), 0, 0);
            });
        }

        conferences(run, ctx, today, tracked);
        run.finish();
    }

    /** 法說會：上市、上櫃各查一次今年（12 月也查明年）；被擋（403／429）就不再查 */
    private void conferences(CollectRun run, JobContext ctx, LocalDate today, Set<String> tracked) {
        Set<String> keep = new LinkedHashSet<>(tracked);
        keep.addAll(jdbc.queryForList("""
                SELECT stock_id FROM hot_rank WHERE trade_date = (SELECT max(trade_date) FROM hot_rank)
                """, String.class));
        List<Integer> years = new ArrayList<>(List.of(today.getYear() - 1911));
        if (today.getMonthValue() == 12) {
            years.add(today.getYear() - 1910);
        }
        LocalDate from = today.minusDays(CONFERENCE_PAST_DAYS);
        LocalDate to = today.plusDays(CONFERENCE_AHEAD_DAYS);
        List<MarketEvent> found = new ArrayList<>();
        boolean[] ok = { true };
        int[] received = { 0 };
        outer: for (int year : years) {
            for (String typek : List.of("sii", "otc")) {
                boolean done = run.step("法說會 " + (typek.equals("sii") ? "上市" : "上櫃") + " " + year + " 年", () -> {
                    String html = mops.post(MopsConferences.QUERY_URL, MopsConferences.form(typek, year));
                    List<MopsConferences.Conference> list = MopsConferences.parse(html);
                    received[0] += list.size();
                    for (MopsConferences.Conference c : list) {
                        if (keep.contains(c.stockId()) && !c.end().isBefore(from) && !c.start().isAfter(to)) {
                            found.add(EventRules.conference(c));
                        }
                    }
                    return CollectResult.EMPTY;
                });
                if (!done) {
                    ok[0] = false;
                    break outer; // 失敗（含被擋）就不再打觀測站
                }
                pause();
            }
        }
        if (ok[0]) {
            int n = events.replace(List.of(MarketEvent.CONFERENCE), null, from, found);
            ctx.log("法說會：觀測站 " + received[0] + " 筆，追蹤與熱門股 " + found.size() + " 筆，寫入 " + n);
        } else {
            ctx.log("法說會：這次沒查完，保留上次的資料");
        }
    }

    /** 追蹤清單＋管理員「我的股票」 */
    Set<String> tracked() {
        Set<String> ids = new LinkedHashSet<>(watchlist.allStockIds());
        ids.addAll(jdbc.queryForList("""
                SELECT s.stock_id FROM user_stock s JOIN app_user u ON u.id = s.user_id WHERE u.role = 'ADMIN'
                  AND s.archived_at IS NULL
                ORDER BY 1
                """, String.class));
        return ids;
    }

    private static String readMacro() {
        try (InputStream in = new ClassPathResource(MACRO_FILE).getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("讀不到 " + MACRO_FILE, e);
        }
    }

    /** 對觀測站客氣一點（測試設 0） */
    long pauseMillis = 3000;

    private void pause() {
        try {
            Thread.sleep(pauseMillis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
