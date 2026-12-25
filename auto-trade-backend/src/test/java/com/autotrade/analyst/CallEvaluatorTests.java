package com.autotrade.analyst;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.autotrade.analyst.CallEvaluator.Call;
import com.autotrade.analyst.CallEvaluator.EvalBar;
import com.autotrade.analyst.CallEvaluator.Result;

class CallEvaluatorTests {

    private static final LocalDate D = LocalDate.parse("2026-10-14");

    /** 每根 [open, high, low, close] */
    private static List<EvalBar> bars(double[]... ohlc) {
        List<EvalBar> out = new ArrayList<>();
        for (int i = 0; i < ohlc.length; i++) {
            out.add(new EvalBar(D.plusDays(i + 1), ohlc[i][0], ohlc[i][1], ohlc[i][2], ohlc[i][3]));
        }
        return out;
    }

    private static double[] flat(double p) {
        return new double[] { p, p, p, p };
    }

    @Test
    void pendingUntilTheHorizon() {
        Result r = CallEvaluator.evaluate(new Call("BUY", 100, 99.0, 110.0, 95.0, 5), bars(flat(100), flat(101)));
        assertThat(r.outcome()).isEqualTo("PENDING");
        assertThat(r.ret5()).isNull();
    }

    @Test
    void buyFillsThenHitsTarget() {
        Result r = CallEvaluator.evaluate(new Call("BUY", 100, 99.0, 110.0, 95.0, 5), bars(
                new double[] { 100, 101, 98.5, 100 }, // 碰到 99 成交
                flat(104), new double[] { 108, 111, 107, 110 }, flat(109), flat(108)));
        assertThat(r.outcome()).isEqualTo("WIN");
        assertThat(r.filled()).isEqualTo(D.plusDays(1));
        assertThat(r.targetHit()).isEqualTo(D.plusDays(3));
        assertThat(r.tradeRet()).isEqualTo(11.11);
        assertThat(r.ret5()).isEqualTo(8.0);
    }

    @Test
    void fillDayGapBelowTheStopExitsAtTheFillNotAtTheStop() {
        // 11/5 0050：掛 97、停損 93，隔天開盤 89.95 成交、當天最低碰到停損 → 只能用 89.95 出場（不是 93）
        Result r = CallEvaluator.evaluate(new Call("BUY", 97.15, 97.0, null, 93.0, 5), bars(
                new double[] { 89.95, 94.45, 87.55, 92.5 }, flat(97), flat(99), flat(103), flat(101)));
        assertThat(r.outcome()).isEqualTo("LOSS");
        assertThat(r.stopHit()).isEqualTo(D.plusDays(1));
        assertThat(r.tradeRet()).isEqualTo(0.0);
    }

    @Test
    void coreBuysFromPlanAIgnoreThePausePrice() {
        assertThat(EvaluateCallsJob.pauseOnly("CORE", "BUY", LocalDate.of(2026, 11, 16))).isTrue();
        assertThat(EvaluateCallsJob.pauseOnly("CORE", "ADD", LocalDate.of(2026, 11, 9))).isTrue();
        assertThat(EvaluateCallsJob.pauseOnly("CORE", "BUY", LocalDate.of(2026, 11, 5))).isFalse(); // A 方案之前是真的停損
        assertThat(EvaluateCallsJob.pauseOnly("SATELLITE", "BUY", LocalDate.of(2026, 11, 16))).isFalse();
        assertThat(EvaluateCallsJob.pauseOnly(null, "BUY", LocalDate.of(2026, 11, 16))).isFalse();
        // 沒有停損：期滿看收盤
        Result r = CallEvaluator.evaluate(new Call("BUY", 96.45, 97.4, null, null, 5), bars(
                new double[] { 94.55, 95.7, 93.25, 94.0 }, flat(94.1), flat(90.2), flat(84.45), flat(86)));
        assertThat(r.outcome()).isEqualTo("LOSS");
        assertThat(r.stopHit()).isNull();
        assertThat(r.tradeRet()).isEqualTo(-9.04);
    }

    @Test
    void gapDownThroughTheStopUsesTheOpen() {
        Result r = CallEvaluator.evaluate(new Call("BUY", 100, 99.0, 110.0, 95.0, 5), bars(
                flat(99), new double[] { 92, 93, 91, 92 }, flat(92), flat(92), flat(92)));
        assertThat(r.outcome()).isEqualTo("LOSS");
        assertThat(r.stopHit()).isEqualTo(D.plusDays(2));
        assertThat(r.tradeRet()).isEqualTo(-7.07);
    }

    @Test
    void sameDayTargetAndStopCountsAsLoss() {
        Result r = CallEvaluator.evaluate(new Call("BUY", 100, 100.0, 105.0, 96.0, 5), bars(
                flat(100), new double[] { 100, 106, 95, 100 }, flat(100), flat(100), flat(100)));
        assertThat(r.outcome()).isEqualTo("LOSS");
    }

    @Test
    void neverFilledIsUnfilled() {
        Result r = CallEvaluator.evaluate(new Call("BUY", 100, 90.0, 110.0, 85.0, 5),
                bars(flat(100), flat(102), flat(104), flat(106), flat(108)));
        assertThat(r.outcome()).isEqualTo("UNFILLED");
        assertThat(r.ret5()).isEqualTo(8.0);
    }

    @Test
    void sellAvoidHoldAndWatch() {
        List<EvalBar> down = bars(flat(99), flat(98), flat(97), flat(96), flat(95));
        assertThat(CallEvaluator.evaluate(new Call("SELL", 100, null, null, null, 5), down).outcome()).isEqualTo("WIN");
        assertThat(CallEvaluator.evaluate(new Call("AVOID", 100, null, null, null, 5), down).outcome()).isEqualTo("WIN");
        assertThat(CallEvaluator.evaluate(new Call("HOLD", 100, null, null, null, 5), down).outcome()).isEqualTo("LOSS");
        assertThat(CallEvaluator.evaluate(new Call("WATCH", 100, null, null, null, 5), down).outcome()).isEqualTo("NA");
        List<EvalBar> small = bars(flat(100), flat(100), flat(100), flat(100), flat(98));
        assertThat(CallEvaluator.evaluate(new Call("HOLD", 100, null, null, null, 5), small).outcome())
                .isEqualTo("FLAT");
    }

    @Test
    void relativeToTheBenchmark() {
        // 大盤跌 10%：續抱只跌 5% 算贏 0050，跌 12% 算輸
        assertThat(CallEvaluator.relative("HOLD", "6488", "LOSS", -5.0, -10.0)).isEqualTo("WIN");
        assertThat(CallEvaluator.relative("HOLD", "6488", "LOSS", -12.0, -10.0)).isEqualTo("LOSS");
        assertThat(CallEvaluator.relative("BUY", "2330", "WIN", 3.5, 3.0)).isEqualTo("FLAT");
        // 賣出類反過來：之後比 0050 弱才對
        assertThat(CallEvaluator.relative("SELL", "5347", "WIN", -20.0, -10.0)).isEqualTo("WIN");
        assertThat(CallEvaluator.relative("REDUCE", "5347", "WIN", -5.0, -10.0)).isEqualTo("LOSS");
        // 不算：觀察、0050 本身、沒成交；還沒到期
        assertThat(CallEvaluator.relative("WATCH", "5347", "NA", -5.0, -10.0)).isEqualTo("NA");
        assertThat(CallEvaluator.relative("HOLD", "0050", "LOSS", -10.0, -10.0)).isEqualTo("NA");
        assertThat(CallEvaluator.relative("BUY", "2330", "UNFILLED", 2.0, 1.0)).isEqualTo("NA");
        assertThat(CallEvaluator.relative("HOLD", "2330", "PENDING", null, -1.0)).isEqualTo("PENDING");
        assertThat(CallEvaluator.atHorizon(1.0, 2.0, 3.0, 10)).isEqualTo(2.0);
    }
}
