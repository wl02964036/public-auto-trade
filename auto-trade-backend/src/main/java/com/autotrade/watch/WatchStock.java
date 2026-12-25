package com.autotrade.watch;

import java.time.Instant;

/** 追蹤清單的一檔股票（名稱等資料來自 stock_info，尚未抓到時為 null） */
public record WatchStock(
        String stockId,
        String stockName,
        String market,
        String industry,
        WatchTier tier,
        String note,
        Instant createdAt) {
}
