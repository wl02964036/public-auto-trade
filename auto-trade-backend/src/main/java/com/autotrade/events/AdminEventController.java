package com.autotrade.events;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * 行事曆（管理員專用：除權息資料是用管理員 FinMind token 收的）。
 * 每筆標上跟管理員的關係：held（持股，附股數）、mine（我的股票）、watch（追蹤清單）。
 */
@RestController
@RequestMapping("/api/admin/events")
public class AdminEventController {

    static final int MAX_DAYS = 400;

    private final EventRepository events;
    private final JdbcTemplate jdbc;

    public AdminEventController(EventRepository events, JdbcTemplate jdbc) {
        this.events = events;
        this.jdbc = jdbc;
    }

    @GetMapping
    public Map<String, Object> list(@AuthenticationPrincipal Jwt jwt,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Taipei"));
        LocalDate f = from == null ? today.withDayOfMonth(1) : from;
        LocalDate t = to == null ? today.plusMonths(3) : to;
        if (t.isBefore(f) || f.plusDays(MAX_DAYS).isBefore(t)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "期間要在 " + MAX_DAYS + " 天內");
        }
        long user = Long.parseLong(jwt.getSubject());
        Map<String, Long> held = new HashMap<>();
        jdbc.query("SELECT stock_id, sum(shares) AS shares FROM user_lot WHERE user_id = ? GROUP BY stock_id",
                (org.springframework.jdbc.core.RowCallbackHandler) rs -> held.put(rs.getString("stock_id"),
                        rs.getLong("shares")),
                user);
        Set<String> mine = Set.copyOf(
                jdbc.queryForList("SELECT stock_id FROM user_stock WHERE user_id = ? AND archived_at IS NULL", String.class, user));
        Set<String> watch = Set.copyOf(jdbc.queryForList("SELECT stock_id FROM watch_stock", String.class));
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> e : events.between(f, t)) {
            Map<String, Object> m = new LinkedHashMap<>(e);
            Object id = e.get("stockId");
            if (id != null) {
                Long shares = held.get(id.toString());
                m.put("held", shares != null);
                if (shares != null) {
                    m.put("shares", shares);
                }
                m.put("mine", mine.contains(id.toString()));
                m.put("watch", watch.contains(id.toString()));
            }
            out.add(m);
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("from", f.toString());
        res.put("to", t.toString());
        res.put("updatedAt", jdbc.queryForObject(
                "SELECT to_char(max(updated_at) AT TIME ZONE 'Asia/Taipei', 'YYYY-MM-DD HH24:MI') FROM market_event",
                String.class));
        res.put("events", out);
        return res;
    }
}
