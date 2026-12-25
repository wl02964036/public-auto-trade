package com.autotrade.screen;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 解析並驗證證交所／櫃買中心的全市場單日收盤行情，只取「代號、名稱、成交金額」。
 * <p>
 * 驗證規則沿用【台股專業投資研究】screen.py 的經驗：回應日期、表格標題與欄位名稱都要對得上，
 * 任何一項不符就整張表不用（不猜、不取部分資料）。2026-10-13 從 GitHub Actions 實測兩個端點都通過。
 */
public final class OfficialQuotes {

    /** 普通股：4 碼數字、第一碼不是 0（排除 ETF、權證等）；另外排除名稱結尾 -DR 的存託憑證 */
    static final Pattern ORDINARY = Pattern.compile("[1-9]\\d{3}");
    /** 一個市場至少要有這麼多檔普通股，少於這個數量視為回應不完整 */
    static final int MIN_ORDINARY = 500;
    public static final String TWSE_URL =
            "https://www.twse.com.tw/rwd/zh/afterTrading/MI_INDEX?date=%s&type=ALLBUT0999&response=json";
    public static final String TPEX_URL =
            "https://www.tpex.org.tw/www/zh-tw/afterTrading/otc?date=%s&type=EW&response=json";

    private OfficialQuotes() {
    }

    /** 一檔普通股當天的成交金額（元） */
    public record Quote(String stockId, String name, String market, long tradeValue) {
    }

    /**
     * 解析結果：quotes 不為 null 代表通過驗證；
     * noData = 端點明確回覆「沒有資料」（休市或尚未公布），problem = 其他驗證不過的原因
     */
    public record Parsed(List<Quote> quotes, boolean noData, String problem) {

        static Parsed ok(List<Quote> quotes) {
            return new Parsed(quotes, false, null);
        }

        static Parsed noData(String why) {
            return new Parsed(null, true, why);
        }

        static Parsed bad(String why) {
            return new Parsed(null, false, why);
        }

        public boolean valid() {
            return quotes != null;
        }
    }

    public static String twseUrl(LocalDate day) {
        return String.format(TWSE_URL, compact(day));
    }

    public static String tpexUrl(LocalDate day) {
        return String.format(TPEX_URL, rocSlash(day));
    }

    /** 證交所 MI_INDEX：stat=OK、date=yyyyMMdd、只有一張標題含「每日收盤行情」且以民國日期開頭的表 */
    public static Parsed parseTwse(Map<String, Object> payload, LocalDate day) {
        String stat = str(payload.get("stat"));
        if (!"OK".equalsIgnoreCase(stat)) {
            return stat.contains("沒有符合條件") ? Parsed.noData(stat) : Parsed.bad("stat=" + stat);
        }
        if (!compact(day).equals(str(payload.get("date")))) {
            return Parsed.bad("日期不符：" + payload.get("date"));
        }
        List<Map<String, Object>> tables = tables(payload).stream()
                .filter(t -> str(t.get("title")).contains("每日收盤行情")).toList();
        if (tables.size() != 1) {
            return Parsed.bad("找到 " + tables.size() + " 張「每日收盤行情」表");
        }
        Map<String, Object> table = tables.get(0);
        String prefix = (day.getYear() - 1911) + "年" + two(day.getMonthValue()) + "月" + two(day.getDayOfMonth()) + "日";
        if (!str(table.get("title")).startsWith(prefix)) {
            return Parsed.bad("表格標題日期不符：" + table.get("title"));
        }
        String fieldProblem = checkFields(table, Map.of(0, "證券代號", 1, "證券名稱", 4, "成交金額"));
        if (fieldProblem != null) {
            return Parsed.bad(fieldProblem);
        }
        return rows(table, 0, 1, 4, "twse");
    }

    /** 櫃買中心 otc：date=yyyyMMdd、表格 date=民國 yyy/MM/dd（成交金額不含盤後定價） */
    public static Parsed parseTpex(Map<String, Object> payload, LocalDate day) {
        List<Map<String, Object>> tables = tables(payload);
        if (tables.isEmpty()) {
            return Parsed.noData("沒有表格");
        }
        Map<String, Object> table = tables.get(0);
        if (!compact(day).equals(str(payload.get("date")))
                || !rocSlash(day).equals(str(table.get("date")).strip())) {
            return Parsed.bad("日期不符：" + payload.get("date") + " / " + table.get("date"));
        }
        if (data(table).isEmpty()) {
            return Parsed.noData("表格沒有資料");
        }
        String fieldProblem = checkFields(table, Map.of(0, "代號", 1, "名稱", 8, "成交金額(元)"));
        if (fieldProblem != null) {
            return Parsed.bad(fieldProblem);
        }
        return rows(table, 0, 1, 8, "tpex");
    }

    /** 兩個市場合併，依成交金額由大到小（同額依代號）取前 n 名 */
    public static List<Quote> top(List<Quote> twse, List<Quote> tpex, int n) {
        List<Quote> all = new ArrayList<>(twse);
        all.addAll(tpex);
        all.sort(Comparator.comparingLong(Quote::tradeValue).reversed().thenComparing(Quote::stockId));
        return all.subList(0, Math.min(n, all.size()));
    }

    // ---------------------------------------------------------------- 內部

    private static Parsed rows(Map<String, Object> table, int codeAt, int nameAt, int valueAt, String market) {
        List<Quote> out = new ArrayList<>();
        for (List<Object> r : data(table)) {
            if (r.size() <= valueAt) {
                continue;
            }
            String code = str(r.get(codeAt)).strip();
            String name = str(r.get(nameAt)).strip();
            if (!ORDINARY.matcher(code).matches() || name.endsWith("-DR")) {
                continue;
            }
            Long value = number(r.get(valueAt));
            if (value != null) {
                out.add(new Quote(code, name, market, value));
            }
        }
        if (out.size() < MIN_ORDINARY) {
            return Parsed.bad("普通股只有 " + out.size() + " 檔，回應可能不完整");
        }
        return Parsed.ok(out);
    }

    private static String checkFields(Map<String, Object> table, Map<Integer, String> want) {
        List<String> fields = ((List<?>) table.getOrDefault("fields", List.of())).stream()
                .map(f -> str(f).strip()).toList();
        for (var e : want.entrySet()) {
            if (e.getKey() >= fields.size() || !fields.get(e.getKey()).equals(e.getValue())) {
                return "欄位不符：第 " + e.getKey() + " 欄應為「" + e.getValue() + "」，實際 " + fields;
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> tables(Map<String, Object> payload) {
        Object t = payload.get("tables");
        return t instanceof List<?> list ? (List<Map<String, Object>>) list : List.of();
    }

    @SuppressWarnings("unchecked")
    private static List<List<Object>> data(Map<String, Object> table) {
        Object d = table.get("data");
        return d instanceof List<?> list ? (List<List<Object>>) list : List.of();
    }

    /** "1,234,567" → 1234567；"--"、空白 → null */
    static Long number(Object v) {
        String s = str(v).replace(",", "").strip();
        if (s.isEmpty() || !s.matches("-?\\d+(\\.\\d+)?")) {
            return null;
        }
        return Math.round(Double.parseDouble(s));
    }

    private static String str(Object v) {
        return v == null ? "" : v.toString();
    }

    private static String compact(LocalDate d) {
        return d.getYear() + two(d.getMonthValue()) + two(d.getDayOfMonth());
    }

    private static String rocSlash(LocalDate d) {
        return (d.getYear() - 1911) + "/" + two(d.getMonthValue()) + "/" + two(d.getDayOfMonth());
    }

    private static String two(int n) {
        return n < 10 ? "0" + n : String.valueOf(n);
    }
}
