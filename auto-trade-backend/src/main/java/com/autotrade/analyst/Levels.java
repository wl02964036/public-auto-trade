package com.autotrade.analyst;

import java.time.LocalDate;
import java.time.temporal.IsoFields;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 價格位置（純計算，輸入一律是還原價、由舊到新）：日 MA、週 MA20、成交量分布（賣壓區／支撐區）。
 */
public final class Levels {

    private Levels() {
    }

    /** 一天：日期、還原收盤、成交股數（可 0） */
    public record Day(LocalDate date, double close, long volume) {
    }

    /** 價格帶：low～high 之間的累積成交量占比（%） */
    public record Zone(double low, double high, double share) {
    }

    /** 最後 n 天收盤平均；不足 n 天回 null */
    public static Double sma(List<Day> days, int n) {
        if (days.size() < n) {
            return null;
        }
        return days.subList(days.size() - n, days.size()).stream().mapToDouble(Day::close).average().orElse(0);
    }

    /**
     * 週 MA20：依 ISO 週分組，每週取最後一個交易日收盤（本週未結束也算一根），最後 20 根平均。
     * 跟【台股專業投資研究】weekly_ma 相同（還原價、ISO 週）。不足 20 週回 null。
     */
    public static Double weeklySma(List<Day> days, int n) {
        Map<String, Double> weeks = new LinkedHashMap<>();
        for (Day d : days) {
            String key = d.date().get(IsoFields.WEEK_BASED_YEAR) + "-" + d.date().get(IsoFields.WEEK_OF_WEEK_BASED_YEAR);
            weeks.put(key, d.close());
        }
        List<Double> closes = new ArrayList<>(weeks.values());
        if (closes.size() < n) {
            return null;
        }
        return closes.subList(closes.size() - n, closes.size()).stream().mapToDouble(Double::doubleValue).average()
                .orElse(0);
    }

    /**
     * 成交量分布：最近 lookback 天，以收盤價分組（每組寬 = 最新收盤的 bucketPct%），累積成交量。
     * 回傳在最新收盤之上（賣壓區，套牢的人多）與之下（支撐區）各自成交量最大的幾組，依量由大到小。
     */
    public static Map<String, List<Zone>> volumeZones(List<Day> days, int lookback, double bucketPct, int top) {
        List<Day> win = days.subList(Math.max(0, days.size() - lookback), days.size());
        if (win.isEmpty()) {
            return Map.of("above", List.of(), "below", List.of());
        }
        double last = win.get(win.size() - 1).close();
        double width = last * bucketPct / 100;
        long total = win.stream().mapToLong(Day::volume).sum();
        if (width <= 0 || total <= 0) {
            return Map.of("above", List.of(), "below", List.of());
        }
        Map<Long, Long> buckets = new LinkedHashMap<>();
        for (Day d : win) {
            buckets.merge((long) Math.floor(d.close() / width), d.volume(), Long::sum);
        }
        long lastBucket = (long) Math.floor(last / width);
        List<Zone> above = new ArrayList<>();
        List<Zone> below = new ArrayList<>();
        buckets.forEach((b, v) -> {
            Zone z = new Zone(round(b * width), round((b + 1) * width), Math.round(v * 1000.0 / total) / 10.0);
            if (b > lastBucket) {
                above.add(z);
            } else if (b < lastBucket) {
                below.add(z);
            }
        });
        Comparator<Zone> byShare = Comparator.comparingDouble(Zone::share).reversed();
        return Map.of("above", above.stream().sorted(byShare).limit(top).toList(),
                "below", below.stream().sorted(byShare).limit(top).toList());
    }

    private static double round(double v) {
        return Math.round(v * 100) / 100.0;
    }
}
