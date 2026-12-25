package com.autotrade.analyst;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 產業曝險：持股現值依官方產業分類加總，占總資產（現金＋持股現值）幾 %。
 * ETF（00 開頭）不算進任何產業，另外列「ETF」（0050 這類大盤 ETF 偏重電子，AI 規則裡另外說明）。
 * 官方分類會低估相關性（例：伺服器導軌算「電腦及週邊設備業」，跟 AI 伺服器同一個題材），題材由 AI 自己判斷。
 */
public final class IndustryExposure {

    public static final String ETF = "ETF";
    public static final String UNKNOWN = "未分類";

    private IndustryExposure() {
    }

    /** 一筆持股：代號、名稱、產業、現值（元） */
    public record Position(String stockId, String name, String industry, long value) {
    }

    /**
     * @param cash 現金（可投入）；null 當 0
     * @return {total, cashPct, items:[{industry, value, pct, satellitePct, stocks:[代號 名稱]}]}，依現值由大到小。
     *         satellitePct：占「非 ETF 持股」（衛星部位的近似）的比例
     */
    public static Map<String, Object> of(List<Position> positions, Long cash) {
        long c = cash == null ? 0 : Math.max(0, cash);
        long held = positions.stream().mapToLong(Position::value).sum();
        long nonEtf = positions.stream().filter(p -> !PriceMath.isEtf(p.stockId())).mapToLong(Position::value).sum();
        long total = c + held;
        Map<String, long[]> sums = new LinkedHashMap<>();
        Map<String, List<String>> names = new LinkedHashMap<>();
        for (Position p : positions) {
            if (p.value() <= 0) {
                continue;
            }
            String key = PriceMath.isEtf(p.stockId()) ? ETF : normalize(p.industry());
            sums.computeIfAbsent(key, k -> new long[1])[0] += p.value();
            names.computeIfAbsent(key, k -> new ArrayList<>())
                    .add(p.stockId() + (p.name() == null ? "" : " " + p.name()));
        }
        List<Map<String, Object>> items = new ArrayList<>();
        sums.entrySet().stream().sorted(Comparator.comparingLong((Map.Entry<String, long[]> e) -> -e.getValue()[0]))
                .forEach(e -> {
                    long v = e.getValue()[0];
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("industry", e.getKey());
                    m.put("value", v);
                    m.put("pct", pct(v, total));
                    m.put("satellitePct", ETF.equals(e.getKey()) ? null : pct(v, nonEtf));
                    m.put("stocks", names.get(e.getKey()));
                    items.add(m);
                });
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", total);
        out.put("cashPct", pct(c, total));
        out.put("items", items);
        return out;
    }

    /**
     * 把 stock_info 的產業字串整理成一個產業：FinMind 會給「半導體業、電子工業」這種多個分類，
     * 順序也不一定（「電子工業、電子零組件業」／「電子零組件業、電子工業」）。
     * 拿掉總稱「電子工業」；「其他電子類」（櫃買）當「其他電子業」；還有更明確的分類就不用「其他電子業」；剩下的排序後用「、」接起來。
     */
    static String normalize(String industry) {
        if (industry == null || industry.isBlank()) {
            return UNKNOWN;
        }
        java.util.TreeSet<String> parts = new java.util.TreeSet<>();
        for (String raw : industry.split("[、,，/]")) {
            String t = raw.strip();
            if (t.isEmpty() || t.equals("電子工業")) {
                continue;
            }
            parts.add(t.equals("其他電子類") ? "其他電子業" : t);
        }
        if (parts.size() > 1) {
            parts.remove("其他電子業");
        }
        return parts.isEmpty() ? "電子工業" : String.join("、", parts);
    }

    private static Double pct(long part, long whole) {
        return whole <= 0 ? null : Math.round(part * 1000.0 / whole) / 10.0;
    }
}
