package com.autotrade.events;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.MonthDay;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.boot.json.JsonParserFactory;

/** 不用上網就知道的事件：法規期限、休市，以及官方公布、每年手動更新的總經時程（resources/events/macro-events.json） */
public final class EventRules {

    private EventRules() {
    }

    private static final String RULE = "法規";

    /** 月營收：上市櫃公司每月 10 日前公布上個月營收（證交法施行細則；遇假日不順延） */
    public static List<MarketEvent> revenue(LocalDate today, int months) {
        List<MarketEvent> out = new ArrayList<>();
        LocalDate d = today.withDayOfMonth(10);
        if (d.isBefore(today)) {
            d = d.plusMonths(1);
        }
        for (int i = 0; i < months; i++, d = d.plusMonths(1)) {
            int month = d.minusMonths(1).getMonthValue();
            out.add(new MarketEvent(d, MarketEvent.REVENUE, "", "月營收公布截止（" + month + " 月營收）",
                    "上市櫃公司每月 10 日前公布上個月營收；多數公司在 5～10 日陸續公布", null, null, RULE, null));
        }
        return out;
    }

    /** 財報公布期限（一般上市櫃公司）：Q1 5/15、Q2 8/14、Q3 11/14、年報 3/31 */
    public static List<MarketEvent> financial(LocalDate today, LocalDate until) {
        record Deadline(MonthDay day, String what) {
        }
        List<Deadline> deadlines = List.of(new Deadline(MonthDay.of(3, 31), "去年年報"),
                new Deadline(MonthDay.of(5, 15), "第一季財報"), new Deadline(MonthDay.of(8, 14), "第二季財報"),
                new Deadline(MonthDay.of(11, 14), "第三季財報"));
        List<MarketEvent> out = new ArrayList<>();
        for (int y = today.getYear(); y <= until.getYear(); y++) {
            for (Deadline dl : deadlines) {
                LocalDate d = dl.day().atYear(y);
                if (!d.isBefore(today) && !d.isAfter(until)) {
                    out.add(new MarketEvent(d, MarketEvent.FINANCIAL, "", dl.what() + "公布截止",
                            "一般上市櫃公司的法定期限（金融業、KY 公司可能不同）；多數公司在截止前一兩週公布", null, null,
                            RULE, null));
                }
            }
        }
        return out;
    }

    /**
     * 休市：today～交易日曆最後一天之間，不在交易日曆裡的平日。
     * 交易日曆只到今天（還沒有未來的日曆）就不產生。
     */
    public static List<MarketEvent> holidays(LocalDate today, Collection<LocalDate> tradingDays) {
        List<MarketEvent> out = new ArrayList<>();
        LocalDate last = tradingDays.stream().max(LocalDate::compareTo).orElse(null);
        if (last == null || !last.isAfter(today)) {
            return out;
        }
        Set<LocalDate> days = Set.copyOf(tradingDays);
        for (LocalDate d = today; d.isBefore(last); d = d.plusDays(1)) {
            if (d.getDayOfWeek() != DayOfWeek.SATURDAY && d.getDayOfWeek() != DayOfWeek.SUNDAY && !days.contains(d)) {
                out.add(new MarketEvent(d, MarketEvent.HOLIDAY, "", "台股休市", null, null, null, "交易日曆", null));
            }
        }
        return out;
    }

    /** 總經時程（官方公布，見 macro-events.json 的 sources） */
    @SuppressWarnings("unchecked")
    public static List<MarketEvent> macro(String json) {
        Map<String, Object> root = JsonParserFactory.getJsonParser().parseMap(json);
        Map<String, Object> sources = (Map<String, Object>) root.getOrDefault("sources", Map.of());
        List<MarketEvent> out = new ArrayList<>();
        for (Object o : (List<Object>) root.get("events")) {
            Map<String, Object> e = (Map<String, Object>) o;
            String kind = (String) e.get("kind");
            Object url = sources.get(kind);
            out.add(new MarketEvent(LocalDate.parse((String) e.get("date")), kind, "", (String) e.get("title"),
                    (String) e.get("detail"), null, (String) e.get("time"), "官方時程", url == null ? null : url.toString()));
        }
        return out;
    }

    /**
     * FinMind TaiwanStockDividend 的一列 → 除息、除權、現金股利發放。
     * 現金股利 = 盈餘配息＋法定公積；股票股利（元）÷ 面額 10 = 每股配幾股。日期是空字串（還沒定）的不算。
     */
    public static List<MarketEvent> dividend(String stockId, Map<String, Object> row) {
        BigDecimal cash = num(row, "CashEarningsDistribution").add(num(row, "CashStatutorySurplus"));
        BigDecimal stock = num(row, "StockEarningsDistribution").add(num(row, "StockStatutorySurplus"));
        LocalDate cashDate = date(row, "CashExDividendTradingDate");
        LocalDate stockDate = date(row, "StockExDividendTradingDate");
        LocalDate payDate = date(row, "CashDividendPaymentDate");
        List<MarketEvent> out = new ArrayList<>();
        String src = "FinMind";
        if (cash.signum() > 0 && cashDate != null) {
            String detail = "每股現金股利 " + plain(cash) + " 元" + (payDate == null ? "" : "，" + md(payDate) + " 發放");
            out.add(new MarketEvent(cashDate, MarketEvent.EX_DIVIDEND, stockId, "除息", detail, cash, null, src, null));
            if (payDate != null) {
                out.add(new MarketEvent(payDate, MarketEvent.DIV_PAY, stockId, "現金股利發放",
                        "每股 " + plain(cash) + " 元（" + md(cashDate) + " 除息）", cash, null, src, null));
            }
        }
        if (stock.signum() > 0 && stockDate != null) {
            BigDecimal perShare = stock.divide(BigDecimal.TEN, 6, RoundingMode.HALF_UP).stripTrailingZeros();
            out.add(new MarketEvent(stockDate, MarketEvent.EX_RIGHT, stockId, "除權",
                    "股票股利 " + plain(stock) + " 元（每千股配 " + plain(perShare.multiply(BigDecimal.valueOf(1000)))
                            + " 股）",
                    perShare, null, src, null));
        }
        return out;
    }

    /** 法說會 → 事件（跨日的寫在第一天） */
    public static MarketEvent conference(MopsConferences.Conference c) {
        StringBuilder detail = new StringBuilder();
        if (!c.end().equals(c.start())) {
            detail.append(md(c.start())).append("～").append(md(c.end())).append("；");
        }
        if (c.place() != null && !c.place().isBlank()) {
            detail.append("地點：").append(c.place()).append("；");
        }
        if (c.summary() != null && !c.summary().isBlank()) {
            detail.append(c.summary());
        }
        String d = detail.toString().replaceAll("；$", "");
        return new MarketEvent(c.start(), MarketEvent.CONFERENCE, c.stockId(), "法說會", d.isEmpty() ? null : d, null,
                c.time() == null || c.time().isBlank() ? null : c.time(), "公開資訊觀測站", MopsConferences.PAGE_URL);
    }

    private static BigDecimal num(Map<String, Object> row, String key) {
        Object v = row.get(key);
        if (v instanceof Number n) {
            return new BigDecimal(n.toString());
        }
        if (v instanceof String s && !s.isBlank()) {
            try {
                return new BigDecimal(s.trim());
            } catch (NumberFormatException e) {
                return BigDecimal.ZERO;
            }
        }
        return BigDecimal.ZERO;
    }

    private static LocalDate date(Map<String, Object> row, String key) {
        Object v = row.get(key);
        if (v == null) {
            return null;
        }
        String s = v.toString().trim();
        if (s.length() < 10) {
            return null;
        }
        try {
            return LocalDate.parse(s.substring(0, 10));
        } catch (java.time.DateTimeException e) {
            return null;
        }
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }

    private static String md(LocalDate d) {
        return d.getMonthValue() + "/" + d.getDayOfMonth();
    }
}
