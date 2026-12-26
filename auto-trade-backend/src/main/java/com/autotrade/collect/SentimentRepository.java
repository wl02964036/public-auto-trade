package com.autotrade.collect;

import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** 市場情緒指標（大盤頁與多空辯論用；原本 AI 的資料包不讀） */
@Repository
public class SentimentRepository {

    private final JdbcTemplate jdbc;

    public SentimentRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 最近幾個交易日（舊到新）。散戶多空比 = （法人空方 − 法人多方）÷ 全部未平倉：
     * 每一口都有多空兩邊，扣掉三大法人剩下的就當作散戶。正數 = 散戶偏多。
     */
    public List<Map<String, Object>> latest(int days) {
        return jdbc.queryForList("""
                SELECT to_char(s.trade_date, 'YYYY-MM-DD') AS date, s.pc_volume_ratio AS "pcVolume",
                       s.pc_oi_ratio AS "pcOi",
                       round((s.mtx_inst_short - s.mtx_inst_long) * 100.0 / nullif(s.mtx_oi, 0), 2) AS "retail",
                       (SELECT sum(f.long_oi - f.short_oi) FROM futures_institutional f
                        WHERE f.trade_date = s.trade_date AND f.investor LIKE '外資%') AS "foreignNetOi"
                FROM (SELECT * FROM market_sentiment ORDER BY trade_date DESC LIMIT ?) s ORDER BY s.trade_date
                """, days);
    }
}
