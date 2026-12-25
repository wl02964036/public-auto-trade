package com.autotrade.global;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import org.springframework.stereotype.Component;

import com.autotrade.global.GlobalClient.GlobalException;
import com.autotrade.global.GlobalParsers.Bar;
import com.autotrade.global.GlobalParsers.Parsed;
import com.autotrade.job.JobContext;
import com.autotrade.job.JobDefinition;

/**
 * 海外行情：美股指數、台積電 ADR、美債 10Y、韓股 KOSPI 的日收盤（盤前報告與復盤用）。
 * <p>
 * 美股要付費才有官方即時來源，所以先用 Yahoo 抓暫定值；有 FRED（聯準會資料庫，官方轉載）序列的，
 * 等 FRED 發布（約台北隔天中午）再定案覆蓋，只覆蓋未定案的列。KOSPI 暫時只有 Yahoo。
 * <p>
 * 追補式：每次抓最近 {@value #LOOKBACK_DAYS} 天，只新增沒有的日子。收到 403／429 立刻停止。
 * ⚠️ KOSPI 收盤（台北 14:30）晚於台股，同一天是同期不是領先；預測台股要用前一天的 KOSPI。
 */
@Component
public class GlobalMarketJob implements JobDefinition {

    static final int LOOKBACK_DAYS = 40;
    /** ECOS 802Y001（주식시장(일)）的 KOSPI지수 項目 */
    static final String ECOS_KOSPI = "0001000";
    /** 沒有自己的 ECOS 金鑰時用官方試用金鑰 sample：一次最多 10 筆，所以只查最近 14 天 */
    static final String ECOS_SAMPLE = "sample";
    static final int ECOS_SAMPLE_DAYS = 14;

    /** 代號、Yahoo 代號、FRED 序列、ECOS 項目（null = 沒有該官方序列） */
    public record Series(String symbol, String name, String yahoo, String fred, String ecos) {
    }

    public static final List<Series> SERIES = List.of(
            new Series("SOX", "費城半導體", "^SOX", "NASDAQSOX", null),
            new Series("NASDAQ", "那斯達克", "^IXIC", "NASDAQCOM", null),
            new Series("SP500", "標普 500", "^GSPC", "SP500", null),
            new Series("DJI", "道瓊工業", "^DJI", "DJIA", null),
            new Series("TSM", "台積電 ADR", "TSM", null, null),
            new Series("US10Y", "美債 10 年殖利率", "^TNX", "DGS10", null),
            new Series("KOSPI", "韓國綜合", "^KS11", null, ECOS_KOSPI));

    private final GlobalClient client;
    private final GlobalRepository repository;

    private final String ecosKey;

    /** FRED 官方 API 金鑰（GitHub Secret FRED_API_KEY → APP_FRED_KEY）；沒有就不定案（fredgraph.csv 從 GitHub Actions 會逾時） */
    private final String fredKey;

    public GlobalMarketJob(GlobalClient client, GlobalRepository repository,
            @org.springframework.beans.factory.annotation.Value("${app.fred.key:}") String fredKey,
            @org.springframework.beans.factory.annotation.Value("${app.ecos.key:}") String ecosKey) {
        this.ecosKey = ecosKey == null ? "" : ecosKey.strip();
        this.client = client;
        this.repository = repository;
        this.fredKey = fredKey == null ? "" : fredKey.strip();
    }

    @Override
    public String key() {
        return "global-markets";
    }

    @Override
    public String name() {
        return "海外行情";
    }

    @Override
    public String description() {
        return "美股指數（費半、那斯達克、標普、道瓊）、台積電 ADR、美債 10Y、韓股 KOSPI 日收盤；"
                + "Yahoo 暫定、FRED 官方值定案；補齊最近 " + LOOKBACK_DAYS + " 天";
    }

    @Override
    public String defaultCron() {
        // 07:15：美股已收盤（盤前報告用）；22:15：KOSPI 當天收盤、FRED 前一天定案
        return "0 15 7,22 * * *";
    }

    @Override
    public void run(JobContext ctx) {
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Taipei"));
        LocalDate start = today.minusDays(LOOKBACK_DAYS);
        int added = 0;
        int settled = 0;
        int failed = 0;
        ctx.log(fredKey.isEmpty() ? "FRED：沒有金鑰（GitHub Secret FRED_API_KEY），只存 Yahoo 暫定值、這次不定案"
                : "FRED：使用官方 API");
        for (Series s : SERIES) {
            try {
                added += yahoo(ctx, s, start, today);
                if (s.fred() != null && !fredKey.isEmpty()) {
                    settled += fred(ctx, s, start, today);
                }
                if (s.ecos() != null) {
                    settled += ecos(ctx, s, start, today);
                }
            } catch (GlobalException e) {
                if (e.isBlocked()) {
                    ctx.log("來源拒絕請求（403／429），立刻停止；已新增 " + added + "、定案 " + settled);
                    throw e;
                }
                // 單一代號連不上（逾時、404）不影響其他代號；下次排程會補
                failed++;
                ctx.log("WARN " + s.name() + "：" + e.getMessage() + "，這次略過");
            }
        }
        ctx.log("完成：新增 " + added + " 筆暫定值、定案 " + settled + " 筆"
                + (failed > 0 ? "；" + failed + " 個代號失敗" : ""));
        if (failed == SERIES.size()) {
            throw new IllegalStateException("所有代號都失敗");
        }
    }

    private int yahoo(JobContext ctx, Series s, LocalDate start, LocalDate today) {
        Parsed y = GlobalParsers.yahoo(client.json(yahooUrl(s.yahoo(), start, today)), s.yahoo(), Instant.now());
        if (y.problem() != null) {
            ctx.log("WARN " + s.name() + "（Yahoo）：" + y.problem() + "，這次略過");
            return 0;
        }
        int n = 0;
        for (Bar b : y.bars()) {
            if (b.close() != null && repository.insertProvisional(s.symbol(), b.date(), b.close(), b.changePct())) {
                n++;
            }
        }
        Bar last = y.bars().isEmpty() ? null : y.bars().get(y.bars().size() - 1);
        ctx.log(s.name() + "（Yahoo）：" + y.bars().size() + " 個場次，新增 " + n
                + (last == null ? "" : "；最新 " + last.date() + " 收 " + last.close()));
        return n;
    }

    private int fred(JobContext ctx, Series s, LocalDate start, LocalDate today) {
        Parsed f = GlobalParsers.fredJson(client.json(fredApiUrl(s.fred(), start, today, fredKey)), start, today);
        if (f.problem() != null) {
            ctx.log("WARN " + s.name() + "（FRED " + s.fred() + "）：" + f.problem() + "，這次不定案");
            return 0;
        }
        int n = 0;
        for (Bar b : f.bars()) {
            n += repository.settle(s.symbol(), b.date(), b.close(), b.changePct(), "fred");
        }
        if (n > 0) {
            ctx.log(s.name() + "（FRED）：定案 " + n + " 天");
        }
        return n;
    }

    static String yahooUrl(String symbol, LocalDate start, LocalDate end) {
        long p1 = start.atStartOfDay().toEpochSecond(ZoneOffset.UTC);
        long p2 = end.plusDays(2).atStartOfDay().toEpochSecond(ZoneOffset.UTC);
        return "https://query1.finance.yahoo.com/v8/finance/chart/" + URLEncoder.encode(symbol, StandardCharsets.UTF_8)
                + "?interval=1d&period1=" + p1 + "&period2=" + p2;
    }

    private int ecos(JobContext ctx, Series s, LocalDate start, LocalDate today) {
        boolean sample = ecosKey.isEmpty();
        LocalDate from = sample ? today.minusDays(ECOS_SAMPLE_DAYS) : start;
        int rows = sample ? 10 : 100;
        Parsed e = GlobalParsers.ecos(client.json(ecosUrl(sample ? ECOS_SAMPLE : ecosKey, s.ecos(), from, today, rows)),
                s.ecos(), from, today);
        if (e.problem() != null) {
            ctx.log("WARN " + s.name() + "（ECOS）：" + e.problem() + "，這次不定案");
            return 0;
        }
        int n = 0;
        for (Bar b : e.bars()) {
            n += repository.settle(s.symbol(), b.date(), b.close(), b.changePct(), "ecos");
        }
        if (n > 0) {
            ctx.log(s.name() + "（ECOS" + (sample ? " 試用金鑰" : "") + "）：定案 " + n + " 天");
        }
        return n;
    }

    static String ecosUrl(String key, String item, LocalDate start, LocalDate end, int rows) {
        java.time.format.DateTimeFormatter f = java.time.format.DateTimeFormatter.BASIC_ISO_DATE;
        return "https://ecos.bok.or.kr/api/StatisticSearch/" + URLEncoder.encode(key, StandardCharsets.UTF_8)
                + "/json/kr/1/" + rows + "/802Y001/D/" + start.format(f) + "/" + end.format(f) + "/" + item;
    }

    static String fredApiUrl(String series, LocalDate start, LocalDate end, String key) {
        return "https://api.stlouisfed.org/fred/series/observations?series_id=" + series + "&file_type=json"
                + "&observation_start=" + start + "&observation_end=" + end + "&api_key="
                + URLEncoder.encode(key, StandardCharsets.UTF_8);
    }

}
