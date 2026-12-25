package com.autotrade.finmind;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Map;

/**
 * 讀取 FinMind 資料列的工具。
 * 欄位不存在或型別不對時丟 IllegalArgumentException，呼叫端會把這一列當成「驗證失敗」跳過。
 * 原則：寧可不寫，也不寫錯。
 */
public final class Rows {

    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private Rows() {
    }

    public static String str(Map<String, Object> row, String key) {
        Object v = require(row, key);
        return v.toString();
    }

    public static LocalDate date(Map<String, Object> row, String key) {
        return LocalDate.parse(str(row, key));
    }

    public static LocalDateTime dateTime(Map<String, Object> row, String key) {
        String raw = str(row, key);
        return raw.length() == 10 ? LocalDate.parse(raw).atStartOfDay() : LocalDateTime.parse(raw, DATE_TIME);
    }

    public static BigDecimal decimal(Map<String, Object> row, String key) {
        Object v = require(row, key);
        if (v instanceof Number n) {
            return new BigDecimal(n.toString());
        }
        throw new IllegalArgumentException(key + " 不是數字：" + v);
    }

    public static long whole(Map<String, Object> row, String key) {
        BigDecimal d = decimal(row, key);
        try {
            return d.longValueExact();
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException(key + " 不是整數：" + d);
        }
    }

    /** 允許欄位不存在或為空字串 */
    public static String optionalStr(Map<String, Object> row, String key) {
        Object v = row.get(key);
        if (v == null) {
            return null;
        }
        String s = v.toString().trim();
        return s.isEmpty() ? null : s;
    }

    private static Object require(Map<String, Object> row, String key) {
        if (!row.containsKey(key) || row.get(key) == null) {
            throw new IllegalArgumentException("缺少欄位 " + key);
        }
        return row.get(key);
    }
}
