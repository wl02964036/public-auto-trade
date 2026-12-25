package com.autotrade.screen;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 測試用的官方回應，格式依 2026-10-13 從 GitHub Actions 實測的回應：
 * 證交所 MI_INDEX（stat=OK、date=20261013、表格標題「115年10月13日 每日收盤行情(全部(不含權證、牛熊證、可展延牛熊證))」）、
 * 櫃買 otc（date=20261013、表格 date=115/10/13、標題「上櫃股票每日收盤行情(不含定價)」）。
 */
final class OfficialFixtures {

    static final List<String> TWSE_FIELDS = List.of("證券代號", "證券名稱", "成交股數", "成交筆數", "成交金額", "開盤價",
            "最高價", "最低價", "收盤價", "漲跌(+/-)", "漲跌價差", "最後揭示買價");
    static final List<String> TPEX_FIELDS = List.of("代號", "名稱", "收盤", "漲跌", "開盤", "最高", "最低", "成交股數",
            "成交金額(元)", "成交筆數", "最後買價", "最後買量<br>(張數)");

    private OfficialFixtures() {
    }

    /** 證交所一天：600 檔普通股（代號 1000 起，成交金額遞減）+ ETF + DR + 金額空白的一列 */
    static Map<String, Object> twse(LocalDate day, long topValue) {
        List<List<Object>> rows = new ArrayList<>();
        rows.add(twseRow("0050", "元大台灣50", "99,999,999,999"));
        rows.add(twseRow("9103", "美德醫-DR", "99,999,999,998"));
        rows.add(twseRow("1999", "沒成交", "--"));
        for (int i = 0; i < 600; i++) {
            rows.add(twseRow(String.valueOf(1000 + i), "上市" + i, String.format("%,d", topValue - i * 1_000L)));
        }
        String roc = (day.getYear() - 1911) + "年" + two(day.getMonthValue()) + "月" + two(day.getDayOfMonth()) + "日";
        Map<String, Object> stats = Map.of("title", roc + " 大盤統計資訊", "fields", List.of("指數"), "data", List.of());
        Map<String, Object> quotes = new HashMap<>();
        quotes.put("title", roc + " 每日收盤行情(全部(不含權證、牛熊證、可展延牛熊證))");
        quotes.put("fields", TWSE_FIELDS);
        quotes.put("data", rows);
        return new HashMap<>(Map.of("stat", "OK", "date", compact(day), "tables", List.of(stats, quotes)));
    }

    /** 櫃買一天：600 檔普通股（代號 5000 起） */
    static Map<String, Object> tpex(LocalDate day, long topValue) {
        List<List<Object>> rows = new ArrayList<>();
        rows.add(tpexRow("00679B", "元大美債20年", "9,999,999,999"));
        for (int i = 0; i < 600; i++) {
            rows.add(tpexRow(String.valueOf(5000 + i), "上櫃" + i, String.format("%,d", topValue - i * 1_000L)));
        }
        String roc = (day.getYear() - 1911) + "/" + two(day.getMonthValue()) + "/" + two(day.getDayOfMonth());
        Map<String, Object> table = new HashMap<>();
        table.put("title", "上櫃股票每日收盤行情(不含定價)");
        table.put("date", roc);
        table.put("fields", TPEX_FIELDS);
        table.put("data", rows);
        return new HashMap<>(Map.of("date", compact(day), "tables", List.of(table)));
    }

    static Map<String, Object> twseNoData() {
        return new HashMap<>(Map.of("stat", "很抱歉，沒有符合條件的資料!"));
    }

    private static List<Object> twseRow(String code, String name, String value) {
        return new ArrayList<>(List.of(code, name, "1,000", "10", value, "1", "1", "1", "1", "+", "0", "1"));
    }

    private static List<Object> tpexRow(String code, String name, String value) {
        return new ArrayList<>(List.of(code, name, "1", "0", "1", "1", "1", "1,000", value, "10", "1", "1"));
    }

    static String compact(LocalDate d) {
        return d.getYear() + two(d.getMonthValue()) + two(d.getDayOfMonth());
    }

    private static String two(int n) {
        return n < 10 ? "0" + n : String.valueOf(n);
    }
}
