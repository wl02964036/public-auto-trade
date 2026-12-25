package com.autotrade.analyst;

import org.springframework.stereotype.Component;

import com.autotrade.job.JobContext;
import com.autotrade.job.JobDefinition;

/**
 * AI 帳戶結算：撮合掛單、除權息入帳、記錄每日總資產（規則見 {@link SimService}）。
 * 盤後報告匯出資料包時也會先結算一次；這個排程是保險（報告沒跑的日子總資產也會更新）。只讀寫資料庫。
 */
@Component
public class SimSettleJob implements JobDefinition {

    private final AnalystRepository repository;
    private final SimService sims;

    public SimSettleJob(AnalystRepository repository, SimService sims) {
        this.repository = repository;
        this.sims = sims;
    }

    @Override
    public String key() {
        return "sim-settle";
    }

    @Override
    public String name() {
        return "AI 帳戶結算";
    }

    @Override
    public String description() {
        return "AI 帳戶（模擬資金；影子帳戶從管理員的持股開始）的掛單依當天行情撮合、除權息入帳、同步管理員的入金、記錄每日總資產並跟 0050、管理員自己的帳戶比";
    }

    @Override
    public String defaultCron() {
        return "0 55 22 * * MON-FRI";
    }

    @Override
    public void run(JobContext ctx) {
        Long admin = repository.adminUserId();
        if (admin == null) {
            ctx.log("沒有管理員帳號，略過");
            return;
        }
        sims.settle(admin).forEach(ctx::log);
    }
}
