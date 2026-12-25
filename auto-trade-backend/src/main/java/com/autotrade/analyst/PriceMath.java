package com.autotrade.analyst;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 台股價格規則（純計算）：升降單位、漲停價、跌停價。
 * <p>
 * 升降單位：股票 &lt;10 0.01、&lt;50 0.05、&lt;100 0.1、&lt;500 0.5、&lt;1000 1、其餘 5；ETF &lt;50 0.01、其餘 0.05。
 * 漲停 = 參考價 × 1.1 依該價位升降單位無條件捨去；跌停 = 參考價 × 0.9 無條件進位（漲跌幅不超過 10%）。
 * 捨入後跨進另一個價位時，改用新價位的升降單位再算一次（【台股專業投資研究】screen.py 的做法，
 * 2026-09-29 對 TPEx「次日跌停價」872 檔中 867 檔一致，其餘為新上市無漲跌幅、ETN、除權息）。
 */
public final class PriceMath {

    private PriceMath() {
    }

    /** ETF：代號 00 開頭 */
    public static boolean isEtf(String stockId) {
        return stockId != null && stockId.startsWith("00");
    }

    public static BigDecimal tick(BigDecimal price, boolean etf) {
        if (etf) {
            return price.compareTo(BigDecimal.valueOf(50)) < 0 ? new BigDecimal("0.01") : new BigDecimal("0.05");
        }
        String[][] steps = { { "10", "0.01" }, { "50", "0.05" }, { "100", "0.1" }, { "500", "0.5" },
                { "1000", "1" } };
        for (String[] s : steps) {
            if (price.compareTo(new BigDecimal(s[0])) < 0) {
                return new BigDecimal(s[1]);
            }
        }
        return new BigDecimal("5");
    }

    public static BigDecimal limitUp(BigDecimal reference, boolean etf) {
        return limit(reference.multiply(new BigDecimal("1.1")), etf, RoundingMode.FLOOR);
    }

    public static BigDecimal limitDown(BigDecimal reference, boolean etf) {
        return limit(reference.multiply(new BigDecimal("0.9")), etf, RoundingMode.CEILING);
    }

    private static BigDecimal limit(BigDecimal raw, boolean etf, RoundingMode mode) {
        BigDecimal t = tick(raw, etf);
        BigDecimal price = raw.divide(t, 0, mode).multiply(t);
        BigDecimal t2 = tick(price, etf);
        if (t2.compareTo(t) != 0) {
            price = raw.divide(t2, 0, mode).multiply(t2);
        }
        return price.stripTrailingZeros();
    }

    /** 把價格對齊升降單位（向下），委託價用 */
    public static BigDecimal floorToTick(BigDecimal price, boolean etf) {
        BigDecimal t = tick(price, etf);
        return price.divide(t, 0, RoundingMode.FLOOR).multiply(t).stripTrailingZeros();
    }

    public static double limitUp(double reference, boolean etf) {
        return limitUp(BigDecimal.valueOf(reference), etf).doubleValue();
    }

    public static double limitDown(double reference, boolean etf) {
        return limitDown(BigDecimal.valueOf(reference), etf).doubleValue();
    }
}
