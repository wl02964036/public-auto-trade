package com.autotrade.config;

import java.io.IOException;
import java.time.Duration;

import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * 有人在用網站（API 請求）時，讓推播送信接下來幾分鐘照常查資料庫（例如按「測試推播」）。
 * UptimeRobot 每 5 分鐘 ping 的 /api/health 不算，不然資料庫又不會休眠了。
 */
@Component
public class DbActivityFilter extends OncePerRequestFilter {

    static final Duration WINDOW = Duration.ofMinutes(5);

    private final DbActivity activity;

    public DbActivityFilter(DbActivity activity) {
        this.activity = activity;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI();
        if (path.startsWith("/api/") && !path.equals("/api/health") && !"OPTIONS".equals(request.getMethod())) {
            activity.wake(WINDOW);
        }
        chain.doFilter(request, response);
    }
}
