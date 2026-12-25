package com.autotrade.collect;

import java.time.LocalDate;

import org.springframework.stereotype.Component;

import com.autotrade.job.JobContext;
import com.autotrade.job.JobDefinition;

/** 參考資料：交易日曆（今年與明年）、追蹤清單每檔的名稱／上市櫃別／產業 */
@Component
public class ReferenceDataJob implements JobDefinition {

    private final MarketCollector collector;
    public ReferenceDataJob(MarketCollector collector) {
        this.collector = collector;
    }

    @Override
    public String key() {
        return "reference-data";
    }

    @Override
    public String name() {
        return "參考資料";
    }

    @Override
    public String description() {
        return "交易日曆（6 年）與全部上市櫃股票的名稱、上市/上櫃、產業別（新增追蹤股票時用來確認代號）";
    }

    @Override
    public String defaultCron() {
        return "0 5 6 * * MON";
    }

    @Override
    public void run(JobContext ctx) {
        LocalDate today = Clock.today();
        CollectRun run = new CollectRun(ctx);
        run.step("交易日曆", () -> collector.tradingDays(LocalDate.of(today.getYear() - 6, 1, 1),
                LocalDate.of(today.getYear() + 1, 12, 31), ctx));
        run.step("股票基本資料", () -> collector.allStockInfo(ctx));
        run.finish();
    }
}
