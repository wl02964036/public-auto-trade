package com.autotrade.screen;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.function.Function;

/**
 * 選股清單的指標、排序方法與回測（純計算，不碰資料庫，方便測試）。
 * <p>
 * 指標沿用【台股專業投資研究】06_觀察清單的定義，價格一律用除權息還原價：
 * 距季線% = (收盤 − MA60) ÷ MA60；季線斜率% = MA60 跟 20 個交易日前比；
 * 2M 漲幅 = 收盤跟「兩個月前同一天以前最後一個交易日」比，超額 = 減掉同期大盤（上市比加權、上櫃比櫃買）；
 * 位置% = 收盤在 2M 區間最低到最高之間的位置。
 * 6M 動能 = 一個月前（21 個交易日前）的收盤跟六個月前比（學術上的「12-1／6-1 動能」，跳過最近一個月避開短線反轉）；
 * 距一年高點% = 收盤比一年內最高價低多少（0 = 就在高點）。
 */
public final class ScreenEngine {

    private ScreenEngine() {
    }

    /** 某天熱門榜上的一檔 */
    public record Entry(String stockId, int rank, String market, long tradeValue) {
    }

    /** 一檔在某天的指標；算不出來的是 null */
    public record Metrics(String stockId, int rank, String market, long tradeValue, Double close, Double changePct,
            Double ma20, Double ma60, Double distQ, Double slopeQ, Double ret2m, Double excess2m, Double position,
            Double mom6m, Double fromHigh) {

        public Metrics(String stockId, int rank, String market, long tradeValue, Double close, Double changePct,
                Double ma20, Double ma60, Double distQ, Double slopeQ, Double ret2m, Double excess2m,
                Double position) {
            this(stockId, rank, market, tradeValue, close, changePct, ma20, ma60, distQ, slopeQ, ret2m, excess2m,
                    position, null, null);
        }

        /** 同事版的排序組：距季線% 取整數，跌破季線算 0；算不出來為 null */
        public Integer sortGroup() {
            return distQ == null ? null : (int) Math.floor(Math.max(distQ, 0));
        }

        /** 同事版的排序段：1 = 今天下跌、2 = 其餘、3 = 算不出季線 */
        public int segment() {
            if (sortGroup() == null) {
                return 3;
            }
            return changePct != null && changePct < 0 ? 1 : 2;
        }

        /** D 版的過濾：2M 漲幅 ≤ 30%、位置 < 50%、收盤在 MA20 之上、季線往上 */
        public boolean passesFilter() {
            return ret2m != null && ret2m <= 30 && position != null && position < 50 && close != null && ma20 != null
                    && close >= ma20 && slopeQ != null && slopeQ > 0;
        }
    }

    // ---------------------------------------------------------------- 指標

    public static Metrics metrics(Entry e, LocalDate day, StockSeries s, NavigableMap<LocalDate, Double> index) {
        int i = s == null ? -1 : s.indexOf(day);
        if (i < 0) {
            return new Metrics(e.stockId(), e.rank(), e.market(), e.tradeValue(), null, null, null, null, null, null,
                    null, null, null);
        }
        double close = s.close(i);
        Double change = i > 0 && s.continuous(i - 1, i) ? (close / s.close(i - 1) - 1) * 100 : null;
        Double ma20 = s.sma(i, 20);
        Double ma60 = s.sma(i, 60);
        Double ma60Before = i >= 20 ? s.sma(i - 20, 60) : null;
        Double dist = ma60 == null ? null : (close - ma60) / ma60 * 100;
        Double slope = ma60 == null || ma60Before == null || !s.continuous(i - 79, i) ? null
                : (ma60 - ma60Before) / ma60Before * 100;

        Double ret2m = null;
        Double excess = null;
        Double position = null;
        int base = s.floorIndex(day.minusMonths(2));
        if (base >= 0 && s.continuous(base, i)) {
            ret2m = (close / s.close(base) - 1) * 100;
            double hi = Double.NEGATIVE_INFINITY;
            double lo = Double.POSITIVE_INFINITY;
            for (int k = base; k <= i; k++) {
                hi = Math.max(hi, s.high(k));
                lo = Math.min(lo, s.low(k));
            }
            if (hi > lo) {
                position = (close - lo) / (hi - lo) * 100;
            }
            if (index != null) {
                var b = index.floorEntry(s.date(base));
                var t = index.floorEntry(day);
                if (b != null && t != null && t.getKey().equals(day)) {
                    excess = ret2m - (t.getValue() / b.getValue() - 1) * 100;
                }
            }
        }
        Double mom6m = null;
        int base6 = s.floorIndex(day.minusMonths(6));
        int skip = i - SKIP_DAYS;
        if (base6 >= 0 && skip > base6 && s.continuous(base6, i)) {
            mom6m = (s.close(skip) / s.close(base6) - 1) * 100;
        }
        Double fromHigh = null;
        int base12 = s.floorIndex(day.minusYears(1));
        if (base12 >= 0 && s.continuous(base12, i)) {
            double hi = Double.NEGATIVE_INFINITY;
            for (int k = base12; k <= i; k++) {
                hi = Math.max(hi, s.high(k));
            }
            if (hi > 0) {
                fromHigh = (close / hi - 1) * 100;
            }
        }
        return new Metrics(e.stockId(), e.rank(), e.market(), e.tradeValue(), close, change, ma20, ma60, dist, slope,
                ret2m, excess, position, mom6m, fromHigh);
    }

    /** 6M 動能跳過最近幾個交易日（約一個月） */
    static final int SKIP_DAYS = 21;

    // ---------------------------------------------------------------- 排序方法

    public enum Method {
        A("回檔到季線（同事版）", "今天下跌的優先；再依距季線由近到遠（每 1% 一組，跌破季線算 0）；同組成交金額大的優先"),
        B("動能", "2 個月超額報酬（贏大盤多少）由高到低"),
        D("過濾後回檔", "先排除 2M 漲幅 > 30%、位置 ≥ 50%、收盤在月線下、季線往下的，剩下的用 A 的方式排"),
        E("中期動能", "6 個月漲幅、但不算最近 1 個月（避開短線反轉），由高到低；學術上證據最多的動能排法"),
        F("接近一年高點", "收盤離一年內最高價越近越前面（52 週高點效應：接近高點的股票之後常繼續強）");

        public final String title;
        public final String rule;

        Method(String title, String rule) {
            this.title = title;
            this.rule = rule;
        }
    }

    /** 依方法排出順序（算不出排序依據的排在最後；D 版只留通過過濾的） */
    public static List<Metrics> sort(List<Metrics> list, Method m) {
        Comparator<Metrics> byValue = Comparator.comparingLong(Metrics::tradeValue).reversed();
        Comparator<Metrics> a = Comparator.comparingInt(Metrics::segment)
                .thenComparing(x -> x.sortGroup() == null ? Integer.MAX_VALUE : x.sortGroup())
                .thenComparing(byValue);
        return switch (m) {
            case A -> list.stream().sorted(a).toList();
            case B -> list.stream().sorted(Comparator
                    .comparing((Metrics x) -> x.excess2m() == null ? Double.NEGATIVE_INFINITY : x.excess2m())
                    .reversed().thenComparing(byValue)).toList();
            case D -> list.stream().filter(Metrics::passesFilter).sorted(a).toList();
            case E -> byDesc(list, Metrics::mom6m, byValue);
            case F -> byDesc(list, Metrics::fromHigh, byValue);
        };
    }

    /** 依某個指標由大到小，算不出來的排最後 */
    private static List<Metrics> byDesc(List<Metrics> list, Function<Metrics, Double> key, Comparator<Metrics> tie) {
        return list.stream().sorted(Comparator
                .comparing((Metrics x) -> key.apply(x) == null ? Double.NEGATIVE_INFINITY : key.apply(x)).reversed()
                .thenComparing(tie)).toList();
    }

    // ---------------------------------------------------------------- 回測

    /** 從第 i 天收盤後選股：隔天開盤買進、持有 h 個交易日後收盤賣出的報酬（%）；資料不足或跨斷點為 null */
    public static Double forward(StockSeries s, LocalDate day, int h) {
        int i = s == null ? -1 : s.indexOf(day);
        if (i < 0 || i + h >= s.size() || !s.continuous(i + 1, i + h)) {
            return null;
        }
        double entry = s.open(i + 1);
        return entry > 0 ? (s.close(i + h) / entry - 1) * 100 : null;
    }

    public record Stat(int n, double avg, double median, double winRate) {

        static Stat of(List<Double> r) {
            if (r.isEmpty()) {
                return new Stat(0, 0, 0, 0);
            }
            List<Double> sorted = r.stream().sorted().toList();
            int m = sorted.size() / 2;
            double median = sorted.size() % 2 == 1 ? sorted.get(m) : (sorted.get(m - 1) + sorted.get(m)) / 2;
            return new Stat(r.size(), r.stream().mapToDouble(Double::doubleValue).average().orElse(0), median,
                    r.stream().filter(x -> x > 0).count() * 100.0 / r.size());
        }
    }

    /** 某方法取前 k 名的結果；beatRate = 這 k 檔平均贏過「當天全部 100 檔平均」的天數比例 */
    public record TopResult(int k, int days, Stat picks, double beatRate) {
    }

    public record MethodResult(Method method, String title, String rule, List<TopResult> tops) {
    }

    /** 每天的結果（畫圖用）：當天全部平均、各方法前 3 名平均 */
    public record DayResult(LocalDate date, Double baseline, Double a3, Double b3, Double d3, Double e3, Double f3,
            int eligible) {
    }

    public record Backtest(int horizon, LocalDate start, LocalDate end, int days, int entries, int withMetrics,
            int withForward, Stat baseline, Stat index, List<MethodResult> methods, List<DayResult> daily) {
    }

    public static final int[] TOPS = { 1, 3, 5, 10 };

    /**
     * @param days    每個交易日的熱門榜（日期由舊到新）
     * @param series  代號 → 還原日 K
     * @param indexOf 市場（twse／tpex）→ 指數收盤
     * @param indexSeries 加權指數的序列（大盤同期報酬用，可為 null）
     */
    public static Backtest backtest(NavigableMap<LocalDate, List<Entry>> days, Map<String, StockSeries> series,
            Function<String, NavigableMap<LocalDate, Double>> indexOf, StockSeries indexSeries, int h) {
        List<Double> all = new ArrayList<>();
        List<Double> idx = new ArrayList<>();
        Map<Method, Map<Integer, List<Double>>> picks = new java.util.EnumMap<>(Method.class);
        Map<Method, Map<Integer, int[]>> beats = new java.util.EnumMap<>(Method.class);
        for (Method m : Method.values()) {
            picks.put(m, new java.util.HashMap<>());
            beats.put(m, new java.util.HashMap<>());
            for (int k : TOPS) {
                picks.get(m).put(k, new ArrayList<>());
                beats.get(m).put(k, new int[2]);
            }
        }
        List<DayResult> daily = new ArrayList<>();
        int entries = 0;
        int withMetrics = 0;
        int withForward = 0;
        int usedDays = 0;

        for (var day : days.entrySet()) {
            LocalDate d = day.getKey();
            List<Metrics> metrics = new ArrayList<>();
            Map<String, Double> fwd = new java.util.HashMap<>();
            for (Entry e : day.getValue()) {
                entries++;
                StockSeries s = series.get(e.stockId());
                Metrics m = metrics(e, d, s, indexOf.apply(e.market()));
                Double f = forward(s, d, h);
                if (m.distQ() != null) {
                    withMetrics++;
                }
                if (f != null) {
                    withForward++;
                    fwd.put(e.stockId(), f);
                    metrics.add(m);
                }
            }
            if (fwd.size() < 50) {
                continue; // 當天可用的股票太少（資料還沒補齊或太接近今天），不列入
            }
            usedDays++;
            double base = fwd.values().stream().mapToDouble(Double::doubleValue).average().orElse(0);
            all.addAll(fwd.values());
            Double ix = indexSeries == null ? null : forward(indexSeries, d, h);
            if (ix != null) {
                idx.add(ix);
            }
            Double[] top3 = new Double[Method.values().length];
            for (Method m : Method.values()) {
                List<Metrics> order = sort(metrics, m);
                for (int k : TOPS) {
                    List<Double> r = order.stream().limit(k).map(x -> fwd.get(x.stockId())).toList();
                    if (r.isEmpty()) {
                        continue;
                    }
                    picks.get(m).get(k).addAll(r);
                    double avg = r.stream().mapToDouble(Double::doubleValue).average().orElse(0);
                    int[] b = beats.get(m).get(k);
                    b[1]++;
                    if (avg > base) {
                        b[0]++;
                    }
                    if (k == 3) {
                        top3[m.ordinal()] = avg;
                    }
                }
            }
            daily.add(new DayResult(d, base, top3[0], top3[1], top3[2], top3[3], top3[4], fwd.size()));
        }

        List<MethodResult> methods = new ArrayList<>();
        for (Method m : Method.values()) {
            List<TopResult> tops = new ArrayList<>();
            for (int k : TOPS) {
                int[] b = beats.get(m).get(k);
                tops.add(new TopResult(k, b[1], Stat.of(picks.get(m).get(k)), b[1] == 0 ? 0 : b[0] * 100.0 / b[1]));
            }
            methods.add(new MethodResult(m, m.title, m.rule, tops));
        }
        LocalDate start = daily.isEmpty() ? null : daily.get(0).date();
        LocalDate end = daily.isEmpty() ? null : daily.get(daily.size() - 1).date();
        return new Backtest(h, start, end, usedDays, entries, withMetrics, withForward, Stat.of(all), Stat.of(idx),
                methods, daily);
    }
}
