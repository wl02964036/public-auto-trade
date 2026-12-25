package com.autotrade.analyst;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.autotrade.analyst.CallEvaluator.Call;
import com.autotrade.analyst.CallEvaluator.EvalBar;
import com.autotrade.analyst.CallEvaluator.Result;
import com.autotrade.job.JobContext;
import com.autotrade.job.JobDefinition;

/**
 * AI 判斷對答案：每天盤後資料進來後，把還沒定輸贏的判斷用之後的日 K 重算一次（規則見 {@link CallEvaluator}）。
 * 只讀資料庫、不呼叫外部 API。
 */
@Component
public class EvaluateCallsJob implements JobDefinition {

    private final AnalystRepository repository;

    public EvaluateCallsJob(AnalystRepository repository) {
        this.repository = repository;
    }

    @Override
    public String key() {
        return "ai-evaluate";
    }

    @Override
    public String name() {
        return "AI 判斷對答案";
    }

    @Override
    public String description() {
        return "AI 分析師的每筆判斷，在 5／10／20 個交易日後用實際股價計分（成交、停利、停損、期滿漲跌），也跟同期 0050 比";
    }

    @Override
    public String defaultCron() {
        // 每日盤後行情（21:40）之後
        return "0 50 22 * * *";
    }

    @Override
    public void run(JobContext ctx) {
        List<Map<String, Object>> calls = repository.callsToEvaluate();
        int decided = 0;
        int waiting = 0;
        Map<LocalDate, Double[]> benchCache = new java.util.HashMap<>();
        for (Map<String, Object> c : calls) {
            String stockId = (String) c.get("stock_id");
            LocalDate dataDate = ((java.sql.Date) c.get("data_date")).toLocalDate();
            List<EvalBar> bars = repository.barsAfter(stockId, dataDate, 20);
            String action = (String) c.get("action");
            Call call = new Call(action, num(c.get("base_close")), opt(c.get("entry_price")),
                    opt(c.get("target_price")),
                    pauseOnly((String) c.get("role"), action, dataDate) ? null : opt(c.get("stop_price")),
                    ((Number) c.get("horizon_days")).intValue());
            Result r = CallEvaluator.evaluate(call, bars);
            long id = ((Number) c.get("id")).longValue();
            repository.saveEvaluation(id, r);
            // 同期 0050（同一個基準日只算一次）
            Double[] bench = benchCache.computeIfAbsent(dataDate, d -> {
                Double base = repository.closeOnOrBefore(CallEvaluator.BENCHMARK, d);
                return base == null ? new Double[3]
                        : CallEvaluator.rets(base, repository.barsAfter(CallEvaluator.BENCHMARK, d, 20));
            });
            int h = call.horizon();
            String rel = CallEvaluator.relative(call.action(), stockId, r.outcome(),
                    CallEvaluator.atHorizon(r.ret5(), r.ret10(), r.ret20(), h),
                    CallEvaluator.atHorizon(bench[0], bench[1], bench[2], h));
            repository.saveRelative(id, bench, rel);
            if (r.outcome().equals("PENDING")) {
                waiting++;
            } else {
                decided++;
            }
        }
        ctx.log("檢查 " + calls.size() + " 筆：已定輸贏或計分中 " + decided + "、還在期間內 " + waiting);
    }

    /** 核心補倉 A 方案（11/9 的報告起）：核心買進的 stopPrice 是「暫停加碼價」，不是賣出，計分不當停損出場 */
    static final LocalDate CORE_PAUSE_SINCE = LocalDate.of(2026, 11, 9);

    static boolean pauseOnly(String role, String action, LocalDate dataDate) {
        return "CORE".equals(role) && ("BUY".equals(action) || "ADD".equals(action))
                && !dataDate.isBefore(CORE_PAUSE_SINCE);
    }

    private static double num(Object o) {
        return ((Number) o).doubleValue();
    }

    private static Double opt(Object o) {
        return o == null ? null : ((Number) o).doubleValue();
    }
}
