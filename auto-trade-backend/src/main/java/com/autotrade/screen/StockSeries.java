package com.autotrade.screen;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.NavigableSet;
import java.util.TreeMap;

/**
 * 一檔股票的還原日 K（選股與回測用）。
 * <p>
 * 還原：事件日之前的價格 × 係數，多次事件相乘。每一天跟前一筆資料比，依序判斷：
 * <ol>
 * <li>兩筆之間（前一筆之後、到這天為止）有除權息／面額變更等事件，且事件的「前價」= 前一筆收盤 → 係數 = 後價 ÷ 前價。
 * 事件日可能剛好休市（例 2891 除息日 2026-07-10 颱風休市，07-13 才交易），所以比對區間而不是只比當天。</li>
 * <li>沒有事件、價格也沒跳空（FinMind 漲跌 = 收盤 − 前收）→ 接得起來。</li>
 * <li>跳空、沒有事件、前一筆就是前一個交易日 → 用 FinMind 的參考價（收盤 − 漲跌）還原：係數 = 參考價 ÷ 前收
 * （除息、減資、面額變更的參考價都是這樣定義的，例 5904 面額變更 720 → 72）。</li>
 * <li>跳空、中間有交易日沒有資料、FinMind 漲跌給 0 → 那幾天是沒有成交或 FinMind 缺資料（價格為 0 不寫入），
 * 隔天的漲跌 FinMind 會給 0，不可信（例 2317 2025-07-30、4764 2025-07-28），當作接得起來（漲跌幅過大除外）。</li>
 * <li>其他（中間缺資料、漲跌又對不上）→ 斷點，跨過斷點的計算一律不做，不猜。</li>
 * </ol>
 */
public final class StockSeries {

    /** 一天的原始價格；change = FinMind 的漲跌（spread），可能為 null */
    public record Bar(LocalDate date, double open, double high, double low, double close, Double change) {
    }

    /** 除權息、面額變更等事件：事件日與事件前後的價格 */
    public record Dividend(LocalDate date, double before, double after) {
    }

    /** 需要事件資料才能還原的跳空：date 這天跟前一筆 prev 接不起來；implied = 查不到事件時可以用參考價還原 */
    public record Jump(LocalDate date, LocalDate prev, boolean implied) {
    }

    /** 沒有成交的日子之後，價格變動超過這個比例就不當作接得起來（兩根漲停約 21%） */
    static final double MAX_SILENT_MOVE = 0.25;

    final LocalDate[] dates;
    final double[] open;
    final double[] high;
    final double[] low;
    final double[] close;
    /** breakAt[i] = 第 i 天跟第 i−1 天之間不能比較 */
    final boolean[] breakAt;
    /** prefix[i] = 第 0..i 天有幾個斷點（快速判斷區間內有沒有斷點） */
    private final int[] prefix;
    private final Map<LocalDate, Integer> index = new HashMap<>();
    /** 用參考價還原的日子（沒有事件資料） */
    private final List<LocalDate> implied = new ArrayList<>();

    public StockSeries(List<Bar> rawBars, List<Dividend> dividends) {
        this(rawBars, dividends, null);
    }

    /**
     * @param tradingDays 交易日曆（判斷兩筆資料之間有沒有缺交易日）；null 代表不知道，當作沒缺
     */
    public StockSeries(List<Bar> rawBars, List<Dividend> dividends, NavigableSet<LocalDate> tradingDays) {
        List<Bar> bars = rawBars.stream().sorted(Comparator.comparing(Bar::date)).toList();
        int n = bars.size();
        dates = new LocalDate[n];
        open = new double[n];
        high = new double[n];
        low = new double[n];
        close = new double[n];
        breakAt = new boolean[n];
        prefix = new int[n];
        NavigableMap<LocalDate, Dividend> events = new TreeMap<>();
        dividends.forEach(d -> events.put(d.date(), d));

        double[] ratio = new double[n];
        for (int i = 0; i < n; i++) {
            ratio[i] = 1;
            if (i == 0) {
                continue;
            }
            Bar prev = bars.get(i - 1);
            Bar b = bars.get(i);
            Collection<Dividend> between = events.subMap(prev.date(), false, b.date(), true).values();
            if (!between.isEmpty()) {
                Double r = eventRatio(prev.close(), between);
                if (r == null) {
                    breakAt[i] = true;
                } else {
                    ratio[i] = r;
                }
                continue;
            }
            switch (classify(prev, b, tradingDays)) {
                case CONTINUOUS -> {
                }
                case IMPLIED -> {
                    ratio[i] = (b.close() - b.change()) / prev.close();
                    implied.add(b.date());
                }
                case BREAK -> breakAt[i] = true;
            }
        }
        // 由新到舊累乘：第 i 天的係數 = 之後所有事件係數的乘積
        double f = 1;
        for (int i = n - 1; i >= 0; i--) {
            Bar b = bars.get(i);
            dates[i] = b.date();
            open[i] = b.open() * f;
            high[i] = b.high() * f;
            low[i] = b.low() * f;
            close[i] = b.close() * f;
            f *= ratio[i];
            index.put(b.date(), i);
        }
        for (int i = 0; i < n; i++) {
            prefix[i] = (i > 0 ? prefix[i - 1] : 0) + (breakAt[i] ? 1 : 0);
        }
    }

    private enum Link {
        CONTINUOUS, IMPLIED, BREAK
    }

    /** 沒有事件資料時，這一天跟前一筆的關係 */
    private static Link classify(Bar prev, Bar b, NavigableSet<LocalDate> tradingDays) {
        Double change = b.change();
        if (change == null || Math.abs((b.close() - prev.close()) - change) < 0.01) {
            return Link.CONTINUOUS;
        }
        boolean skipped = tradingDays != null
                && !tradingDays.subSet(prev.date(), false, b.date(), false).isEmpty();
        if (!skipped) {
            return b.close() - change > 0 && prev.close() > 0 ? Link.IMPLIED : Link.BREAK;
        }
        if (change == 0 && prev.close() > 0 && Math.abs(b.close() / prev.close() - 1) <= MAX_SILENT_MOVE) {
            return Link.CONTINUOUS;
        }
        return Link.BREAK;
    }

    /** 兩筆之間的事件係數；第一個事件的前價要等於前一筆收盤，否則回傳 null（斷點） */
    private static Double eventRatio(double prevClose, Collection<Dividend> events) {
        double r = 1;
        boolean first = true;
        for (Dividend d : events) {
            if (d.before() <= 0 || d.after() <= 0) {
                return null;
            }
            if (first && Math.abs(prevClose - d.before()) >= 0.005) {
                return null;
            }
            first = false;
            r *= d.after() / d.before();
        }
        return r;
    }

    /**
     * 需要事件資料才能判斷的跳空（選股資料排程用來決定要不要查除權息、面額變更）：
     * 沒有成交之後的 0 漲跌不算，已經有事件的不算。
     */
    public static List<Jump> jumps(List<Bar> rawBars, List<Dividend> dividends,
            NavigableSet<LocalDate> tradingDays) {
        List<Bar> bars = rawBars.stream().sorted(Comparator.comparing(Bar::date)).toList();
        NavigableMap<LocalDate, Dividend> events = new TreeMap<>();
        dividends.forEach(d -> events.put(d.date(), d));
        List<Jump> out = new ArrayList<>();
        for (int i = 1; i < bars.size(); i++) {
            Bar prev = bars.get(i - 1);
            Bar b = bars.get(i);
            if (!events.subMap(prev.date(), false, b.date(), true).isEmpty()) {
                continue;
            }
            Link link = classify(prev, b, tradingDays);
            if (link != Link.CONTINUOUS) {
                out.add(new Jump(b.date(), prev.date(), link == Link.IMPLIED));
            }
        }
        return out;
    }

    /**
     * 只留看起來是正式上市櫃交易的日子：價格大於 0、開盤與收盤落在升降單位上。
     * 興櫃（上市櫃前）的資料開盤常是 1302.43 這種不在升降單位上的數字，最高最低也跟開盤矛盾，不能用
     * （例 7769、7751 2025-07）。只適用普通股（ETF 的升降單位不同）。
     */
    public static List<Bar> listedOnly(List<Bar> bars) {
        return bars.stream().filter(b -> b.open() > 0 && b.close() > 0 && onTick(b.open()) && onTick(b.close()))
                .toList();
    }

    /** 普通股的升降單位（證交所、櫃買中心相同） */
    static boolean onTick(double price) {
        double tick = price < 10 ? 0.01 : price < 50 ? 0.05 : price < 100 ? 0.1 : price < 500 ? 0.5
                : price < 1000 ? 1 : 5;
        double k = price / tick;
        return Math.abs(k - Math.rint(k)) < 1e-6;
    }

    /** 沒有事件資料、用 FinMind 參考價還原的日子 */
    public List<LocalDate> impliedDates() {
        return implied;
    }

    public int size() {
        return dates.length;
    }

    /** 這一天在序列中的位置；沒有這天（沒交易或沒資料）回傳 −1 */
    public int indexOf(LocalDate date) {
        return index.getOrDefault(date, -1);
    }

    /** 第 a 天到第 b 天（a < b）之間沒有斷點，價格可以互相比較 */
    public boolean continuous(int a, int b) {
        if (a < 0 || b >= dates.length || a > b) {
            return false;
        }
        return prefix[b] - prefix[a] == 0;
    }

    /** 第 i 天（含）往前 n 天的收盤平均；資料不足或跨斷點回傳 null */
    public Double sma(int i, int n) {
        if (i - n + 1 < 0 || !continuous(i - n + 1, i)) {
            return null;
        }
        double sum = 0;
        for (int k = i - n + 1; k <= i; k++) {
            sum += close[k];
        }
        return sum / n;
    }

    /** 不晚於 date 的最後一個交易日位置；沒有回傳 −1 */
    public int floorIndex(LocalDate date) {
        int lo = 0;
        int hi = dates.length - 1;
        int ans = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (!dates[mid].isAfter(date)) {
                ans = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return ans;
    }

    public LocalDate date(int i) {
        return dates[i];
    }

    public double close(int i) {
        return close[i];
    }

    public double open(int i) {
        return open[i];
    }

    public double high(int i) {
        return high[i];
    }

    public double low(int i) {
        return low[i];
    }
}
