package com.autotrade.global;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.json.JsonParserFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.autotrade.global.GlobalClient.GlobalException;
import com.autotrade.job.JobContext;
import com.autotrade.job.JobDefinition;

/**
 * 美股新聞（finnhub 免費階，每分鐘 60 次）：大盤新聞（category=general，沒有日期參數，取當下最新一批）
 * 與半導體需求端／設備端代理的個股新聞（最近 {@value #BACK_DAYS} 天）。
 * <p>
 * 為什麼是這幾檔（沿用【台股專業投資研究】2026-10-09 的推論，不是實證）：矽晶圓沒有美股直接同業，
 * 只能用記憶體 MU、晶圓代工 TSM、AI 需求 NVDA、設備 AMAT／LRCX／ASML、IDM INTC 當代理。
 * 報告會記錄「美股新聞有沒有改變判斷」，兩週後依此檢討要不要留、哪幾檔該刪。
 * <p>
 * 原文轉錄，不做情緒判斷；token 在網址裡，錯誤訊息只記狀態碼與例外型別（遮蔽 token）。
 */
@Component
public class UsNewsJob implements JobDefinition {

    public static final List<String> SYMBOLS = List.of("MU", "TSM", "NVDA", "AMAT", "LRCX", "ASML", "INTC");
    static final int BACK_DAYS = 2;
    /** 存多一點才算得出「哪件事很多篇在報」（NVDA 兩天常有兩百多則，只存最新 20 則會漏掉大事） */
    static final int MARKET_LIMIT = 100;
    static final int PER_SYMBOL = 100;
    static final String BASE = "https://finnhub.io/api/v1";

    private final GlobalClient client;
    private final JdbcTemplate jdbc;
    private final String token;

    public UsNewsJob(GlobalClient client, JdbcTemplate jdbc, @Value("${app.finnhub.key:}") String token) {
        this.client = client;
        this.jdbc = jdbc;
        this.token = token == null ? "" : token.strip();
    }

    @Override
    public String key() {
        return "us-news";
    }

    @Override
    public String name() {
        return "美股新聞";
    }

    @Override
    public String description() {
        return "finnhub 大盤新聞與半導體相關個股（" + String.join("、", SYMBOLS) + "）最近 " + BACK_DAYS
                + " 天的新聞，給 AI 盤前／盤後報告參考（第三方原文）";
    }

    @Override
    public String defaultCron() {
        // 07:20：美股收盤後、盤前報告前；21:20：盤後報告前（美股 21:30 開盤前的盤前新聞）
        return "0 20 7,21 * * *";
    }

    @Override
    public void run(JobContext ctx) {
        if (token.isEmpty()) {
            throw new IllegalStateException("沒有 finnhub 金鑰（GitHub Secret FINNHUB_API_KEY）");
        }
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Taipei"));
        LocalDate from = today.minusDays(BACK_DAYS);
        Instant now = Instant.now();
        int added = 0;
        int failed = 0;
        try {
            List<Object> market = list(BASE + "/news?category=general&token=" + enc(token));
            int n = store("-", market, MARKET_LIMIT, now.minusSeconds(7 * 86400), now, ctx);
            added += n;
            ctx.log("大盤新聞：收到 " + market.size() + "，新增 " + n);
        } catch (GlobalException e) {
            if (e.isBlocked()) {
                throw e;
            }
            failed++;
            ctx.log("WARN 大盤新聞：" + e.getMessage());
        }
        for (String s : SYMBOLS) {
            try {
                List<Object> rows = list(BASE + "/company-news?symbol=" + s + "&from=" + from + "&to=" + today
                        + "&token=" + enc(token));
                int n = store(s, rows, PER_SYMBOL, from.atStartOfDay(ZoneId.of("America/New_York")).toInstant()
                        .minusSeconds(86400), now, ctx);
                added += n;
                ctx.log(s + "：收到 " + rows.size() + "，新增 " + n);
            } catch (GlobalException e) {
                if (e.isBlocked()) {
                    ctx.log("finnhub 拒絕請求（403／429），停止；已新增 " + added);
                    throw e;
                }
                failed++;
                ctx.log("WARN " + s + "：" + e.getMessage());
            }
        }
        ctx.log("完成：新增 " + added + " 則" + (failed > 0 ? "；" + failed + " 個端點失敗" : ""));
        if (failed == SYMBOLS.size() + 1) {
            throw new IllegalStateException("所有端點都失敗");
        }
    }

    private List<Object> list(String url) {
        String text = client.text(url);
        try {
            return JsonParserFactory.getJsonParser().parseList(text);
        } catch (RuntimeException e) {
            throw new GlobalException("回應不是新聞清單（" + e.getClass().getSimpleName() + "）", false);
        }
    }

    /**
     * 驗證後存（由新到舊最多 limit 則）：要有 id、時間在合理範圍、標題、https 連結；個股新聞的 related 要含代號。
     */
    @SuppressWarnings("unchecked")
    int store(String symbol, List<Object> rows, int limit, Instant earliest, Instant now, JobContext ctx) {
        List<Map<String, Object>> valid = new java.util.ArrayList<>();
        int rejected = 0;
        for (Object o : rows) {
            if (!(o instanceof Map<?, ?> m)) {
                rejected++;
                continue;
            }
            Map<String, Object> r = (Map<String, Object>) m;
            Object id = r.get("id");
            Object time = r.get("datetime");
            String headline = str(r.get("headline"));
            String url = str(r.get("url"));
            String related = str(r.get("related"));
            boolean ok = id instanceof Number && time instanceof Number && !headline.isBlank()
                    && url.startsWith("https://");
            if (ok) {
                Instant t = Instant.ofEpochSecond(((Number) time).longValue());
                ok = !t.isBefore(earliest) && !t.isAfter(now.plusSeconds(3600));
            }
            if (ok && !symbol.equals("-")) {
                ok = java.util.Arrays.stream(related.split(",")).map(String::strip).anyMatch(symbol::equalsIgnoreCase);
            }
            if (ok) {
                valid.add(r);
            } else {
                rejected++;
            }
        }
        if (rejected > 0) {
            ctx.log(symbol + "：驗證不過 " + rejected + " 則（時間超出範圍、缺欄位或代號不符）");
        }
        valid.sort((a, b) -> Long.compare(((Number) b.get("datetime")).longValue(),
                ((Number) a.get("datetime")).longValue()));
        List<Object[]> args = valid.stream().limit(limit).map(r -> new Object[] {symbol,
                ((Number) r.get("id")).longValue(),
                Timestamp.from(Instant.ofEpochSecond(((Number) r.get("datetime")).longValue())),
                cut(str(r.get("source")), 100), cut(oneLine(str(r.get("headline"))), 500),
                cut(oneLine(str(r.get("summary"))), 1000), cut(str(r.get("url")), 1000)}).toList();
        if (args.isEmpty()) {
            return 0;
        }
        int before = stored(symbol);
        // 整批寫入：一則一趟的話，GitHub 到 Neon 每趟約 0.2 秒
        jdbc.batchUpdate("""
                    INSERT INTO us_news (symbol, finnhub_id, published_at, source, headline, summary, url)
                    VALUES (?, ?, ?, ?, ?, ?, ?) ON CONFLICT DO NOTHING
                    """, args);
        return stored(symbol) - before;
    }

    private int stored(String symbol) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM us_news WHERE symbol = ?", Integer.class, symbol);
        return n == null ? 0 : n;
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private static String str(Object o) {
        return o == null ? "" : o.toString();
    }

    private static String oneLine(String s) {
        return s.replaceAll("\\s+", " ").strip();
    }

    private static String cut(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }
}
