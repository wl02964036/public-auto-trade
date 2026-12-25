package com.autotrade.auth;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Component;

/**
 * 依來源 IP 限制「登入失敗」與「註冊」次數，擋自動化猜密碼與大量註冊。
 * 記在記憶體（伺服器重啟就清掉），每個帳號另外有資料庫層的鎖定（連錯 5 次鎖 15 分鐘）。
 * <p>
 * 註冊另外有全站上限（不分 IP）：就算來源 IP 被偽造或換很多 IP，一小時最多 {@link #MAX_REGISTRATIONS_TOTAL} 個新帳號。
 * 登入失敗不設全站上限，以免別人亂試就把管理員擋在門外（帳號本身有鎖定）。
 */
@Component
public class LoginThrottle {

    static final int MAX_FAILURES_PER_IP = 20;
    static final Duration FAILURE_WINDOW = Duration.ofMinutes(15);
    static final int MAX_REGISTRATIONS_PER_IP = 5;
    static final Duration REGISTRATION_WINDOW = Duration.ofHours(1);
    static final int MAX_REGISTRATIONS_TOTAL = 30;
    /** 記錄的 IP 數上限：超過時先清掉過期的，還是太多才全部清掉 */
    static final int MAX_TRACKED = 10_000;

    private final Map<String, Deque<Instant>> failures = new ConcurrentHashMap<>();
    private final Map<String, Deque<Instant>> registrations = new ConcurrentHashMap<>();
    /** 全站註冊（不分 IP） */
    private final Deque<Instant> allRegistrations = new ArrayDeque<>();

    public boolean tooManyFailures(String ip) {
        return count(failures, ip, FAILURE_WINDOW) >= MAX_FAILURES_PER_IP;
    }

    public void recordFailure(String ip) {
        add(failures, ip, FAILURE_WINDOW);
    }

    public boolean tooManyRegistrations(String ip) {
        return count(registrations, ip, REGISTRATION_WINDOW) >= MAX_REGISTRATIONS_PER_IP
                || prune(allRegistrations, REGISTRATION_WINDOW) >= MAX_REGISTRATIONS_TOTAL;
    }

    public void recordRegistration(String ip) {
        add(registrations, ip, REGISTRATION_WINDOW);
        synchronized (allRegistrations) {
            allRegistrations.addLast(Instant.now());
            if (allRegistrations.size() > 100) {
                allRegistrations.pollFirst();
            }
        }
    }

    /** 測試用 */
    void reset() {
        failures.clear();
        registrations.clear();
        synchronized (allRegistrations) {
            allRegistrations.clear();
        }
    }

    private static int count(Map<String, Deque<Instant>> map, String ip, Duration window) {
        Deque<Instant> q = map.get(ip);
        return q == null ? 0 : prune(q, window);
    }

    /** 拿掉時間窗以外的紀錄，回傳剩下的次數 */
    private static int prune(Deque<Instant> q, Duration window) {
        synchronized (q) {
            Instant cutoff = Instant.now().minus(window);
            while (!q.isEmpty() && q.peekFirst().isBefore(cutoff)) {
                q.pollFirst();
            }
            return q.size();
        }
    }

    private static void add(Map<String, Deque<Instant>> map, String ip, Duration window) {
        if (map.size() > MAX_TRACKED) {
            // 先清掉已過期的；換很多假 IP 也不能一次把所有計數歸零
            Instant cutoff = Instant.now().minus(window);
            map.entrySet().removeIf(e -> {
                synchronized (e.getValue()) {
                    Instant last = e.getValue().peekLast();
                    return last == null || last.isBefore(cutoff);
                }
            });
            if (map.size() > MAX_TRACKED * 5) {
                map.clear();
            }
        }
        Deque<Instant> q = map.computeIfAbsent(ip, k -> new ArrayDeque<>());
        synchronized (q) {
            q.addLast(Instant.now());
            if (q.size() > 100) {
                q.pollFirst();
            }
        }
    }
}
