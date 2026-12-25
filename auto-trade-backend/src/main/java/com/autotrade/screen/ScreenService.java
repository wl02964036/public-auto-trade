package com.autotrade.screen;

import java.sql.Date;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import com.autotrade.screen.ScreenEngine.Backtest;
import com.autotrade.screen.ScreenEngine.Entry;
import com.autotrade.screen.ScreenEngine.Method;
import com.autotrade.screen.ScreenEngine.Metrics;
import com.autotrade.screen.StockSeries.Bar;
import com.autotrade.screen.StockSeries.Dividend;

/**
 * 從資料庫讀熱門股排行、日 K、除權息結果，交給 ScreenEngine 計算。
 * <p>
 * 省資料庫流量（Neon 免費方案每月 5 GB）：
 * <ul>
 * <li>今日清單只讀最新一天的熱門股，日 K 只讀約 {@value #TODAY_BAR_DAYS} 天（一年高點、季線斜率夠用）</li>
 * <li>回測才讀近兩年（排行 {@value #RANK_DAYS} 天＋往前 {@value #BAR_EXTRA_DAYS} 天）</li>
 * <li>結果一直快取，直到資料有變（熱門股排行最新日、日 K／除權息／交易日曆筆數不同）才重算</li>
 * </ul>
 */
@Service
public class ScreenService {

    /** 讀最近幾天的熱門股排行（日曆天） */
    static final int RANK_DAYS = 400;
    /** 日 K 要比排行早多少（日曆天）：MA60、季線斜率要約 5 個月，一年高點要一年 */
    static final int BAR_EXTRA_DAYS = 380;
    /** 今日清單的日 K 往前讀幾天（日曆天）：一年高點要一年，再留一點餘裕 */
    static final int TODAY_BAR_DAYS = 400;

    private final JdbcTemplate jdbc;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    private record Cached(String version, Object value) {
    }

    /** 一次讀進來的資料 */
    record Data(NavigableMap<LocalDate, List<Entry>> days, Map<String, StockSeries> series,
            Map<String, NavigableMap<LocalDate, Double>> index, StockSeries taiex, Map<String, String> names) {
    }

    /** 今天的清單：每檔的指標，加上三種方法的順序 */
    public record Today(LocalDate date, List<Row> rows, Map<Method, List<String>> orders,
            Map<Method, String> rules) {
    }

    public record Row(String name, Metrics metrics) {
    }

    public ScreenService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Backtest backtest(int horizon) {
        return cached("backtest-" + horizon, () -> {
            LocalDate rankStart = LocalDate.now(ZoneId.of("Asia/Taipei")).minusDays(RANK_DAYS);
            Data d = load(rankStart, rankStart.minusDays(BAR_EXTRA_DAYS));
            return ScreenEngine.backtest(d.days(), d.series(), m -> d.index().get(m), d.taiex(), horizon);
        });
    }

    public Today today() {
        return cached("today", () -> {
            Date latest = jdbc.queryForObject("SELECT max(trade_date) FROM hot_rank", Date.class);
            if (latest == null) {
                return new Today(null, List.of(), Map.of(), Map.of());
            }
            LocalDate day = latest.toLocalDate();
            Data d = load(day, day.minusDays(TODAY_BAR_DAYS));
            if (d.days().isEmpty()) {
                return new Today(null, List.of(), Map.of(), Map.of());
            }
            var last = d.days().lastEntry();
            List<Metrics> metrics = last.getValue().stream()
                    .map(e -> ScreenEngine.metrics(e, last.getKey(), d.series().get(e.stockId()),
                            d.index().get(e.market())))
                    .toList();
            Map<Method, List<String>> orders = new java.util.EnumMap<>(Method.class);
            Map<Method, String> rules = new java.util.EnumMap<>(Method.class);
            for (Method m : Method.values()) {
                orders.put(m, ScreenEngine.sort(metrics, m).stream().map(Metrics::stockId).toList());
                rules.put(m, m.title + "：" + m.rule);
            }
            List<Row> rows = metrics.stream().map(m -> new Row(d.names().get(m.stockId()), m)).toList();
            return new Today(last.getKey(), rows, orders, rules);
        });
    }

    @SuppressWarnings("unchecked")
    private <T> T cached(String key, java.util.function.Supplier<T> compute) {
        String version = version();
        Cached c = cache.get(key);
        if (c != null && c.version().equals(version)) {
            return (T) c.value();
        }
        T value = compute.get();
        cache.put(key, new Cached(version, value));
        return value;
    }

    /** 資料版本：只回傳一行小字串（不搬資料），有新排行、新日 K、新除權息、新交易日就會變 */
    String version() {
        return jdbc.queryForObject("""
                SELECT concat_ws('|', (SELECT max(trade_date) FROM hot_rank), (SELECT count(*) FROM hot_rank),
                    (SELECT count(*) FROM stock_daily), (SELECT count(*) FROM stock_dividend_result),
                    (SELECT count(*) FROM trading_day), (SELECT max(trade_date) FROM index_daily))
                """, String.class);
    }

    /**
     * @param rankStart 熱門股排行從哪天開始
     * @param barStart  日 K、指數、除權息、交易日曆從哪天開始
     */
    private Data load(LocalDate rankStart, LocalDate barStart) {

        NavigableMap<LocalDate, List<Entry>> days = new TreeMap<>();
        jdbc.query("""
                SELECT trade_date, rank, stock_id, market, trade_value FROM hot_rank
                WHERE trade_date >= ? ORDER BY trade_date, rank
                """, rs -> {
            days.computeIfAbsent(rs.getDate(1).toLocalDate(), k -> new ArrayList<>())
                    .add(new Entry(rs.getString(3), rs.getInt(2), rs.getString(4), rs.getLong(5)));
        }, Date.valueOf(rankStart));

        Map<String, List<Bar>> bars = new HashMap<>();
        jdbc.query("""
                SELECT stock_id, trade_date, open, high, low, close, change FROM stock_daily
                WHERE trade_date >= ? AND stock_id IN (SELECT DISTINCT stock_id FROM hot_rank WHERE trade_date >= ?)
                """, rs -> {
            Object change = rs.getObject(7);
            bars.computeIfAbsent(rs.getString(1), k -> new ArrayList<>()).add(new Bar(rs.getDate(2).toLocalDate(),
                    rs.getDouble(3), rs.getDouble(4), rs.getDouble(5), rs.getDouble(6),
                    change == null ? null : rs.getDouble(7)));
        }, Date.valueOf(barStart), Date.valueOf(rankStart));

        Map<String, List<Dividend>> dividends = new HashMap<>();
        jdbc.query("SELECT stock_id, ex_date, before_price, after_price FROM stock_dividend_result WHERE ex_date >= ?",
                rs -> {
                    dividends.computeIfAbsent(rs.getString(1), k -> new ArrayList<>()).add(
                            new Dividend(rs.getDate(2).toLocalDate(), rs.getDouble(3), rs.getDouble(4)));
                }, Date.valueOf(barStart));

        // 交易日曆：判斷兩筆日 K 之間有沒有缺交易日（沒有成交的日子 FinMind 給 0 價，不寫入）
        java.util.NavigableSet<LocalDate> calendar = new java.util.TreeSet<>();
        jdbc.query("SELECT trade_date FROM trading_day WHERE trade_date >= ?",
                rs -> {
                    calendar.add(rs.getDate(1).toLocalDate());
                }, Date.valueOf(barStart));

        Map<String, StockSeries> series = new HashMap<>();
        bars.forEach((id, list) -> series.put(id, new StockSeries(StockSeries.listedOnly(list),
                dividends.getOrDefault(id, List.of()), calendar.isEmpty() ? null : calendar)));

        Map<String, NavigableMap<LocalDate, Double>> index = new HashMap<>();
        List<Bar> taiexBars = new ArrayList<>();
        jdbc.query("SELECT index_id, trade_date, open, high, low, close FROM index_daily WHERE trade_date >= ?",
                rs -> {
                    String m = "TAIEX".equals(rs.getString(1)) ? "twse" : "tpex";
                    index.computeIfAbsent(m, k -> new TreeMap<>()).put(rs.getDate(2).toLocalDate(), rs.getDouble(6));
                    if ("twse".equals(m)) {
                        taiexBars.add(new Bar(rs.getDate(2).toLocalDate(), rs.getDouble(3), rs.getDouble(4),
                                rs.getDouble(5), rs.getDouble(6), null));
                    }
                }, Date.valueOf(barStart));

        Map<String, String> names = new HashMap<>();
        jdbc.query("SELECT stock_id, stock_name FROM stock_info WHERE stock_id IN "
                + "(SELECT DISTINCT stock_id FROM hot_rank WHERE trade_date >= ?)",
                rs -> {
                    names.put(rs.getString(1), rs.getString(2));
                }, Date.valueOf(rankStart));

        return new Data(days, series, index, taiexBars.isEmpty() ? null : new StockSeries(taiexBars, List.of()),
                names);
    }
}
