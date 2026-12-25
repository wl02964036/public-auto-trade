package com.autotrade.screen;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;

import com.autotrade.screen.ScreenEngine.Backtest;
import com.autotrade.screen.ScreenEngine.Entry;
import com.autotrade.screen.ScreenEngine.Method;
import com.autotrade.screen.ScreenEngine.Metrics;
import com.autotrade.screen.StockSeries.Bar;

class ScreenEngineTests {

    private static final LocalDate START = LocalDate.of(2025, 1, 1);

    /** n 天的序列，第 k 天收盤 = f(k)，開盤 = 前一天收盤 */
    private static StockSeries series(int n, java.util.function.IntToDoubleFunction f) {
        List<Bar> bars = new ArrayList<>();
        for (int k = 0; k < n; k++) {
            double c = f.applyAsDouble(k);
            double o = k == 0 ? c : f.applyAsDouble(k - 1);
            Double chg = k == 0 ? null : c - f.applyAsDouble(k - 1);
            bars.add(new Bar(START.plusDays(k), o, Math.max(o, c), Math.min(o, c), c, chg));
        }
        return new StockSeries(bars, List.of());
    }

    @Test
    void forwardBuysAtNextOpenAndSellsAtCloseAfterHDays() {
        StockSeries s = series(10, k -> 100 + k); // 每天 +1
        // 第 2 天選出 → 第 3 天開盤 102 買、第 4 天收盤 104 賣（持有 2 天）
        assertThat(ScreenEngine.forward(s, START.plusDays(2), 2)).isCloseTo((104.0 / 102 - 1) * 100, within(1e-9));
        assertThat(ScreenEngine.forward(s, START.plusDays(8), 2)).isNull(); // 後面資料不夠
    }

    @Test
    void metricsFollowTheWorkbookDefinitions() {
        StockSeries s = series(120, k -> 100 + k);
        Metrics m = ScreenEngine.metrics(new Entry("1101", 1, "twse", 1), START.plusDays(119), s, null);
        assertThat(m.ma60()).isCloseTo(100 + (60 + 119) / 2.0, within(1e-9));
        assertThat(m.distQ()).isCloseTo((219 - m.ma60()) / m.ma60() * 100, within(1e-9));
        assertThat(m.slopeQ()).isPositive();
        assertThat(m.changePct()).isPositive();
        assertThat(m.position()).isCloseTo(100, within(1e-9)); // 一路漲，收在區間最高
    }

    @Test
    void momentumSkipsTheLastMonthAndHighIsMeasuredOverAYear() {
        // 每天一根（含週末，方便算日子）：前 300 天從 100 漲到 400，之後一路跌
        StockSeries s = series(400, k -> k < 300 ? 100 + k : 400 - (k - 300));
        LocalDate day = START.plusDays(399);
        Metrics m = ScreenEngine.metrics(new Entry("1101", 1, "twse", 1), day, s, null);
        int base6 = s.floorIndex(day.minusMonths(6));
        assertThat(m.mom6m()).isCloseTo((s.close(399 - ScreenEngine.SKIP_DAYS) / s.close(base6) - 1) * 100,
                within(1e-9));
        assertThat(m.fromHigh()).isCloseTo((301.0 / 400 - 1) * 100, within(1e-9)); // 最後一天收 301

        // 資料不到一年：算不出一年高點
        Metrics young = ScreenEngine.metrics(new Entry("1102", 1, "twse", 1), START.plusDays(200),
                series(201, k -> 100 + k), null);
        assertThat(young.fromHigh()).isNull();
        assertThat(young.mom6m()).isNotNull();
    }

    @Test
    void methodsEAndFSortByMomentumAndClosenessToHigh() {
        Metrics strong = new Metrics("1", 1, "twse", 1, 10.0, 0.0, 9.0, 9.0, 1.0, 0.5, 10.0, 2.0, 40.0, 30.0, -1.0);
        Metrics weak = new Metrics("2", 2, "twse", 1, 10.0, 0.0, 9.0, 9.0, 1.0, 0.5, 10.0, 2.0, 40.0, -5.0, -20.0);
        Metrics unknown = new Metrics("3", 3, "twse", 9, 10.0, 0.0, null, null, null, null, null, null, null);
        assertThat(ScreenEngine.sort(List.of(unknown, weak, strong), Method.E)).extracting(Metrics::stockId)
                .containsExactly("1", "2", "3");
        assertThat(ScreenEngine.sort(List.of(unknown, weak, strong), Method.F)).extracting(Metrics::stockId)
                .containsExactly("1", "2", "3");
    }

    @Test
    void methodAPutsTodaysDecliningStocksFirstAndCloserToMa60First() {
        Metrics up = new Metrics("1", 1, "twse", 300, 10.0, 1.0, 9.0, 9.0, 2.5, 1.0, 5.0, 1.0, 40.0);
        Metrics downFar = new Metrics("2", 2, "twse", 200, 10.0, -1.0, 9.0, 9.0, 8.0, 1.0, 5.0, 1.0, 40.0);
        Metrics downNear = new Metrics("3", 3, "twse", 100, 10.0, -1.0, 9.0, 9.0, 0.4, 1.0, 5.0, 1.0, 40.0);
        Metrics unknown = new Metrics("4", 4, "twse", 999, 10.0, -1.0, null, null, null, null, null, null, null);
        assertThat(ScreenEngine.sort(List.of(up, downFar, downNear, unknown), Method.A))
                .extracting(Metrics::stockId).containsExactly("3", "2", "1", "4");
    }

    @Test
    void methodDDropsOverextendedOrWeakStocks() {
        Metrics ok = new Metrics("1", 1, "twse", 1, 10.0, -1.0, 9.0, 9.0, 1.0, 0.5, 10.0, 2.0, 40.0);
        Metrics hot = new Metrics("2", 2, "twse", 1, 10.0, -1.0, 9.0, 9.0, 1.0, 0.5, 45.0, 2.0, 40.0);
        Metrics falling = new Metrics("3", 3, "twse", 1, 10.0, -1.0, 9.0, 9.0, 1.0, -0.5, 10.0, 2.0, 40.0);
        Metrics belowMa20 = new Metrics("4", 4, "twse", 1, 8.0, -1.0, 9.0, 9.0, 1.0, 0.5, 10.0, 2.0, 40.0);
        assertThat(ScreenEngine.sort(List.of(ok, hot, falling, belowMa20), Method.D)).extracting(Metrics::stockId)
                .containsExactly("1");
    }

    @Test
    void backtestComparesPicksWithTheWholeList() {
        // 60 檔：第 i 檔每天漲 i×0.01%；動能（B）應該挑到漲最多的
        int n = 150;
        Map<String, StockSeries> series = new HashMap<>();
        List<Entry> list = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            double g = 1 + i * 0.0001;
            series.put("S" + i, series(n, k -> 100 * Math.pow(g, k)));
            list.add(new Entry("S" + i, i + 1, "twse", 1000 - i));
        }
        NavigableMap<LocalDate, List<Entry>> days = new TreeMap<>();
        days.put(START.plusDays(100), list);
        days.put(START.plusDays(110), list);
        // 大盤持平，超額報酬 = 個股 2M 漲幅
        NavigableMap<LocalDate, Double> flat = new TreeMap<>();
        for (int k = 0; k < n; k++) {
            flat.put(START.plusDays(k), 100.0);
        }
        Backtest b = ScreenEngine.backtest(days, series, m -> flat, null, 10);

        assertThat(b.days()).isEqualTo(2);
        var momentum = b.methods().stream().filter(r -> r.method() == Method.B).findFirst().orElseThrow();
        var top1 = momentum.tops().get(0);
        assertThat(top1.k()).isEqualTo(1);
        assertThat(top1.picks().avg()).isGreaterThan(b.baseline().avg());
        assertThat(top1.beatRate()).isEqualTo(100);
    }
}
