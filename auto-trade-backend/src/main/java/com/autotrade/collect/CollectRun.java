package com.autotrade.collect;

import java.util.function.Supplier;

import com.autotrade.finmind.FinmindException;
import com.autotrade.job.JobContext;

/**
 * 一次排程執行的小工具：逐項執行收集、累計結果、記錄失敗。
 * - 額度用完（402）或 FinMind 暫停呼叫中：立刻停止整個排程，不再發請求
 * - 其他失敗：記錄後繼續下一項，最後整個排程標記為失敗，方便管理員注意
 */
final class CollectRun {

    private final JobContext ctx;
    private CollectResult total = CollectResult.EMPTY;
    private int failures;

    CollectRun(JobContext ctx) {
        this.ctx = ctx;
    }

    /** @return true = 查詢成功（即使收到 0 列）；false = 失敗，已記錄 */
    boolean step(String label, Supplier<CollectResult> action) {
        try {
            CollectResult r = action.get();
            total = total.plus(r);
            if (r.inserted() > 0 || r.rejected() > 0) {
                ctx.log(label + "：" + r);
            }
            return true;
        } catch (FinmindException e) {
            if (e.shouldStopRun()) {
                ctx.log((e.isQuotaExceeded() ? "FinMind 額度已用完" : e.getMessage()) + "，停止執行（下次排程會自動補齊）");
                throw e;
            }
            failures++;
            ctx.log("ERROR " + label + "：" + e.getMessage());
            return false;
        } catch (RuntimeException e) {
            failures++;
            ctx.log("ERROR " + label + "：" + e.getClass().getSimpleName() + " " + e.getMessage());
            return false;
        }
    }

    /** 寫入總結；有失敗時丟例外讓排程標記為失敗 */
    void finish() {
        ctx.log("合計：" + total);
        if (failures > 0) {
            throw new IllegalStateException(failures + " 項收集失敗，詳見上方紀錄");
        }
    }
}
