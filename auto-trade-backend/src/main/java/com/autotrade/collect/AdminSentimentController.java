package com.autotrade.collect;

import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 市場情緒（管理員專用：小台與外資部位是用管理員 FinMind token 收的） */
@RestController
@RequestMapping("/api/admin/sentiment")
public class AdminSentimentController {

    private final JdbcTemplate jdbc;

    public AdminSentimentController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 最近 60 個交易日（舊到新）。散戶多空比 = （法人空方 − 法人多方）÷ 全部未平倉：
     * 每一口都有多空兩邊，扣掉三大法人剩下的就當作散戶。正數 = 散戶偏多。
     */
    @GetMapping
    public List<Map<String, Object>> list() {
        return jdbc.queryForList("""
                SELECT to_char(s.trade_date, 'YYYY-MM-DD') AS date, s.pc_volume_ratio AS "pcVolume",
                       s.pc_oi_ratio AS "pcOi",
                       round((s.mtx_inst_short - s.mtx_inst_long) * 100.0 / nullif(s.mtx_oi, 0), 2) AS "retail",
                       (SELECT sum(f.long_oi - f.short_oi) FROM futures_institutional f
                        WHERE f.trade_date = s.trade_date AND f.investor LIKE '外資%') AS "foreignNetOi"
                FROM (SELECT * FROM market_sentiment ORDER BY trade_date DESC LIMIT 60) s ORDER BY s.trade_date
                """);
    }
}
