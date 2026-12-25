package com.autotrade.screen;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.autotrade.screen.OfficialQuotes.Parsed;
import com.autotrade.screen.OfficialQuotes.Quote;

class OfficialQuotesTests {

    private static final LocalDate DAY = LocalDate.of(2026, 10, 13);

    @Test
    void twseKeepsOrdinaryStocksOnly() {
        Parsed p = OfficialQuotes.parseTwse(OfficialFixtures.twse(DAY, 9_000_000_000L), DAY);
        assertThat(p.valid()).isTrue();
        assertThat(p.quotes()).hasSize(600); // 不含 ETF、DR、沒成交金額的列
        assertThat(p.quotes()).extracting(Quote::stockId).doesNotContain("0050", "9103", "1999");
        assertThat(p.quotes().get(0)).isEqualTo(new Quote("1000", "上市0", "twse", 9_000_000_000L));
    }

    @Test
    void twseRejectsWrongDateOrFields() {
        assertThat(OfficialQuotes.parseTwse(OfficialFixtures.twse(DAY, 1_000_000_000L), DAY.plusDays(1)).valid())
                .isFalse();

        Map<String, Object> payload = OfficialFixtures.twse(DAY, 1_000_000_000L);
        @SuppressWarnings("unchecked")
        Map<String, Object> table = ((List<Map<String, Object>>) payload.get("tables")).get(1);
        table.put("fields", List.of("證券代號", "證券名稱", "成交股數", "成交筆數", "成交量"));
        Parsed p = OfficialQuotes.parseTwse(payload, DAY);
        assertThat(p.valid()).isFalse();
        assertThat(p.noData()).isFalse();
        assertThat(p.problem()).contains("欄位不符");
    }

    @Test
    void twseNoDataIsNotAnError() {
        Parsed p = OfficialQuotes.parseTwse(OfficialFixtures.twseNoData(), DAY);
        assertThat(p.valid()).isFalse();
        assertThat(p.noData()).isTrue();
    }

    @Test
    void tpexChecksBothDates() {
        assertThat(OfficialQuotes.parseTpex(OfficialFixtures.tpex(DAY, 1_000_000_000L), DAY).quotes()).hasSize(600);
        assertThat(OfficialQuotes.parseTpex(OfficialFixtures.tpex(DAY, 1_000_000_000L), DAY.minusDays(1)).valid())
                .isFalse();
    }

    @Test
    void truncatedResponsesAreRejected() {
        Map<String, Object> payload = OfficialFixtures.tpex(DAY, 1_000_000_000L);
        @SuppressWarnings("unchecked")
        Map<String, Object> table = ((List<Map<String, Object>>) payload.get("tables")).get(0);
        table.put("data", ((List<?>) table.get("data")).subList(0, 100));
        assertThat(OfficialQuotes.parseTpex(payload, DAY).problem()).contains("回應可能不完整");
    }

    @Test
    void topMergesBothMarketsByTradeValue() {
        List<Quote> twse = List.of(new Quote("2330", "台積電", "twse", 500), new Quote("2317", "鴻海", "twse", 300));
        List<Quote> tpex = List.of(new Quote("6488", "環球晶", "tpex", 400), new Quote("5347", "世界", "tpex", 300));
        assertThat(OfficialQuotes.top(twse, tpex, 3)).extracting(Quote::stockId)
                .containsExactly("2330", "6488", "2317"); // 同額依代號
    }

    @Test
    void numbersIgnoreThousandSeparators() {
        assertThat(OfficialQuotes.number("1,234,567")).isEqualTo(1_234_567L);
        assertThat(OfficialQuotes.number("--")).isNull();
        assertThat(OfficialQuotes.number(" ")).isNull();
    }

    @Test
    void urlsUseTheFormatsEachEndpointExpects() {
        assertThat(OfficialQuotes.twseUrl(DAY)).contains("date=20261013").contains("type=ALLBUT0999");
        assertThat(OfficialQuotes.tpexUrl(DAY)).contains("date=115/10/13").contains("type=EW");
    }
}
