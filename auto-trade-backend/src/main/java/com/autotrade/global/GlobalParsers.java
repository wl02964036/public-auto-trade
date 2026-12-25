package com.autotrade.global;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 解析 Yahoo chart API 與 FRED CSV（純函式）。沿用【台股專業投資研究】實測過的規則：
 * <ul>
 * <li>Yahoo：交易日只看 timestamp（休市日沒有 slot）；<b>不可以</b>先濾掉 close 為空的 K 棒——
 * 那代表「有開市但收盤還沒出來」，濾掉會讓下一根的「前一根」變成更早的場次，漲跌% 靜默拿錯基準；
 * 「現在還沒收盤」的那一根（currentTradingPeriod.regular.end 之前）不算；meta.symbol 必須等於要的代號。</li>
 * <li>FRED：表頭必須是 observation_date,序列代號（防取錯變體）；值為「.」是非交易日空值要跳過；
 * 參數格式錯會回 2004 年起整段歷史且 HTTP 200，所以筆數超過區間日曆天數就當失敗。</li>
 * </ul>
 */
public final class GlobalParsers {

    private GlobalParsers() {
    }

    /** 一根日 K：close 可能為 null（有開市但收盤還沒出來） */
    public record Bar(LocalDate date, Double close, Double changePct) {
    }

    /** 解析結果；problem 不為 null 代表整份不可用 */
    public record Parsed(List<Bar> bars, String problem) {
        static Parsed fail(String problem) {
            return new Parsed(List.of(), problem);
        }
    }

    @SuppressWarnings("unchecked")
    public static Parsed yahoo(Map<String, Object> payload, String symbol, Instant now) {
        try {
            Map<String, Object> chart = (Map<String, Object>) payload.get("chart");
            if (chart == null || chart.get("error") != null) {
                return Parsed.fail("chart.error：" + (chart == null ? "沒有 chart" : chart.get("error")));
            }
            Map<String, Object> result = ((List<Map<String, Object>>) chart.get("result")).get(0);
            Map<String, Object> meta = (Map<String, Object>) result.get("meta");
            if (!symbol.equals(meta.get("symbol"))) {
                return Parsed.fail("代號不符：要 " + symbol + "，回 " + meta.get("symbol"));
            }
            long offset = ((Number) meta.get("gmtoffset")).longValue();
            List<Number> stamps = (List<Number>) result.get("timestamp");
            if (stamps == null) {
                return new Parsed(List.of(), null);
            }
            Map<String, Object> indicators = (Map<String, Object>) result.get("indicators");
            List<Number> closes = (List<Number>) ((List<Map<String, Object>>) indicators.get("quote")).get(0)
                    .get("close");
            LocalDate live = null;
            Map<String, Object> period = (Map<String, Object>) meta.get("currentTradingPeriod");
            Map<String, Object> regular = period == null ? null : (Map<String, Object>) period.get("regular");
            if (regular != null && regular.get("end") != null
                    && now.getEpochSecond() < ((Number) regular.get("end")).longValue()) {
                live = local(((Number) regular.get("start")).longValue(), offset);
            }
            List<Bar> bars = new ArrayList<>();
            Double prev = null;
            boolean first = true;
            for (int i = 0; i < stamps.size(); i++) {
                LocalDate date = local(stamps.get(i).longValue(), offset);
                Number c = closes.get(i);
                if (c == null && i == stamps.size() - 1 && !date.equals(live)) {
                    c = lastSessionPrice(meta, date, offset);
                }
                Double close = c == null ? null : Math.round(c.doubleValue() * 100) / 100.0;
                if (date.equals(live)) {
                    break; // 還沒收盤的場次（一定是最後一根）
                }
                Double pct = close != null && prev != null && !first ? Math.round((close / prev - 1) * 10000) / 100.0
                        : null;
                bars.add(new Bar(date, close, pct));
                prev = close; // close 為 null 時仍佔住「前一根」的位置
                first = false;
            }
            return new Parsed(bars, null);
        } catch (RuntimeException e) {
            return Parsed.fail("格式不符：" + e.getClass().getSimpleName());
        }
    }

    /**
     * Yahoo 常把最後一根已收盤的 K 棒 close 給 null（例如 KOSPI），但 meta.regularMarketPrice 有值。
     * 只有 meta.regularMarketTime 落在同一天時才採用，避免拿到別天的價格。
     */
    private static Number lastSessionPrice(Map<String, Object> meta, LocalDate date, long offset) {
        Object t = meta.get("regularMarketTime");
        Object p = meta.get("regularMarketPrice");
        if (t instanceof Number time && p instanceof Number price && date.equals(local(time.longValue(), offset))) {
            return price;
        }
        return null;
    }

    /**
     * FRED 官方 API（api.stlouisfed.org/fred/series/observations，file_type=json）。
     * 驗證回應的查詢區間跟要求的一樣、筆數不超過區間天數、每個日期都在區間內。
     */
    @SuppressWarnings("unchecked")
    public static Parsed fredJson(Map<String, Object> payload, LocalDate start, LocalDate end) {
        try {
            if (payload == null || payload.get("error_message") != null) {
                return Parsed.fail("錯誤回應：" + (payload == null ? "空回應" : payload.get("error_message")));
            }
            if (!start.toString().equals(payload.get("observation_start"))
                    || !end.toString().equals(payload.get("observation_end"))) {
                return Parsed.fail("查詢區間不符：" + payload.get("observation_start") + "～" + payload.get("observation_end"));
            }
            List<String[]> rows = new ArrayList<>();
            for (Map<String, Object> o : (List<Map<String, Object>>) payload.get("observations")) {
                rows.add(new String[] { String.valueOf(o.get("date")), String.valueOf(o.get("value")) });
            }
            return officialRows(rows, start, end);
        } catch (RuntimeException e) {
            return Parsed.fail("格式不符：" + e.getClass().getSimpleName());
        }
    }

    /**
     * 韓國央行 ECOS StatisticSearch（802Y001 日資料）。驗證統計表與項目代碼、日期在區間內、筆數不超過區間天數。
     * 查無資料（RESULT INFO-200）回空清單，不算失敗。
     */
    @SuppressWarnings("unchecked")
    public static Parsed ecos(Map<String, Object> payload, String item, LocalDate start, LocalDate end) {
        try {
            if (payload == null) {
                return Parsed.fail("空回應");
            }
            Map<String, Object> result = (Map<String, Object>) payload.get("RESULT");
            if (result != null) {
                return "INFO-200".equals(result.get("CODE")) ? new Parsed(List.of(), null)
                        : Parsed.fail("錯誤回應：" + result.get("CODE") + " " + result.get("MESSAGE"));
            }
            Map<String, Object> search = (Map<String, Object>) payload.get("StatisticSearch");
            List<String[]> rows = new ArrayList<>();
            for (Map<String, Object> r : (List<Map<String, Object>>) search.get("row")) {
                if (!"802Y001".equals(r.get("STAT_CODE")) || !item.equals(r.get("ITEM_CODE1"))) {
                    return Parsed.fail("統計表或項目不符：" + r.get("STAT_CODE") + "/" + r.get("ITEM_CODE1"));
                }
                String t = String.valueOf(r.get("TIME"));
                LocalDate d = LocalDate.parse(t, java.time.format.DateTimeFormatter.BASIC_ISO_DATE);
                String v = r.get("DATA_VALUE") == null ? "" : String.valueOf(r.get("DATA_VALUE")).replace(",", "");
                rows.add(new String[] { d.toString(), v });
            }
            return officialRows(rows, start, end);
        } catch (RuntimeException e) {
            return Parsed.fail("格式不符：" + e.getClass().getSimpleName());
        }
    }

    private static Parsed officialRows(List<String[]> rows, LocalDate start, LocalDate end) {
        if (rows.size() > end.toEpochDay() - start.toEpochDay() + 1) {
            return Parsed.fail("筆數超過區間天數（參數可能失效，回了整段歷史）");
        }
        Map<LocalDate, Double> values = new LinkedHashMap<>();
        for (String[] r : rows) {
            String v = r[1] == null ? "" : r[1].strip();
            if (v.isEmpty() || v.equals(".")) {
                continue;
            }
            LocalDate d = LocalDate.parse(r[0].strip());
            if (d.isBefore(start) || d.isAfter(end)) {
                return Parsed.fail("日期超出查詢區間：" + d);
            }
            values.put(d, Double.parseDouble(v));
        }
        List<Bar> bars = new ArrayList<>();
        Double prev = null;
        for (var e : values.entrySet()) {
            double close = Math.round(e.getValue() * 100) / 100.0;
            bars.add(new Bar(e.getKey(), close, prev == null ? null : Math.round((close / prev - 1) * 10000) / 100.0));
            prev = close;
        }
        return new Parsed(bars, null);
    }

    private static LocalDate local(long epoch, long offset) {
        return Instant.ofEpochSecond(epoch + offset).atZone(ZoneOffset.UTC).toLocalDate();
    }
}
