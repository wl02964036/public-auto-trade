package com.autotrade.job;

import org.springframework.stereotype.Component;

import com.autotrade.finmind.FinmindAccountService;
import com.autotrade.finmind.FinmindClient;

/**
 * 每個排程開始與結束時記下 FinMind 的用量，用來核對：
 * 我們實際送出幾次請求 vs FinMind 計數增加多少，以及計數什麼時候歸零。
 */
@Component
public class FinmindUsageProbe {

    private final FinmindAccountService account;
    private final FinmindClient client;

    public FinmindUsageProbe(FinmindAccountService account, FinmindClient client) {
        this.account = account;
        this.client = client;
    }

    /** @param used FinMind 回報的已用次數（查不到時為 null）；sent 我們啟動以來送出的請求數 */
    public record Snapshot(Integer used, Integer limit, long sent, String message) {
        String describe() {
            if (used == null) {
                return message == null ? "查不到" : message;
            }
            return used + " / " + limit;
        }
    }

    public Snapshot snapshot() {
        FinmindAccountService.Status s = account.freshStatus();
        return new Snapshot(s.used(), s.limit(), client.requestCount(), s.message());
    }
}
