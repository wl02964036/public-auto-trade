package com.autotrade.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

class EventRulesTests {

    @Test
    void dividendRowBecomesExDividendPaymentAndExRight() {
        Map<String, Object> row = new HashMap<>();
        row.put("stock_id", "2330");
        row.put("CashEarningsDistribution", 4.5);
        row.put("CashStatutorySurplus", 0.5);
        row.put("StockEarningsDistribution", 0.0);
        row.put("StockStatutorySurplus", 1.0); // 1 元 = 每股配 0.1 股
        row.put("CashExDividendTradingDate", "2026-12-17");
        row.put("StockExDividendTradingDate", "2026-12-18");
        row.put("CashDividendPaymentDate", "2027-01-08");
        List<MarketEvent> out = EventRules.dividend("2330", row);
        assertThat(out).extracting(MarketEvent::kind).containsExactly(MarketEvent.EX_DIVIDEND, MarketEvent.DIV_PAY,
                MarketEvent.EX_RIGHT);
        assertThat(out.get(0).amount()).isEqualByComparingTo("5.0");
        assertThat(out.get(0).date()).isEqualTo(LocalDate.of(2026, 12, 17));
        assertThat(out.get(0).detail()).contains("每股現金股利 5 元").contains("1/8 發放");
        assertThat(out.get(1).date()).isEqualTo(LocalDate.of(2027, 1, 8));
        assertThat(out.get(2).amount()).isEqualByComparingTo(new BigDecimal("0.1"));
        assertThat(out.get(2).detail()).contains("每千股配 100 股");
    }

    @Test
    void undecidedDatesAreSkipped() {
        Map<String, Object> row = new HashMap<>();
        row.put("CashEarningsDistribution", 3);
        row.put("CashExDividendTradingDate", "");
        row.put("CashDividendPaymentDate", "");
        assertThat(EventRules.dividend("2330", row)).isEmpty();
    }

    @Test
    void revenueDeadlineIsThe10thAndFinancialDeadlinesFollowTheLaw() {
        List<MarketEvent> rev = EventRules.revenue(LocalDate.of(2026, 10, 17), 3);
        assertThat(rev).extracting(MarketEvent::date).containsExactly(LocalDate.of(2026, 11, 10),
                LocalDate.of(2026, 12, 10), LocalDate.of(2027, 1, 10));
        assertThat(rev.get(0).title()).contains("10 月營收");
        assertThat(rev.get(2).title()).contains("12 月營收");
        assertThat(EventRules.revenue(LocalDate.of(2026, 10, 10), 1).get(0).date()).isEqualTo(LocalDate.of(2026, 10, 10));

        List<MarketEvent> fin = EventRules.financial(LocalDate.of(2026, 10, 17), LocalDate.of(2027, 10, 17));
        assertThat(fin).extracting(MarketEvent::date).containsExactly(LocalDate.of(2026, 11, 14),
                LocalDate.of(2027, 3, 31), LocalDate.of(2027, 5, 15), LocalDate.of(2027, 8, 14));
    }

    @Test
    void holidaysAreWeekdaysMissingFromTheTradingCalendar() {
        LocalDate mon = LocalDate.of(2026, 10, 19);
        // 一、二、四、五、下週一有開盤；週三休市
        List<LocalDate> days = List.of(mon, mon.plusDays(1), mon.plusDays(3), mon.plusDays(4), mon.plusDays(7));
        assertThat(EventRules.holidays(mon, days)).extracting(MarketEvent::date).containsExactly(mon.plusDays(2));
        // 日曆只到今天：不知道未來，不產生
        assertThat(EventRules.holidays(mon, List.of(mon))).isEmpty();
    }

    @Test
    void macroScheduleFileIsValid() throws Exception {
        String json;
        try (InputStream in = new ClassPathResource("events/macro-events.json").getInputStream()) {
            json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        List<MarketEvent> macro = EventRules.macro(json);
        assertThat(macro).isNotEmpty();
        assertThat(macro).extracting(MarketEvent::kind).containsOnly(MarketEvent.FOMC, MarketEvent.US_CPI,
                MarketEvent.CBC, MarketEvent.ELECTION);
        assertThat(macro).allSatisfy(e -> {
            assertThat(e.title()).isNotBlank();
            assertThat(e.url()).startsWith("https://");
        });
        assertThat(Set.copyOf(macro.stream().map(e -> e.date() + e.kind()).toList())).hasSize(macro.size());
    }

    @Test
    void mopsTableIsParsedAndAFormatChangeIsAnError() {
        String html = """
                <html><body><table class='hasBorder'>
                <tr class='tblHead'><th>公司代號</th><th>公司名稱</th><th>召開法人說明會日期</th><th>召開法人說明會時間</th>
                <th>召開法人說明會地點</th><th>法人說明會擇要訊息</th><th>簡報內容</th></tr>
                <tr class='even'><td>2330</td><td>台積電</td><td>115/10/15</td><td>14:00</td><td>台北&nbsp;君悅酒店</td>
                <td>說明本公司 <b>第三季</b> 營運成果</td><td></td></tr>
                <tr class='odd'><td>  6488 </td><td>環球晶</td><td>115/11/03 至 115/11/04</td><td>10:00</td><td>線上</td>
                <td>參加券商論壇</td><td></td></tr>
                <tr><td>合計</td><td></td><td></td><td></td><td></td><td></td></tr>
                </table></body></html>
                """;
        List<MopsConferences.Conference> list = MopsConferences.parse(html);
        assertThat(list).hasSize(2);
        assertThat(list.get(0).stockId()).isEqualTo("2330");
        assertThat(list.get(0).start()).isEqualTo(LocalDate.of(2026, 10, 15));
        assertThat(list.get(0).place()).isEqualTo("台北 君悅酒店");
        assertThat(list.get(0).summary()).isEqualTo("說明本公司 第三季 營運成果");
        assertThat(list.get(1).end()).isEqualTo(LocalDate.of(2026, 11, 4));
        MarketEvent e = EventRules.conference(list.get(1));
        assertThat(e.date()).isEqualTo(LocalDate.of(2026, 11, 3));
        assertThat(e.timeText()).isEqualTo("10:00");
        assertThat(e.detail()).startsWith("11/3～11/4；地點：線上；參加券商論壇");

        assertThatThrownBy(() -> MopsConferences.parse("<html>查詢過於頻繁</html>"))
                .isInstanceOf(IllegalStateException.class);
        // 12 月先查隔年：還沒有任何法說會，觀測站回「查無資料」→ 空清單，不算失敗
        assertThat(MopsConferences.parse("<html><body><div id='div01'><br><h4 align='center'>查無資料</h4></div></body></html>"))
                .isEmpty();
    }

    @Test
    void charsetComesFromHeaderOrMeta() {
        byte[] big5 = "<meta charset=big5>法說會".getBytes(java.nio.charset.Charset.forName("Big5"));
        assertThat(HttpMopsFetcher.decode(big5, "text/html")).contains("法說會");
        byte[] utf8 = "法說會".getBytes(StandardCharsets.UTF_8);
        assertThat(HttpMopsFetcher.decode(utf8, "text/html; charset=UTF-8")).isEqualTo("法說會");
    }
}
