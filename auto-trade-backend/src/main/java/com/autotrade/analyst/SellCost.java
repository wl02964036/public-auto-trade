package com.autotrade.analyst;

/**
 * 賣出費用與現值（跟前端 core/mystock/fees.ts 同一套規則，跟券商 App 的現值一致）：
 * 手續費 = 成交金額 × 0.1425% × 折扣，無條件捨去，最低 minFee 元；
 * 證交稅：個股 0.3%、ETF 0.1%、債券 ETF 免稅，無條件捨去；成交金額 = 股數 × 價格，無條件捨去。
 */
public final class SellCost {

    public static final double FEE_RATE = 0.001425;
    private static final double EPS = 1e-9;

    private SellCost() {
    }

    public static double taxRate(String stockId) {
        if (stockId.matches("00\\d+B")) {
            return 0;
        }
        return stockId.startsWith("00") ? 0.001 : 0.003;
    }

    public static long amount(long shares, double price) {
        return (long) Math.floor(shares * price + EPS);
    }

    public static long fee(long amount, double discount, int minFee) {
        if (amount <= 0) {
            return 0;
        }
        return Math.max(minFee, (long) Math.floor(amount * FEE_RATE * discount + EPS));
    }

    public static long tax(long amount, String stockId) {
        return amount <= 0 ? 0 : (long) Math.floor(amount * taxRate(stockId) + EPS);
    }

    /** 現值 = 市值 − 賣出手續費 − 證交稅 */
    public static long netValue(String stockId, long shares, double price, double discount, int minFee) {
        long a = amount(shares, price);
        return a - fee(a, discount, minFee) - tax(a, stockId);
    }
}
