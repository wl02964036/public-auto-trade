package com.autotrade.mystock;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** 自選股相關的資料型別（只放本人的資料） */
public final class MyStockModels {

    private MyStockModels() {
    }

    public enum LotKind {
        /** 一般買賣 */
        NORMAL,
        /** 定期定額 */
        DCA
    }

    public enum Side {
        BUY, SELL
    }

    public enum TradeStatus {
        /** 定期定額預填的估算，確認後才計入持股 */
        PENDING,
        CONFIRMED
    }

    /** 一筆持股：股數與買進實付總成本（成交金額＋手續費） */
    public record Lot(LotKind kind, long shares, BigDecimal cost) {
    }

    public record DcaPlan(int amount, int dayOfMonth) {
    }

    /** 一檔自選股與它的持股、定期定額規則 */
    public record UserStock(String stockId, String note, Instant createdAt, List<Lot> lots, DcaPlan dca) {
    }

    public record Trade(long id, String stockId, LotKind kind, Side side, LocalDate tradeDate, long shares,
            long amount, int fee, int tax, TradeStatus status, String planPeriod, BigDecimal realized,
            Instant createdAt) {
    }

    /** 券商費用設定；broker 目前有 CATHAY（國泰）與 CUSTOM（自訂） */
    public record Broker(String broker, BigDecimal feeDiscount, int minFee) {
    }

    /** 一次除權息：估算（PENDING）或已入帳（CONFIRMED） */
    public record Dividend(long id, String stockId, LocalDate exDate, LocalDate payDate, long sharesHeld,
            BigDecimal cashPerShare, BigDecimal stockPerShare, long cashAmount, long stockShares, LotKind lotKind,
            TradeStatus status, Instant createdAt) {
    }
}
