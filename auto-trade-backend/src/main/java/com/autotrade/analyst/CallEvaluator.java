package com.autotrade.analyst;

import java.time.LocalDate;
import java.util.List;

/**
 * 對答案（純計算，不碰資料庫）。bars 是基準日之後的交易日（第 1 根 = 隔天），用原始價。
 * <ul>
 * <li>ret_5d／10d／20d：第 N 個交易日收盤相對基準日收盤的漲跌幅（所有判斷都記，用來分析）</li>
 * <li>買進（BUY／ADD）：有買價時，期間內最低價碰到買價才算成交（開盤就低於買價用開盤價）；沒買價用隔天開盤。
 * 成交後先碰停損算輸、先碰停利算贏（同一天都碰到算輸，保守）；跳空越過用開盤價。
 * 都沒碰到就看期滿收盤：+1% 以上贏、-1% 以下輸、中間平手。期滿沒成交 = UNFILLED</li>
 * <li>賣出、減碼、避開（SELL／REDUCE／AVOID）：期滿跌超過 1% 贏、漲超過 1% 輸</li>
 * <li>續抱（HOLD）：期滿漲超過 1% 贏、跌超過 3% 輸</li>
 * <li>觀察（WATCH）：不計輸贏（NA），只記漲跌幅</li>
 * </ul>
 * 沒有考慮除權息（期間內除息會讓報酬看起來比較差），樣本夠多時影響小。
 * <p>
 * 相對 0050（{@link #relative}）：期滿時「這檔漲跌 − 同期 0050 漲跌」。買進、加碼、續抱：多 1 個百分點以上贏、少 1 個百分點以上輸；
 * 賣出、減碼、避開反過來（之後比 0050 弱才對）。觀察、0050 本身、買進沒成交不算（NA）。大盤連跌時續抱全部算錯的問題，用這個看選股本身。
 */
public final class CallEvaluator {

    static final double FLAT_BAND = 1.0;
    static final double HOLD_LOSS = -3.0;

    public record EvalBar(LocalDate date, double open, double high, double low, double close) {
    }

    public record Call(String action, double baseClose, Double entry, Double target, Double stop, int horizon) {
    }

    public record Result(Double ret5, Double ret10, Double ret20, String outcome, LocalDate filled,
            LocalDate targetHit, LocalDate stopHit, Double tradeRet, LocalDate through) {
    }

    private CallEvaluator() {
    }

    public static Result evaluate(Call c, List<EvalBar> bars) {
        Double r5 = ret(c.baseClose(), bars, 5);
        Double r10 = ret(c.baseClose(), bars, 10);
        Double r20 = ret(c.baseClose(), bars, 20);
        LocalDate through = bars.isEmpty() ? null : bars.get(Math.min(bars.size(), 20) - 1).date();
        if (bars.size() < c.horizon()) {
            return new Result(r5, r10, r20, "PENDING", null, null, null, null, through);
        }
        double rH = ret(c.baseClose(), bars, c.horizon());
        return switch (c.action()) {
            case "BUY", "ADD" -> buy(c, bars, r5, r10, r20, through);
            case "SELL", "REDUCE", "AVOID" ->
                new Result(r5, r10, r20, rH < -FLAT_BAND ? "WIN" : rH > FLAT_BAND ? "LOSS" : "FLAT", null, null, null,
                        null, through);
            case "HOLD" -> new Result(r5, r10, r20, rH > FLAT_BAND ? "WIN" : rH < HOLD_LOSS ? "LOSS" : "FLAT", null,
                    null, null, null, through);
            default -> new Result(r5, r10, r20, "NA", null, null, null, null, through);
        };
    }

    private static Result buy(Call c, List<EvalBar> bars, Double r5, Double r10, Double r20, LocalDate through) {
        int h = c.horizon();
        int fillIdx = -1;
        double fill = 0;
        if (c.entry() == null) {
            fillIdx = 0;
            fill = bars.get(0).open();
        } else {
            for (int i = 0; i < h; i++) {
                EvalBar b = bars.get(i);
                if (b.low() <= c.entry()) {
                    fillIdx = i;
                    fill = Math.min(c.entry(), b.open());
                    break;
                }
            }
        }
        if (fillIdx < 0) {
            return new Result(r5, r10, r20, "UNFILLED", null, null, null, null, through);
        }
        LocalDate filled = bars.get(fillIdx).date();
        for (int i = fillIdx; i < h; i++) {
            EvalBar b = bars.get(i);
            boolean later = i > fillIdx;
            if (c.stop() != null && b.low() <= c.stop()) {
                // 成交當天：開盤就跳空到停損以下（成交價 = 開盤），只能用成交價出場，不可能賣在比買價高的停損價
                double exit = later ? Math.min(c.stop(), b.open()) : Math.min(c.stop(), fill);
                return new Result(r5, r10, r20, "LOSS", filled, null, b.date(), pct(exit, fill), through);
            }
            if (c.target() != null && b.high() >= c.target()) {
                double exit = later ? Math.max(c.target(), b.open()) : c.target();
                return new Result(r5, r10, r20, "WIN", filled, b.date(), null, pct(exit, fill), through);
            }
        }
        double r = pct(bars.get(h - 1).close(), fill);
        return new Result(r5, r10, r20, r > FLAT_BAND ? "WIN" : r < -FLAT_BAND ? "LOSS" : "FLAT", filled, null, null,
                r, through);
    }

    public static final String BENCHMARK = "0050";

    /** 相對 0050 的輸贏（ret、bench 是期滿的漲跌幅 %；任一個還沒有就是 PENDING） */
    public static String relative(String action, String stockId, String outcome, Double ret, Double bench) {
        if (BENCHMARK.equals(stockId) || "UNFILLED".equals(outcome)) {
            return "NA";
        }
        boolean longSide;
        switch (action) {
            case "BUY", "ADD", "HOLD" -> longSide = true;
            case "SELL", "REDUCE", "AVOID" -> longSide = false;
            default -> {
                return "NA";
            }
        }
        if (ret == null || bench == null) {
            return "PENDING";
        }
        double excess = ret - bench;
        if (!longSide) {
            excess = -excess;
        }
        return excess > FLAT_BAND ? "WIN" : excess < -FLAT_BAND ? "LOSS" : "FLAT";
    }

    /** 第 5／10／20 個交易日收盤相對 base 的漲跌幅（不夠的是 null） */
    public static Double[] rets(double base, List<EvalBar> bars) {
        return new Double[] { ret(base, bars, 5), ret(base, bars, 10), ret(base, bars, 20) };
    }

    /** 期滿那個欄位（horizon 只有 5／10／20） */
    public static Double atHorizon(Double r5, Double r10, Double r20, int horizon) {
        return horizon <= 5 ? r5 : horizon <= 10 ? r10 : r20;
    }

    private static Double ret(double base, List<EvalBar> bars, int n) {
        return bars.size() < n ? null : pct(bars.get(n - 1).close(), base);
    }

    private static double pct(double now, double base) {
        return Math.round((now / base - 1) * 10000) / 100.0;
    }
}
