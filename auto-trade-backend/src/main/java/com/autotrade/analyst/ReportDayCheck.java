package com.autotrade.analyst;

import java.sql.Date;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 今天要不要寫盤前／盤後報告。
 * <p>
 * 排程是「週一到週五」，但遇到國定假日或颱風假，台股沒開盤：照寫的話，盤後報告的基準日還是前一個交易日，
 * 會把那天已經發布的盤後報告標成「已被取代」（判斷不計分）；盤前報告也會互相取代。所以：
 * <ul>
 * <li>交易日曆說今天休市（國定假日）→ 盤前、盤後都不寫</li>
 * <li>盤後：今天沒有加權指數收盤資料 → 不寫（颱風假這種臨時休市，交易日曆不會即時更新；也可能是資料還沒進來）</li>
 * </ul>
 * 盤前報告在颱風假當天早上沒辦法從資料判斷（還沒有今天的資料），照常寫，下一個交易日的盤前報告會取代它。
 */
@Component
public class ReportDayCheck {

    static final ZoneId TAIPEI = ZoneId.of("Asia/Taipei");

    private final JdbcTemplate jdbc;

    public ReportDayCheck(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** @param kind POSTMARKET 或 PREMARKET（其他種類一律不跳過） */
    public Optional<String> skipReason(String kind) {
        return skipReason(kind, LocalDate.now(TAIPEI));
    }

    Optional<String> skipReason(String kind, LocalDate today) {
        if (!"POSTMARKET".equals(kind) && !"PREMARKET".equals(kind)) {
            return Optional.empty();
        }
        Date lastCalendar = jdbc.queryForObject("SELECT max(trade_date) FROM trading_day", Date.class);
        if (lastCalendar != null && !lastCalendar.toLocalDate().isBefore(today)) {
            Integer open = jdbc.queryForObject("SELECT count(*) FROM trading_day WHERE trade_date = ?", Integer.class,
                    Date.valueOf(today));
            if (open == null || open == 0) {
                return Optional.of("今天休市（交易日曆），不寫報告");
            }
        }
        if ("POSTMARKET".equals(kind)) {
            Date latest = jdbc.queryForObject("SELECT max(trade_date) FROM index_daily WHERE index_id = 'TAIEX'",
                    Date.class);
            if (latest == null || latest.toLocalDate().isBefore(today)) {
                return Optional.of("今天沒有加權指數收盤資料（颱風假等臨時休市，或資料還沒進來；最新是 "
                        + (latest == null ? "無" : latest.toLocalDate()) + "），不寫盤後報告");
            }
        }
        return Optional.empty();
    }
}
