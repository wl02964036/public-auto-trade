package com.autotrade.analyst;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableSet;
import java.util.TreeSet;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import com.autotrade.collect.MarketDataRepository;
import com.autotrade.global.NewsHighlights;
import com.autotrade.mystock.MyStockModels.Broker;
import com.autotrade.mystock.MyStockModels.Lot;
import com.autotrade.mystock.MyStockModels.LotKind;
import com.autotrade.mystock.MyStockModels.UserStock;
import com.autotrade.mystock.MyStockService;
import com.autotrade.screen.StockSeries;
import com.autotrade.screen.StockSeries.Bar;

/**
 * AI 分析師的資料包：把分析要用的數字從資料庫整理好、算好（漲跌停、均線、賣壓區、持股現值），
 * 並標出每檔資料的齊備度。AI 只讀這份資料包，不碰資料庫、不自己算價格。
 * <p>
 * 齊備度規則（缺任一項就不准給買進建議，由程式判定，不靠 AI 自律）：
 * 以加權指數最新交易日為基準日 D —
 * 股價、法人、融資融券、本益比都要是 D 的資料；月營收要是「應已公布的最新月份」
 * （每月 10 日前公布上個月，所以 D 在 11 日以後要有上個月，否則要有上上個月）。
 * ETF 沒有本益比與月營收，不檢查這兩項。
 */
@Service
public class DataPackService {

    /** 日 K 抓多久（日曆天）：週 MA20 要 20 週以上、量價分布 120 個交易日 */
    static final int BAR_DAYS = 220;
    static final int ZONE_DAYS = 120;
    static final double ZONE_BUCKET_PCT = 2.0;
    static final int NEWS_DAYS = 3;

    private final JdbcTemplate jdbc;
    private final MarketDataRepository marketData;
    private final MyStockService myStocks;
    private final com.autotrade.global.GlobalRepository global;
    private final AnalystRepository analyst;
    private final SimService sims;
    /** 同時建幾檔股票的資料（每檔要查十幾次資料庫，GitHub Actions 到資料庫的往返時間累積起來很久）；要小於連線池大小 */
    private int threads = 4;

    private com.autotrade.events.MarketNoteRepository marketNotes;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setMarketNotes(com.autotrade.events.MarketNoteRepository marketNotes) {
        this.marketNotes = marketNotes;
    }

    public DataPackService(JdbcTemplate jdbc, MarketDataRepository marketData, MyStockService myStocks,
            com.autotrade.global.GlobalRepository global, AnalystRepository analyst, SimService sims,
            @org.springframework.beans.factory.annotation.Value("${app.analyst.pack-threads:4}") int threads) {
        this.threads = Math.max(1, threads);
        this.sims = sims;
        this.jdbc = jdbc;
        this.marketData = marketData;
        this.myStocks = myStocks;
        this.global = global;
        this.analyst = analyst;
    }

    /** 整份資料包：大盤、預算與持股、每檔股票（本人的自選股）、選股候選、過去成績 */
    public Map<String, Object> build(long userId) {
        return build(userId, true);
    }

    /**
     * @param full false = 只有基準日、大盤、預算與自選股（存報告時驗證用）：不建選股候選與過去成績，
     *             候選股由驗證時逐檔查，省下 20 多檔股票的查詢
     */
    public Map<String, Object> build(long userId, boolean full) {
        LocalDate d = dataDate();
        Map<String, Object> pack = new LinkedHashMap<>();
        pack.put("dataDate", d == null ? null : d.toString());
        pack.put("generatedAt", java.time.OffsetDateTime.now(ZoneId.of("Asia/Taipei")).toString());
        if (d == null) {
            pack.put("error", "資料庫沒有加權指數資料，無法判定基準日");
            return pack;
        }
        pack.put("market", market(d));
        pack.put("global", global());
        pack.put("usNews", usNews());

        Broker broker = myStocks.broker(userId);
        Long budget = myStocks.budget(userId);
        List<UserStock> stocks = myStocks.list(userId);
        List<Map<String, Object>> list = new ArrayList<>();
        long holdingCost = 0;
        long normalCost = 0;
        long holdingValue = 0;
        List<Map<String, Object>> built = stocks(stocks.stream().map(UserStock::stockId).toList(), d);
        for (int i = 0; i < stocks.size(); i++) {
            UserStock s = stocks.get(i);
            Map<String, Object> m = built.get(i);
            m.put("note", s.note());
            if (s.dca() != null) {
                m.put("dca", Map.of("amount", s.dca().amount(), "dayOfMonth", s.dca().dayOfMonth()));
            }
            if (!s.lots().isEmpty()) {
                Map<String, Object> h = holding(s, (Double) m.get("close"), broker);
                if (!PriceMath.isEtf(s.stockId())) {
                    h.put("trailing", trailing(s.stockId(), d, null));
                }
                m.put("holding", h);
                holdingCost += ((Number) h.get("cost")).longValue();
                normalCost += Math.round(s.lots().stream().filter(l -> l.kind() == LotKind.NORMAL)
                        .mapToDouble(l -> l.cost().doubleValue()).sum());
                if (h.get("value") != null) {
                    holdingValue += ((Number) h.get("value")).longValue();
                }
            }
            list.add(m);
        }
        Map<String, Object> portfolio = new LinkedHashMap<>();
        // 可投入 = 預算 + 已實現損益（含已入帳現金股利）− 一般持股成本；定期定額另外從薪水扣，不占預算
        long realized = myStocks.realizedCash(userId);
        Long available = budget == null ? null : budget + realized - normalCost;
        portfolio.put("budget", budget);
        portfolio.put("holdingCost", holdingCost);
        portfolio.put("dcaCost", holdingCost - normalCost);
        portfolio.put("realized", realized);
        portfolio.put("holdingValue", holdingValue);
        portfolio.put("available", available);
        // 每個分批計畫碰到停損最多虧多少（總資產 = 可投入 + 持股現值，的 1%）
        portfolio.put("riskPerPlan", available == null ? null : PositionPlan.riskLimit(available + holdingValue));
        portfolio.put("broker", Map.of("name", broker.broker(), "feeDiscount", broker.feeDiscount(), "minFee",
                broker.minFee()));
        // 產業曝險（持股現值依產業加總；ETF 另列）
        List<IndustryExposure.Position> positions = new ArrayList<>();
        for (Map<String, Object> m : list) {
            if (m.get("holding") instanceof Map<?, ?> h && h.get("value") instanceof Number v) {
                positions.add(new IndustryExposure.Position((String) m.get("stockId"), (String) m.get("name"),
                        (String) m.get("industry"), v.longValue()));
            }
        }
        portfolio.put("industryExposure",
                IndustryExposure.of(positions, available));
        // 上一份報告的分批計畫（這次要延續、修改或放棄；沒寫就放掉）
        portfolio.put("plans", withWaiting(analyst.latestPlans(), d));
        pack.put("portfolio", portfolio);
        pack.put("stocks", list);
        // AI 帳戶（AI 自己管的模擬帳戶）
        Map<String, Object> sim = simAccount(userId, d, analyst.latestSimPlans());
        pack.put("simAccount", sim);
        pack.put("events", events(userId, d));
        // 市場大事（管理員記的，已確認的才算）
        pack.put("marketNotes", marketNotes == null ? List.of() : marketNotes.forPack(userId, d));
        if (!full) {
            return pack;
        }
        // 每日選股的候選：追蹤清單裡不在自選股的股票，加上熱門股前 20 名（選股候選資料排程補齊資料）
        java.util.Set<String> seen = new java.util.HashSet<>();
        stocks.forEach(s -> seen.add(s.stockId()));
        List<Map<String, Object>> candidates = new ArrayList<>();
        List<String> ids = new ArrayList<>(
                jdbc.queryForList("SELECT stock_id FROM watch_stock ORDER BY stock_id", String.class));
        ids.addAll(marketData.hotCandidates(com.autotrade.collect.CandidateDataJob.TOP));
        List<String> fresh = ids.stream().filter(seen::add).toList();
        java.util.Set<String> watched = new java.util.HashSet<>(
                jdbc.queryForList("SELECT stock_id FROM watch_stock", String.class));
        for (Map<String, Object> c : stocks(fresh, d)) {
            // 候選很多，新聞只留最近 5 則（AI 要細看再打開連結）
            if (c.get("news") instanceof List<?> news && news.size() > 5) {
                c.put("news", news.subList(0, 5));
            }
            c.put("source", watched.contains((String) c.get("stockId")) ? "watchlist" : "hot-rank");
            candidates.add(c);
        }
        pack.put("candidates", candidates);
        // AI 帳戶持股不在自選股與候選裡的，補上個股資料（AI 要決定賣不賣）
        List<Map<String, Object>> simStocks = new ArrayList<>();
        List<String> simIds = ((List<?>) sim.get("holdings")).stream()
                .map(h -> (String) ((Map<?, ?>) h).get("stockId")).filter(seen::add).toList();
        for (Map<String, Object> c : stocks(simIds, d)) {
            if (c.get("news") instanceof List<?> news && news.size() > 5) {
                c.put("news", news.subList(0, 5));
            }
            simStocks.add(c);
        }
        sim.put("stocks", simStocks);
        pack.put("track", track());
        return pack;
    }

    /**
     * 模擬帳戶的狀態：現金、持股（含移動停損）、分批計畫、產業曝險。
     *
     * @param userId 帳戶的擁有者（AI 帳戶 = 管理員；多空辯論帳戶 = 原本的 AI 帳戶）
     * @param plans  上一份的分批計畫
     */
    Map<String, Object> simAccount(long userId, LocalDate d, List<Map<String, Object>> plans) {
        Map<String, Object> sim = new LinkedHashMap<>();
        sim.put("ownerId", userId);
        sims.snapshotIfOpened(userId, d, 10, 10).ifPresentOrElse(snap -> {
            sim.putAll(snap);
            sim.remove("curve");
            sim.put("plans", withWaiting(plans, d));
            if (snap.get("total") instanceof Number total) {
                sim.put("riskPerPlan", PositionPlan.riskLimit(total.doubleValue()));
            }
            addTrailing(userId, sim, d);
            sim.put("industryExposure", simExposure(sim));
        }, () -> {
            sim.put("opened", false);
            sim.put("holdings", List.of());
        });
        return sim;
    }

    /** AI 帳戶的產業曝險（產業從 stock_info 查） */
    @SuppressWarnings("unchecked")
    private Map<String, Object> simExposure(Map<String, Object> sim) {
        List<IndustryExposure.Position> positions = new ArrayList<>();
        for (Map<String, Object> h : (List<Map<String, Object>>) sim.getOrDefault("holdings", List.of())) {
            if (h.get("value") instanceof Number v) {
                String id = (String) h.get("stockId");
                List<String> ind = jdbc.queryForList("SELECT industry FROM stock_info WHERE stock_id = ?", String.class,
                        id);
                positions.add(new IndustryExposure.Position(id, (String) h.get("name"),
                        ind.isEmpty() ? null : ind.get(0), v.longValue()));
            }
        }
        Object cash = sim.get("cash");
        return IndustryExposure.of(positions, cash instanceof Number n ? n.longValue() : null);
    }

    /** 行事曆放未來幾天（日曆天） */
    static final int EVENT_DAYS = 14;

    /**
     * 基準日之後兩週的事件：總經、法規期限、休市，以及自選股、追蹤清單、AI 帳戶、熱門股前 20 名的除權息、股利發放、法說會。
     */
    List<Map<String, Object>> events(long userId, LocalDate d) {
        return jdbc.queryForList("""
                SELECT to_char(e.event_date, 'YYYY-MM-DD') AS date, e.kind, nullif(e.stock_id, '') AS "stockId",
                       i.stock_name AS name, e.title, left(e.detail, 300) AS detail, e.amount, e.time_text AS time
                FROM market_event e LEFT JOIN stock_info i ON i.stock_id = e.stock_id
                WHERE e.event_date > ? AND e.event_date <= ?
                  AND (e.stock_id = ''
                       OR e.stock_id IN (SELECT stock_id FROM user_stock WHERE user_id = ? AND archived_at IS NULL)
                       OR e.stock_id IN (SELECT stock_id FROM watch_stock)
                       OR e.stock_id IN (SELECT l.stock_id FROM user_lot l JOIN app_user u ON u.id = l.user_id
                                         WHERE u.ai_owner_id = ?)
                       OR e.stock_id IN (SELECT stock_id FROM hot_rank
                                         WHERE trade_date = (SELECT max(trade_date) FROM hot_rank) AND rank <= ?))
                ORDER BY e.event_date, CASE WHEN e.stock_id = '' THEN 0 ELSE 1 END, e.kind, e.stock_id
                """, java.sql.Date.valueOf(d), java.sql.Date.valueOf(d.plusDays(EVENT_DAYS)), userId, userId,
                com.autotrade.collect.CandidateDataJob.TOP);
    }

    /** 估值位置看過去幾年（日曆天） */
    static final int VALUATION_YEARS = 5;
    /** 至少要有這麼多天的本益比／淨值比，估值位置才有意義（約一年） */
    static final int VALUATION_MIN_DAYS = 245;

    /**
     * 估值位置（巴菲特的「安全邊際」）：今天的本益比、淨值比在自己過去 5 年的第幾百分位（0 = 最便宜、100 = 最貴）。
     * 只跟自己的歷史比；資料不到一年就不給。
     */
    private void addValuationPercentile(String id, LocalDate d, Map<String, Object> v) {
        double per = v.get("per") instanceof Number n ? n.doubleValue() : -1;
        double pbr = v.get("pbr") instanceof Number n ? n.doubleValue() : -1;
        Map<String, Object> r = jdbc.queryForMap("""
                SELECT count(*) FILTER (WHERE per > 0) AS nper, count(*) FILTER (WHERE per > 0 AND per < ?) AS bper,
                       count(*) FILTER (WHERE pbr > 0) AS npbr, count(*) FILTER (WHERE pbr > 0 AND pbr < ?) AS bpbr
                FROM stock_valuation WHERE stock_id = ? AND trade_date > ? AND trade_date <= ?
                """, per, pbr, id, Date.valueOf(d.minusYears(VALUATION_YEARS)), Date.valueOf(d));
        long nPer = ((Number) r.get("nper")).longValue();
        long nPbr = ((Number) r.get("npbr")).longValue();
        if (per > 0 && nPer >= VALUATION_MIN_DAYS) {
            v.put("perPercentile", Math.round(((Number) r.get("bper")).doubleValue() * 100 / nPer));
        }
        if (pbr > 0 && nPbr >= VALUATION_MIN_DAYS) {
            v.put("pbrPercentile", Math.round(((Number) r.get("bpbr")).doubleValue() * 100 / nPbr));
        }
        long n = Math.max(nPer, nPbr);
        if (n >= VALUATION_MIN_DAYS) {
            v.put("historyYears", Math.round(n / 24.5) / 10.0);
        }
    }

    /** 移動停損：從最高收盤回落幾 % 就出場 */
    static final double TRAILING_PCT = 8;
    /** 移動停損看最近幾個交易日的最高收盤 */
    static final int TRAILING_DAYS = 60;

    /**
     * 分批計畫第一批等了幾個交易日：從計畫開始（或上次重新評估）的隔天算到基準日；已經買到任何一批就是 null。
     * 等滿 {@link PositionPlan#REVIEW_AFTER_DAYS} 天，這次報告就要重新評估。
     */
    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> withWaiting(List<Map<String, Object>> plans, LocalDate d) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> p : plans) {
            Map<String, Object> m = new LinkedHashMap<>(p);
            boolean filled = p.get("tranches") instanceof List<?> l
                    && l.stream().anyMatch(t -> t instanceof Map<?, ?> tm && Boolean.TRUE.equals(tm.get("done")));
            LocalDate from = parseDate(p.get("since"));
            LocalDate reviewed = parseDate(p.get("reviewedAt"));
            if (reviewed != null && (from == null || reviewed.isAfter(from))) {
                from = reviewed;
            }
            Integer waited = null;
            if (!filled && from != null) {
                waited = jdbc.queryForObject("""
                        SELECT count(*) FROM index_daily WHERE index_id = 'TAIEX' AND trade_date > ? AND trade_date <= ?
                        """, Integer.class, Date.valueOf(from), Date.valueOf(d));
            }
            m.put("waitingDays", waited);
            out.add(m);
        }
        return out;
    }

    private static LocalDate parseDate(Object o) {
        if (o == null) {
            return null;
        }
        try {
            return LocalDate.parse(o.toString());
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** AI 帳戶持股的移動停損：從這次買進的第一筆成交日起算。大盤 ETF 是核心、不設移動停損，不給（給了 AI 會每天解釋「只供參考」） */
    @SuppressWarnings("unchecked")
    private void addTrailing(long ownerId, Map<String, Object> sim, LocalDate d) {
        for (Map<String, Object> h : (List<Map<String, Object>>) sim.getOrDefault("holdings", List.of())) {
            String id = (String) h.get("stockId");
            if (PriceMath.isEtf(id)) {
                continue;
            }
            Date first = jdbc.queryForObject("""
                    SELECT min(o.trade_date) FROM sim_order o JOIN app_user u ON u.id = o.user_id
                    WHERE u.ai_owner_id = ? AND o.stock_id = ? AND o.side = 'BUY' AND o.status = 'FILLED'
                    """, Date.class, ownerId, id);
            h.put("trailing", trailing(id, d, first == null ? null : first.toLocalDate()));
        }
    }

    /**
     * 移動停損的參考：最近 {@value #TRAILING_DAYS} 個交易日（買進之後）的最高收盤，以及從那裡回落 {@value #TRAILING_PCT}%
     * 的價位（對齊跳動單位）。除權息日之前的收盤先還原（乘上 參考價÷除權息前收盤），不然除息後停損價會偏高。
     */
    private Map<String, Object> trailing(String id, LocalDate d, LocalDate notBefore) {
        Date start = jdbc.queryForObject("""
                SELECT min(trade_date) FROM (SELECT trade_date FROM index_daily
                WHERE index_id = 'TAIEX' AND trade_date <= ? ORDER BY trade_date DESC LIMIT ?) x
                """, Date.class, Date.valueOf(d), TRAILING_DAYS);
        LocalDate from = start == null ? d : start.toLocalDate();
        if (notBefore != null && notBefore.isAfter(from)) {
            from = notBefore;
        }
        List<Map<String, Object>> top = jdbc.queryForList("""
                SELECT to_char(s.trade_date, 'YYYY-MM-DD') AS date, round(s.close * x.f, 2) AS close, x.f < 1 AS adjusted
                FROM stock_daily s CROSS JOIN LATERAL (
                    SELECT coalesce(exp(sum(ln(r.after_price / r.before_price))), 1)::numeric AS f
                    FROM stock_dividend_result r WHERE r.stock_id = s.stock_id AND r.ex_date > s.trade_date
                        AND r.ex_date <= ? AND r.before_price > 0 AND r.after_price > 0) x
                WHERE s.stock_id = ? AND s.trade_date BETWEEN ? AND ? AND s.close > 0
                ORDER BY s.close * x.f DESC, s.trade_date DESC LIMIT 1
                """, Date.valueOf(d), id, Date.valueOf(from), Date.valueOf(d));
        if (top.isEmpty()) {
            return null;
        }
        BigDecimal high = (BigDecimal) top.get(0).get("close");
        BigDecimal stop = PriceMath.floorToTick(
                high.multiply(BigDecimal.valueOf(1 - TRAILING_PCT / 100)), PriceMath.isEtf(id));
        Map<String, Object> t = new LinkedHashMap<>();
        t.put("from", from.toString());
        t.put("highClose", high);
        t.put("highDate", top.get(0).get("date"));
        t.put("pct", TRAILING_PCT);
        t.put("stop", stop);
        if (Boolean.TRUE.equals(top.get(0).get("adjusted"))) {
            t.put("note", "highClose 與 stop 已扣掉除權息");
        }
        return t;
    }

    /** 過去判斷的成績與還在期間內的判斷、核准的規則與最近筆記（AI 反省用） */
    private Map<String, Object> track() {
        Map<String, Object> t = new LinkedHashMap<>();
        t.put("stats", analyst.stats());
        t.put("recent", analyst.recentEvaluated(20));
        t.put("open", analyst.openCalls(30));
        t.put("lessons", analyst.lessonsForPack(15));
        t.put("weeklyAdjustments", analyst.latestWeeklyAdjustments());
        t.put("note", "stats／recent 是已定輸贏的判斷（同一檔連續相同的判斷只算一次）；樣本少於 10 筆不要歸納規則。"
                + "勝負看期滿那天（horizonDays 個交易日後）的漲跌 retAtHorizon，不是 5 日或 20 日；"
                + "stats 的 relWin／relLoss／relFlat 是跟同期 0050 比的對錯（0050 本身與沒成交的不算）；"
                + "買進的 tradeRet 是從成交價算到期滿或碰到停損，跟從基準日收盤算的 ret5d 不同。"
                + "RULE 是管理員核准的規則，必須遵守；NOTE 是你之前的觀察，僅供參考；"
                + "weeklyAdjustments 是上一份週報訂的調整，要照做，但不能違反 PROMPT.md 的規則");
        return t;
    }

    /** 美股新聞（finnhub 原文）：大盤最近 36 小時 15 則、每檔個股最近 72 小時 5 則（去掉農場標題），
     * hot 是最近 48 小時很多篇在報的事；時間是台北時間 */
    private Map<String, Object> usNews() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("note", "第三方（finnhub）原文轉錄，不得引用其中的數字；請在報告 usNewsImpact 註明有沒有因此改變判斷");
        out.put("hot", hotNews());
        out.put("market", usNewsRows("-", 36, 15));
        Map<String, Object> company = new LinkedHashMap<>();
        for (String s : com.autotrade.global.UsNewsJob.SYMBOLS) {
            company.put(s, usNewsRows(s, 72, 5));
        }
        out.put("company", company);
        return out;
    }

    private List<Map<String, Object>> usNewsRows(String symbol, int hours, int limit) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT to_char(published_at AT TIME ZONE 'Asia/Taipei', 'YYYY-MM-DD HH24:MI') AS time, source,
                       headline AS title, left(summary, 200) AS summary, url
                FROM us_news WHERE symbol = ? AND published_at > now() - make_interval(hours => ?)
                ORDER BY published_at DESC LIMIT ?
                """, symbol, hours, limit * 6);
        List<Map<String, Object>> good = rows.stream()
                .filter(r -> !NewsHighlights.noise(String.valueOf(r.get("title")))).limit(limit).toList();
        return good.isEmpty() ? rows.stream().limit(limit).toList() : good;
    }

    /** 最近 48 小時很多篇在報的事（最多 5 件），跟再之前 14 天比哪些關鍵字突然變多 */
    private List<Map<String, Object>> hotNews() {
        List<NewsHighlights.Article> recent = jdbc.query("""
                SELECT to_char(published_at AT TIME ZONE 'Asia/Taipei', 'YYYY-MM-DD HH24:MI'), symbol, source, headline, url
                FROM us_news WHERE published_at > now() - interval '48 hours' ORDER BY published_at DESC, id
                """, (rs, i) -> new NewsHighlights.Article(rs.getString(1), rs.getString(2), rs.getString(3),
                rs.getString(4), rs.getString(5)));
        List<String> before = jdbc.queryForList("""
                SELECT headline FROM us_news
                WHERE published_at BETWEEN now() - interval '16 days' AND now() - interval '48 hours'
                """, String.class);
        return NewsHighlights.pick(recent, before, 5).stream().map(e -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("articles", e.articles());
            m.put("keywords", e.keywords());
            m.put("top", e.top().stream().map(a -> Map.of("time", a.time(), "source", String.valueOf(a.source()),
                    "title", a.title(), "url", a.url())).toList());
            return m;
        }).toList();
    }

    /** 海外行情：每個代號最近 5 筆（新到舊）；settled=false 是 Yahoo 暫定值 */
    private Map<String, Object> global() {
        Map<String, Object> g = new LinkedHashMap<>();
        for (com.autotrade.global.GlobalMarketJob.Series s : com.autotrade.global.GlobalMarketJob.SERIES) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", s.name());
            m.put("rows", global.latest(s.symbol(), 5));
            if (s.symbol().equals("KOSPI")) {
                m.put("note", "KOSPI 收盤（台北 14:30）晚於台股，同一天是同期不是領先；預測台股請用前一個交易日");
            }
            if (s.symbol().equals("US10Y")) {
                m.put("note", "單位是殖利率 %，changePct 是殖利率本身的漲跌幅");
            }
            g.put(s.symbol(), m);
        }
        return g;
    }

    /** 基準日：加權指數最新的交易日 */
    public LocalDate dataDate() {
        Date v = jdbc.queryForObject("SELECT max(trade_date) FROM index_daily WHERE index_id = 'TAIEX'", Date.class);
        return v == null ? null : v.toLocalDate();
    }

    // ---------------------------------------------------------------- 大盤

    private Map<String, Object> market(LocalDate d) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (String[] idx : new String[][] { { "TAIEX", "taiex" }, { "TPEx", "tpex" } }) {
            List<Map<String, Object>> rows = jdbc.queryForList("""
                    SELECT trade_date, close, change, turnover_value FROM index_daily
                    WHERE index_id = ? AND trade_date <= ? ORDER BY trade_date DESC LIMIT 1
                    """, idx[0], Date.valueOf(d));
            if (!rows.isEmpty()) {
                Map<String, Object> r = rows.get(0);
                double close = num(r.get("close"));
                Double change = r.get("change") == null ? null : num(r.get("change"));
                Map<String, Object> v = new LinkedHashMap<>();
                v.put("date", r.get("trade_date").toString());
                v.put("close", close);
                v.put("change", change);
                v.put("changePct", change == null ? null : pct(change, close - change));
                v.put("turnoverYi", r.get("turnover_value") == null ? null
                        : Math.round(num(r.get("turnover_value")) / 1e6) / 100.0);
                m.put(idx[1], v);
            }
        }
        // 大盤三大法人（億元）；外資含外資自營商、自營商含自行買賣與避險（不含 total 合計列）
        Map<String, Object> insti = new LinkedHashMap<>();
        jdbc.query("SELECT investor, buy - sell AS net FROM market_institutional WHERE trade_date = ?", rs -> {
            String g = group(rs.getString(1));
            if (g != null) {
                insti.merge(g, rs.getLong(2) / 1e8, (a, b) -> (Double) a + (Double) b);
            }
        }, Date.valueOf(d));
        insti.replaceAll((k, v) -> Math.round((Double) v * 100) / 100.0);
        m.put("institutionalYi", insti.isEmpty() ? null : insti);
        m.put("institutionalDate", insti.isEmpty() ? null : d.toString());
        m.put("futuresNight", futuresNight(d));
        m.put("foreignFlows", foreignFlows(d));
        return m;
    }

    /**
     * 外資動向的輔助指標（基準日往前 10 個交易日）：台指期外資淨未平倉（多 − 空，口；負數 = 淨空單）與當天增減，
     * 新台幣匯率（臺灣銀行即期買賣中價；數字變大 = 新台幣貶值）與當天漲跌。
     */
    private Map<String, Object> foreignFlows(LocalDate d) {
        Map<String, Object> m = new LinkedHashMap<>();
        List<Map<String, Object>> fut = jdbc.queryForList("""
                SELECT to_char(trade_date, 'YYYY-MM-DD') AS date, sum(long_oi - short_oi) AS "netOi"
                FROM futures_institutional WHERE trade_date <= ? AND investor LIKE '外資%'
                GROUP BY trade_date ORDER BY trade_date DESC LIMIT 11
                """, Date.valueOf(d));
        java.util.Collections.reverse(fut);
        List<Map<String, Object>> futOut = new ArrayList<>();
        for (int i = 1; i < fut.size(); i++) {
            long now = ((Number) fut.get(i).get("netOi")).longValue();
            long prev = ((Number) fut.get(i - 1).get("netOi")).longValue();
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("date", fut.get(i).get("date"));
            r.put("netOi", now);
            r.put("change", now - prev);
            futOut.add(r);
        }
        m.put("futuresForeignNetOi", futOut);
        List<Map<String, Object>> fx = jdbc.queryForList("""
                SELECT to_char(trade_date, 'YYYY-MM-DD') AS date, round((spot_buy + spot_sell) / 2, 4) AS mid
                FROM fx_daily WHERE currency = 'USD' AND trade_date <= ? ORDER BY trade_date DESC LIMIT 11
                """, Date.valueOf(d));
        java.util.Collections.reverse(fx);
        List<Map<String, Object>> fxOut = new ArrayList<>();
        for (int i = 1; i < fx.size(); i++) {
            double now = ((Number) fx.get(i).get("mid")).doubleValue();
            double prev = ((Number) fx.get(i - 1).get("mid")).doubleValue();
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("date", fx.get(i).get("date"));
            r.put("usdTwd", now);
            r.put("change", Math.round((now - prev) * 10000) / 10000.0);
            fxOut.add(r);
        }
        m.put("usdTwd", fxOut);
        return m;
    }

    /**
     * 基準日之後的台指期夜盤（基準日 15:00～隔天 05:00，所屬交易日是下一個交易日）；還沒收盤或還沒收到就是 null。
     * 漲跌是跟基準日一般時段的結算價比。
     */
    private Map<String, Object> futuresNight(LocalDate d) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT to_char(trade_date, 'YYYY-MM-DD') AS "forTradeDate", contract, open, high, low, close, change,
                       change_pct AS "changePct", volume
                FROM futures_night WHERE trade_date > ? ORDER BY trade_date LIMIT 1
                """, Date.valueOf(d));
        if (rows.isEmpty()) {
            return null;
        }
        Map<String, Object> m = new LinkedHashMap<>(rows.get(0));
        m.put("session", d + " 15:00～隔天 05:00");
        zeroChangeIsMissing(m);
        return m;
    }

    /**
     * 資料源偶爾把夜盤漲跌給成 0（例：2026-11-27 那盤收 39,492、漲跌 0.00），當成「沒有資料」，
     * 免得 AI 把缺值當成「夜盤沒跌」而讓連跌煞車失效。
     */
    static void zeroChangeIsMissing(Map<String, Object> m) {
        if (m.get("change") instanceof Number c && c.doubleValue() == 0
                && m.get("changePct") instanceof Number p && p.doubleValue() == 0) {
            m.put("change", null);
            m.put("changePct", null);
            m.put("note", "資料源這盤沒給漲跌（0.00 視為缺值），夜盤漲跌當作無資料");
        }
    }

    private static String group(String investor) {
        return switch (investor) {
            case "Foreign_Investor", "Foreign_Dealer_Self" -> "foreign";
            case "Investment_Trust" -> "trust";
            case "Dealer_self", "Dealer_Hedging", "Dealer" -> "dealer";
            default -> null;
        };
    }

    /**
     * 多檔股票的資料，結果順序跟 ids 一樣。同時建 {@link #threads} 檔（內容跟一檔一檔建完全相同，只是比較快）。
     */
    List<Map<String, Object>> stocks(List<String> ids, LocalDate d) {
        if (threads <= 1 || ids.size() <= 1) {
            return ids.stream().map(id -> stock(id, d)).collect(java.util.stream.Collectors.toCollection(ArrayList::new));
        }
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors
                .newFixedThreadPool(Math.min(threads, ids.size()));
        try {
            List<java.util.concurrent.Future<Map<String, Object>>> futures = new ArrayList<>();
            for (String id : ids) {
                futures.add(pool.submit(() -> stock(id, d)));
            }
            List<Map<String, Object>> out = new ArrayList<>();
            for (java.util.concurrent.Future<Map<String, Object>> f : futures) {
                out.add(f.get());
            }
            return out;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("建資料包被中斷", e);
        } catch (java.util.concurrent.ExecutionException e) {
            if (e.getCause() instanceof RuntimeException r) {
                throw r;
            }
            throw new IllegalStateException(e.getCause());
        } finally {
            pool.shutdownNow();
        }
    }

    /** 測試用：改成一檔一檔建 */
    void setThreads(int n) {
        this.threads = Math.max(1, n);
    }

    // ---------------------------------------------------------------- 個股

    /** 一檔的數字與齊備度 */
    @SuppressWarnings("unchecked")
    public Map<String, Object> stock(String id, LocalDate d) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("stockId", id);
        boolean etf = PriceMath.isEtf(id);
        m.put("etf", etf);
        jdbc.query("SELECT stock_name, market, industry FROM stock_info WHERE stock_id = ?", rs -> {
            m.put("name", rs.getString(1));
            m.put("market", rs.getString(2));
            m.put("industry", rs.getString(3));
        }, id);

        Map<String, Object> completeness = new LinkedHashMap<>();
        List<String> missing = new ArrayList<>();

        // 股價：原始價給收盤、漲跌停；還原價給均線與量價分布
        LocalDate from = d.minusDays(BAR_DAYS);
        List<Bar> raw = marketData.dailyBars(id, from, d);
        Map<LocalDate, Long> volumes = new LinkedHashMap<>();
        jdbc.query("SELECT trade_date, volume_shares FROM stock_daily WHERE stock_id = ? AND trade_date BETWEEN ? AND ?",
                rs -> {
                    volumes.put(rs.getDate(1).toLocalDate(), rs.getLong(2));
                }, id, Date.valueOf(from), Date.valueOf(d));
        LocalDate lastBar = raw.isEmpty() ? null : raw.get(raw.size() - 1).date();
        completeness.put("price", lastBar == null ? null : lastBar.toString());
        if (!d.equals(lastBar)) {
            missing.add("股價（基準日 " + d + " 沒有日 K）");
        }
        if (!raw.isEmpty()) {
            price(m, id, etf, raw, volumes, from, d);
        }

        // 法人（張）
        LocalDate chipsDate = maxDate("stock_institutional", id, d);
        completeness.put("institutional", str(chipsDate));
        if (!d.equals(chipsDate)) {
            missing.add("三大法人");
        } else {
            m.put("institutional", institutional(id, d));
        }

        // 融資融券（張）
        LocalDate marginDate = maxDate("stock_margin", id, d);
        completeness.put("margin", str(marginDate));
        if (!d.equals(marginDate)) {
            missing.add("融資融券");
        } else {
            m.put("margin", margin(id, d));
        }

        if (!etf) {
            LocalDate valDate = maxDate("stock_valuation", id, d);
            completeness.put("valuation", str(valDate));
            if (!d.equals(valDate)) {
                missing.add("本益比／淨值比");
            } else {
                jdbc.query("SELECT per, pbr, dividend_yield FROM stock_valuation WHERE stock_id = ? AND trade_date = ?",
                        rs -> {
                            Map<String, Object> v = new LinkedHashMap<>();
                            v.put("per", rs.getObject(1));
                            v.put("pbr", rs.getObject(2));
                            v.put("dividendYield", rs.getObject(3));
                            m.put("valuation", v);
                        }, id, Date.valueOf(d));
                if (m.get("valuation") instanceof Map<?, ?> v) {
                    addValuationPercentile(id, d, (Map<String, Object>) v);
                }
            }
            Map<String, Object> rev = revenue(id);
            String expected = expectedRevenueMonth(d);
            completeness.put("revenue", rev == null ? null : rev.get("month"));
            if (rev == null || ((String) rev.get("month")).compareTo(expected) < 0) {
                missing.add("月營收（應有 " + expected + "）");
            }
            if (rev != null) {
                m.put("revenue", rev);
            }
            List<Map<String, Object>> fin = financials(id, d);
            LocalDate expectedQ = com.autotrade.collect.Quarters.expected(d);
            String latestQ = fin.isEmpty() ? null : (String) fin.get(0).get("quarter");
            completeness.put("financials", latestQ);
            if (latestQ == null || latestQ.compareTo(com.autotrade.collect.Quarters.label(expectedQ)) < 0) {
                missing.add("季報（應有 " + com.autotrade.collect.Quarters.label(expectedQ) + "）");
            }
            if (!fin.isEmpty()) {
                m.put("financials", fin);
            }
        }

        m.put("news", news(id, d));
        m.put("completeness", completeness);
        m.put("missing", missing);
        m.put("canSuggestBuy", missing.isEmpty());
        return m;
    }

    private void price(Map<String, Object> m, String id, boolean etf, List<Bar> raw, Map<LocalDate, Long> volumes,
            LocalDate from, LocalDate d) {
        Bar last = raw.get(raw.size() - 1);
        m.put("date", last.date().toString());
        m.put("close", last.close());
        m.put("change", last.change());
        m.put("changePct", last.change() == null ? null : pct(last.change(), last.close() - last.change()));
        // 次一交易日的漲跌停（以今日收盤為參考價；隔天若除權息，參考價會不同）
        m.put("nextLimitUp", PriceMath.limitUp(last.close(), etf));
        m.put("nextLimitDown", PriceMath.limitDown(last.close(), etf));
        // 收盤所在區間的跳動單位（AI 寫價格時對照；價格跨區間時以價格本身的區間為準）
        m.put("tick", PriceMath.tick(java.math.BigDecimal.valueOf(last.close()), etf).doubleValue());

        NavigableSet<LocalDate> calendar = new TreeSet<>(marketData.tradingDays(from, d));
        List<Bar> clean = etf ? raw : StockSeries.listedOnly(raw);
        StockSeries s = new StockSeries(clean, marketData.dividendEvents(id, from, d),
                calendar.isEmpty() ? null : calendar);
        int n = s.size();
        // 只取最後一段沒有斷點的區間算均線（跨過無法還原的日子不算）
        int start = n - 1;
        while (start > 0 && s.continuous(start - 1, n - 1)) {
            start--;
        }
        List<Levels.Day> days = new ArrayList<>();
        for (int i = start; i < n; i++) {
            days.add(new Levels.Day(s.date(i), s.close(i), volumes.getOrDefault(s.date(i), 0L)));
        }
        m.put("adjustedDays", days.size());
        Double ma20 = Levels.sma(days, 20);
        Double ma60 = Levels.sma(days, 60);
        Double wma20 = Levels.weeklySma(days, 20);
        m.put("ma20", round2(ma20));
        m.put("ma60", round2(ma60));
        m.put("weeklyMa20", round2(wma20));
        double close = days.isEmpty() ? last.close() : days.get(days.size() - 1).close();
        m.put("distMa20Pct", ma20 == null ? null : pct(close - ma20, ma20));
        // 最近 5 個交易日的漲跌幅（還原除權息；核心補倉的連跌煞車用）
        m.put("ret5dPct", days.size() > 5 ? pct(close - days.get(days.size() - 6).close(), days.get(days.size() - 6).close())
                : null);
        m.put("distWeeklyMa20Pct", wma20 == null ? null : pct(close - wma20, wma20));
        // 均線換成可掛單的價格（依升降單位向下取）
        m.put("ma20OrderPrice", ma20 == null ? null
                : PriceMath.floorToTick(java.math.BigDecimal.valueOf(ma20), etf).doubleValue());
        m.put("weeklyMa20OrderPrice", wma20 == null ? null
                : PriceMath.floorToTick(java.math.BigDecimal.valueOf(wma20), etf).doubleValue());
        // 量能：今日成交量 ÷ 前 20 日平均
        if (days.size() >= 21) {
            double avg = days.subList(days.size() - 21, days.size() - 1).stream().mapToLong(Levels.Day::volume)
                    .average().orElse(0);
            m.put("volumeRatio", avg > 0 ? Math.round(days.get(days.size() - 1).volume() / avg * 100) / 100.0 : null);
        }
        // 近 60 日高低（還原價）
        List<Levels.Day> w60 = days.subList(Math.max(0, days.size() - 60), days.size());
        m.put("high60", round2(w60.stream().mapToDouble(Levels.Day::close).max().orElse(close)));
        m.put("low60", round2(w60.stream().mapToDouble(Levels.Day::close).min().orElse(close)));
        // 量價分布：上方是賣壓區（之前在這些價位買的人多，回到這裡容易有人解套賣出），下方是支撐區
        m.put("volumeZones", Levels.volumeZones(days, ZONE_DAYS, ZONE_BUCKET_PCT, 3));
    }

    private Map<String, Object> institutional(String id, LocalDate d) {
        Map<LocalDate, Map<String, Double>> byDay = new java.util.TreeMap<>();
        jdbc.query("""
                SELECT trade_date, investor, buy - sell FROM stock_institutional
                WHERE stock_id = ? AND trade_date BETWEEN ? AND ?
                """, rs -> {
            String g = group(rs.getString(2));
            if (g != null) {
                byDay.computeIfAbsent(rs.getDate(1).toLocalDate(), k -> new LinkedHashMap<>()).merge(g,
                        rs.getLong(3) / 1000.0, Double::sum);
            }
        }, id, Date.valueOf(d.minusDays(45)), Date.valueOf(d));
        List<LocalDate> dates = new ArrayList<>(byDay.keySet());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("today", roundMap(byDay.get(d)));
        out.put("sum5", sumLast(byDay, dates, 5));
        out.put("sum20", sumLast(byDay, dates, 20));
        // 外資連買／連賣天數（正 = 連買）
        int streak = 0;
        for (int i = dates.size() - 1; i >= 0; i--) {
            double f = byDay.get(dates.get(i)).getOrDefault("foreign", 0.0);
            if (f == 0 || (streak > 0 && f < 0) || (streak < 0 && f > 0)) {
                break;
            }
            streak += f > 0 ? 1 : -1;
        }
        out.put("foreignStreak", streak);
        out.put("unit", "張");
        return out;
    }

    private static Map<String, Object> sumLast(Map<LocalDate, Map<String, Double>> byDay, List<LocalDate> dates,
            int n) {
        Map<String, Double> sum = new LinkedHashMap<>();
        for (LocalDate x : dates.subList(Math.max(0, dates.size() - n), dates.size())) {
            byDay.get(x).forEach((k, v) -> sum.merge(k, v, Double::sum));
        }
        return roundMap(sum);
    }

    private Map<String, Object> margin(String id, LocalDate d) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT trade_date, margin_balance, short_balance FROM stock_margin
                WHERE stock_id = ? AND trade_date <= ? ORDER BY trade_date DESC LIMIT 6
                """, id, Date.valueOf(d));
        Map<String, Object> out = new LinkedHashMap<>();
        Map<String, Object> today = rows.get(0);
        out.put("marginBalance", today.get("margin_balance"));
        out.put("shortBalance", today.get("short_balance"));
        if (rows.size() >= 2) {
            out.put("marginChange1", diff(today.get("margin_balance"), rows.get(1).get("margin_balance")));
        }
        if (rows.size() >= 6) {
            out.put("marginChange5", diff(today.get("margin_balance"), rows.get(5).get("margin_balance")));
        }
        out.put("unit", "張");
        return out;
    }

    /** 季報要用的科目（FinMind type）；都是流量，第 4 季若是全年累計要扣掉前三季 */
    static final List<String> FIN_ITEMS = List.of("Revenue", "GrossProfit", "OperatingIncome", "IncomeAfterTaxes",
            "EPS");
    /** 資料包放幾季 */
    static final int FIN_QUARTERS = 5;

    /** 近 5 季（新到舊）：營收（億）、EPS、毛利率、營益率、淨利率、跟去年同季比 */
    private List<Map<String, Object>> financials(String id, LocalDate d) {
        Map<LocalDate, Map<String, Double>> byPeriod = new java.util.TreeMap<>();
        jdbc.query("""
                SELECT period, item, value FROM stock_financial
                WHERE stock_id = ? AND period >= ? AND period <= ? AND item IN ('Revenue', 'GrossProfit',
                      'OperatingIncome', 'IncomeAfterTaxes', 'EPS')
                """, rs -> {
            byPeriod.computeIfAbsent(rs.getDate(1).toLocalDate(), k -> new LinkedHashMap<>())
                    .put(rs.getString(2), rs.getDouble(3));
        }, id, Date.valueOf(d.minusMonths(36)), Date.valueOf(d));
        return quarterRows(byPeriod, FIN_QUARTERS);
    }

    /**
     * 整理成單季數字。第 4 季如果營收大於前三季加總，視為全年累計，扣掉前三季換成單季（標 q4Derived）；
     * 前三季缺任何一季就不能換算，那一季不輸出。
     */
    static List<Map<String, Object>> quarterRows(Map<LocalDate, Map<String, Double>> byPeriod, int n) {
        Map<LocalDate, Map<String, Double>> single = new java.util.TreeMap<>();
        java.util.Set<LocalDate> derived = new java.util.HashSet<>();
        for (var e : byPeriod.entrySet()) {
            LocalDate p = e.getKey();
            Map<String, Double> v = new LinkedHashMap<>(e.getValue());
            if (p.getMonthValue() == 12) {
                LocalDate q3 = com.autotrade.collect.Quarters.previous(p);
                LocalDate q2 = com.autotrade.collect.Quarters.previous(q3);
                LocalDate q1 = com.autotrade.collect.Quarters.previous(q2);
                Double rev = v.get("Revenue");
                boolean havePrior = byPeriod.containsKey(q1) && byPeriod.containsKey(q2) && byPeriod.containsKey(q3);
                if (rev != null && havePrior) {
                    double prior = byPeriod.get(q1).getOrDefault("Revenue", 0.0)
                            + byPeriod.get(q2).getOrDefault("Revenue", 0.0)
                            + byPeriod.get(q3).getOrDefault("Revenue", 0.0);
                    if (prior > 0 && rev > prior) {
                        for (String k : FIN_ITEMS) {
                            Double total = v.get(k);
                            Double a = byPeriod.get(q1).get(k);
                            Double b = byPeriod.get(q2).get(k);
                            Double c = byPeriod.get(q3).get(k);
                            v.put(k, total == null || a == null || b == null || c == null ? null : total - a - b - c);
                        }
                        derived.add(p);
                    }
                }
            }
            single.put(p, v);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        List<LocalDate> periods = new ArrayList<>(single.keySet());
        java.util.Collections.reverse(periods);
        for (LocalDate p : periods) {
            if (out.size() >= n) {
                break;
            }
            Map<String, Double> v = single.get(p);
            Double rev = v.get("Revenue");
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("quarter", com.autotrade.collect.Quarters.label(p));
            row.put("revenueYi", rev == null ? null : Math.round(rev / 1e6) / 100.0);
            row.put("eps", round2(v.get("EPS")));
            row.put("grossMarginPct", margin(v.get("GrossProfit"), rev));
            row.put("operatingMarginPct", margin(v.get("OperatingIncome"), rev));
            row.put("netMarginPct", margin(v.get("IncomeAfterTaxes"), rev));
            Map<String, Double> lastYear = single.get(p.minusYears(1).withDayOfMonth(p.minusYears(1).lengthOfMonth()));
            if (lastYear != null) {
                row.put("revenueYoYPct", growth(rev, lastYear.get("Revenue")));
                row.put("epsYoYPct", growth(v.get("EPS"), lastYear.get("EPS")));
            }
            if (derived.contains(p)) {
                row.put("q4Derived", true);
            }
            out.add(row);
        }
        return out;
    }

    private static Double margin(Double part, Double revenue) {
        return part == null || revenue == null || revenue <= 0 ? null : Math.round(part / revenue * 10000) / 100.0;
    }

    /** 成長率；去年是 0 或負數時沒有意義，回 null */
    private static Double growth(Double now, Double before) {
        return now == null || before == null || before <= 0 ? null : Math.round((now / before - 1) * 10000) / 100.0;
    }

    private Map<String, Object> revenue(String id) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT revenue_year, revenue_month, revenue FROM stock_revenue WHERE stock_id = ?
                ORDER BY revenue_year DESC, revenue_month DESC LIMIT 13
                """, id);
        if (rows.isEmpty()) {
            return null;
        }
        Map<String, Object> r = rows.get(0);
        int y = ((Number) r.get("revenue_year")).intValue();
        int mo = ((Number) r.get("revenue_month")).intValue();
        long v = ((Number) r.get("revenue")).longValue();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("month", String.format("%d-%02d", y, mo));
        out.put("revenueYi", Math.round(v / 1e6) / 100.0);
        if (rows.size() >= 2) {
            out.put("momPct", pct(v - ((Number) rows.get(1).get("revenue")).longValue(),
                    ((Number) rows.get(1).get("revenue")).longValue()));
        }
        rows.stream().filter(x -> ((Number) x.get("revenue_year")).intValue() == y - 1
                && ((Number) x.get("revenue_month")).intValue() == mo).findFirst()
                .ifPresent(x -> out.put("yoyPct", pct(v - ((Number) x.get("revenue")).longValue(),
                        ((Number) x.get("revenue")).longValue())));
        return out;
    }

    /** 基準日 D 時應已公布的最新營收月份（每月 10 日前公布上個月） */
    static String expectedRevenueMonth(LocalDate d) {
        LocalDate m = d.getDayOfMonth() >= 11 ? d.minusMonths(1) : d.minusMonths(2);
        return String.format("%d-%02d", m.getYear(), m.getMonthValue());
    }

    private List<Map<String, Object>> news(String id, LocalDate d) {
        return jdbc.queryForList("""
                SELECT to_char(published_at, 'YYYY-MM-DD HH24:MI') AS time, title, source, link FROM stock_news
                WHERE stock_id = ? AND published_at >= ? ORDER BY published_at DESC LIMIT 15
                """, id, java.sql.Timestamp.valueOf(d.minusDays(NEWS_DAYS).atStartOfDay()));
    }

    private Map<String, Object> holding(UserStock s, Double close, Broker broker) {
        Map<String, Object> h = new LinkedHashMap<>();
        long shares = 0;
        double cost = 0;
        Long value = close == null ? null : 0L;
        List<Map<String, Object>> lots = new ArrayList<>();
        for (Lot l : s.lots()) {
            shares += l.shares();
            cost += l.cost().doubleValue();
            Map<String, Object> lm = new LinkedHashMap<>();
            lm.put("kind", l.kind().name());
            lm.put("shares", l.shares());
            lm.put("cost", l.cost());
            if (close != null) {
                long v = SellCost.netValue(s.stockId(), l.shares(), close, broker.feeDiscount().doubleValue(),
                        broker.minFee());
                lm.put("value", v);
                value += v;
            }
            lots.add(lm);
        }
        h.put("shares", shares);
        h.put("cost", Math.round(cost));
        h.put("avgCost", shares > 0 ? Math.round(cost * 100.0 / shares) / 100.0 : null);
        h.put("value", value);
        h.put("pnl", value == null ? null : value - Math.round(cost));
        h.put("pnlPct", value == null || cost == 0 ? null : pct(value - cost, cost));
        h.put("lots", lots);
        return h;
    }

    // ---------------------------------------------------------------- 小工具

    private LocalDate maxDate(String table, String id, LocalDate d) {
        Date v = jdbc.queryForObject("SELECT max(trade_date) FROM " + table + " WHERE stock_id = ? AND trade_date <= ?",
                Date.class, id, Date.valueOf(d));
        return v == null ? null : v.toLocalDate();
    }

    private static Long diff(Object a, Object b) {
        return a == null || b == null ? null : ((Number) a).longValue() - ((Number) b).longValue();
    }

    private static Map<String, Object> roundMap(Map<String, Double> m) {
        if (m == null) {
            return null;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        m.forEach((k, v) -> out.put(k, Math.round(v)));
        return out;
    }

    private static double num(Object o) {
        return ((Number) o).doubleValue();
    }

    private static Double pct(double part, double base) {
        return base == 0 ? null : Math.round(part / base * 10000) / 100.0;
    }

    private static Double round2(Double v) {
        return v == null ? null : Math.round(v * 100) / 100.0;
    }

    private static String str(LocalDate d) {
        return d == null ? null : d.toString();
    }
}
