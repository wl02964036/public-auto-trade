package com.autotrade.analyst;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Date;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.boot.json.JsonParserFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

import com.autotrade.collect.SentimentRepository;

/**
 * 多空辯論（2026-12 開始，跟原本的 AI 帳戶比到 2027 年 3 月底）。
 * <ul>
 * <li>辯論帳戶掛在原本 AI 帳戶底下（SimService 的 ownerId = 原本 AI 帳戶的 id），第一次辯論那天複製它的持股與現金</li>
 * <li>隔離：給辯論的檔案拿掉原本 AI 的判斷、計畫、帳戶與成績；辯論結果存在 debate 表，原本的 AI 讀不到</li>
 * <li>討論範圍：辯論帳戶的持股、0050、管理員的持股（只給意見）、主持人另外挑最多 5 檔候選</li>
 * </ul>
 */
@Service
public class DebateService {

    static final int MAX_CANDIDATES = 5;
    static final double MAX_SINGLE = 0.15;
    static final double MAX_INDUSTRY = 0.30;
    private static final Set<String> SIDES = Set.of("BULL", "BEAR");
    private static final Set<String> STANCES = Set.of("BUY", "HOLD", "SELL", "WAIT");
    private static final List<String> INDEX_FIELDS = List.of("stockId", "name", "industry", "source", "close",
            "changePct", "ret5dPct", "distMa20Pct", "distWeeklyMa20Pct", "high60", "low60", "volumeRatio", "valuation");

    private final JdbcTemplate jdbc;
    private final SimService sims;
    private final DataPackService packs;
    private final AnalystRepository repository;
    private final SentimentRepository sentiment;

    public DebateService(JdbcTemplate jdbc, SimService sims, DataPackService packs, AnalystRepository repository,
            SentimentRepository sentiment) {
        this.jdbc = jdbc;
        this.sims = sims;
        this.packs = packs;
        this.repository = repository;
        this.sentiment = sentiment;
    }

    public record Stored(long id, boolean published, int items, int orders, List<String> problems) {
    }

    /** 辯論帳戶的「擁有者」：原本 AI 帳戶的使用者 id */
    private Optional<Long> soloId(long admin) {
        return sims.existing(admin).map(SimService.Account::userId);
    }

    // ------------------------------------------------------------------ 匯出

    /**
     * 開戶（第一次）或結算辯論帳戶，把辯論要用的資料寫到 dir：pack.json（大盤、情緒、辯論帳戶、討論名單）、
     * candidates.json（候選股一覽）、stocks/代號.json（每檔完整資料，各角色只讀需要的，不用每個都讀整包）。
     *
     * @param full 完整資料包（DataPackService.build）
     */
    @SuppressWarnings("unchecked")
    public List<String> prepare(Path dir, long admin, Map<String, Object> full) throws IOException {
        List<String> log = new ArrayList<>();
        LocalDate d = LocalDate.parse(full.get("dataDate").toString());
        long solo = soloId(admin).orElseThrow(() -> new IllegalStateException("原本的 AI 帳戶還沒開戶，不能開始辯論"));
        if (sims.existing(solo).isEmpty()) {
            sims.openCopy(solo);
            log.add("辯論帳戶開戶：複製 AI 帳戶 " + d + " 收盤的持股與現金");
        } else {
            sims.settle(solo).forEach(l -> log.add("辯論帳戶｜" + l));
        }
        Optional<Map<String, Object>> last = latest();
        Map<String, Object> sim = packs.simAccount(solo, d, last.map(m -> (List<Map<String, Object>>) m.get("simPlans"))
                .orElse(List.of()));
        sim.remove("ownerId");
        Map<String, Map<String, Object>> previous = new HashMap<>();
        last.ifPresent(m -> {
            Map<String, Object> content = (Map<String, Object>) m.get("content");
            for (Map<String, Object> i : maps(content.get("items"))) {
                previous.put(str(i.get("stockId")), previousOf(i, str(m.get("dataDate"))));
            }
        });

        Map<String, Map<String, Object>> data = new LinkedHashMap<>();
        for (Object list : java.util.Arrays.asList(full.get("stocks"), full.get("candidates"),
                ((Map<String, Object>) full.get("simAccount")).get("stocks"))) {
            maps(list).forEach(s -> data.putIfAbsent(str(s.get("stockId")), s));
        }
        List<Map<String, Object>> subjects = new ArrayList<>();
        groups(sim, maps(full.get("stocks"))).forEach((id, group) -> {
            Map<String, Object> s = data.computeIfAbsent(id, k -> packs.stock(k, d));
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("stockId", id);
            row.put("name", s.get("name"));
            row.put("group", group);
            Map<String, Object> p = previous.get(id);
            row.put("previous", p);
            row.put("mustDebate", mustDebate(p, s.get("close")));
            subjects.add(row);
        });
        Set<String> listed = new HashSet<>(subjects.stream().map(s -> str(s.get("stockId"))).toList());

        Path stocks = Files.createDirectories(dir.resolve("stocks"));
        List<Map<String, Object>> index = new ArrayList<>();
        for (Map.Entry<String, Map<String, Object>> e : data.entrySet()) {
            Map<String, Object> s = e.getValue();
            boolean candidate = !listed.contains(e.getKey()) && Boolean.TRUE.equals(s.get("canSuggestBuy"));
            if (!listed.contains(e.getKey()) && !candidate) {
                continue;
            }
            Files.writeString(stocks.resolve(e.getKey() + ".json"), ReportService.prettyJson(s));
            if (candidate) {
                Map<String, Object> row = new LinkedHashMap<>();
                INDEX_FIELDS.stream().filter(s::containsKey).forEach(k -> row.put(k, s.get(k)));
                row.put("previous", previous.get(e.getKey()));
                index.add(row);
            }
        }
        Map<String, Object> pack = new LinkedHashMap<>();
        for (String k : List.of("dataDate", "market", "global", "usNews", "events", "marketNotes")) {
            pack.put(k, full.get(k));
        }
        pack.put("sentiment", sentiment.latest(20));
        pack.put("simAccount", sim);
        pack.put("subjects", subjects);
        Files.writeString(dir.resolve("pack.json"), ReportService.prettyJson(pack));
        Files.writeString(dir.resolve("candidates.json"), ReportService.prettyJson(index));
        log.add("討論名單 " + subjects.size() + " 檔，候選 " + index.size() + " 檔（主持人最多挑 " + MAX_CANDIDATES + " 檔）");
        return log;
    }

    /** 試跑：檔案照樣寫出來，開戶與結算全部還原 */
    @Transactional
    public List<String> prepareDry(Path dir, long admin, Map<String, Object> full) throws IOException {
        List<String> log = new ArrayList<>(prepare(dir, admin, full));
        TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        log.add("試跑：資料庫的變動已還原");
        return log;
    }

    /** 固定要討論的股票與分類：SIM 辯論帳戶持股與 0050、MINE 只有管理員持有（只給意見） */
    private static Map<String, String> groups(Map<String, Object> sim, List<Map<String, Object>> mine) {
        Map<String, String> out = new LinkedHashMap<>();
        out.put(SimService.BENCHMARK, "SIM");
        maps(sim.get("holdings")).forEach(h -> out.put(str(h.get("stockId")), "SIM"));
        mine.stream().filter(s -> s.get("holding") != null).forEach(s -> out.putIfAbsent(str(s.get("stockId")), "MINE"));
        return out;
    }

    // ------------------------------------------------------------------ 存檔

    @Transactional
    @SuppressWarnings("unchecked")
    public Stored store(Map<String, Object> report) {
        Long admin = repository.adminUserId();
        if (admin == null) {
            throw new IllegalStateException("沒有管理員帳號");
        }
        long solo = soloId(admin).orElseThrow(() -> new IllegalStateException("沒有 AI 帳戶"));
        if (sims.existing(solo).isEmpty()) {
            throw new IllegalStateException("辯論帳戶還沒開戶（匯出那一步沒有成功）");
        }
        LocalDate d = packs.dataDate();
        List<String> problems = new ArrayList<>();
        String model = cut(str(report.get("model")), 60);
        if (d == null || !d.toString().equals(str(report.get("dataDate")))) {
            problems.add("dataDate " + report.get("dataDate") + " 跟基準日 " + d + " 不同");
        }
        if (str(report.get("headline")).isBlank()) {
            problems.add("缺 headline");
        }
        List<Map<String, Object>> raw = maps(report.get("items"));
        if (raw.isEmpty()) {
            problems.add("缺 items（每檔的辯論）");
        }
        if (!problems.isEmpty()) {
            return new Stored(insert(d == null ? LocalDate.now() : d, "REJECTED", report, null, problems, model), false, 0,
                    0, problems);
        }

        Map<String, Object> sim = packs.simAccount(solo, d, latest()
                .map(m -> (List<Map<String, Object>>) m.get("simPlans")).orElse(List.of()));
        Map<String, Object> light = packs.build(admin, false);
        Map<String, String> groups = groups(sim, maps(light.get("stocks")));
        Map<String, Map<String, Object>> cache = new HashMap<>();
        maps(light.get("stocks")).forEach(s -> cache.put(str(s.get("stockId")), s));
        java.util.function.Function<String, Map<String, Object>> stockOf = id -> {
            Map<String, Object> s = cache.computeIfAbsent(id, k -> packs.stock(k, d));
            if (s.get("name") == null) {
                throw new IllegalArgumentException("查無此股票");
            }
            return s;
        };

        Map<String, Map<String, Object>> previous = new HashMap<>();
        latest().ifPresent(m -> maps(((Map<String, Object>) m.get("content")).get("items"))
                .forEach(i -> previous.put(str(i.get("stockId")), previousOf(i, str(m.get("dataDate"))))));
        List<Map<String, Object>> items = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int candidates = 0;
        for (Map<String, Object> r : raw) {
            String id = str(r.get("stockId"));
            try {
                if (!id.matches("[0-9A-Z]{4,6}") || !seen.add(id)) {
                    throw new IllegalArgumentException("代號不對或重複");
                }
                String group = groups.getOrDefault(id, "CANDIDATE");
                if (group.equals("CANDIDATE") && ++candidates > MAX_CANDIDATES) {
                    throw new IllegalArgumentException("候選超過 " + MAX_CANDIDATES + " 檔");
                }
                Map<String, Object> item = item(r, stockOf.apply(id), group);
                if (Boolean.TRUE.equals(item.get("carried"))) {
                    carry(item, previous.get(id), problems);
                }
                items.add(item);
            } catch (IllegalArgumentException e) {
                problems.add(id + "：" + e.getMessage());
            }
        }
        groups.keySet().stream().filter(id -> !seen.contains(id)).forEach(id -> problems.add(id + "：應該討論但沒有寫"));

        List<PositionPlan> plans = SimService.validatePlans(
                report.get("simPlans") instanceof List<?> l ? l : List.of(), sim, stockOf, d, problems, false);
        List<SimService.Order> orders = limits(SimService.validate(
                report.get("simOrders") instanceof List<?> l ? l : List.of(), sim, stockOf, plans, problems), sim, stockOf,
                problems);

        Map<String, Object> content = new LinkedHashMap<>();
        content.put("headline", cut(str(report.get("headline")), 120));
        content.put("market", market(report.get("market")));
        content.put("items", items);
        content.put("simNote", cut(str(report.get("simNote")), 800));
        content.put("orders", orders.stream().map(o -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("stockId", o.stockId());
            m.put("name", stockOf.apply(o.stockId()).get("name"));
            m.put("side", o.side());
            m.put("type", o.type());
            m.put("price", o.price());
            m.put("shares", o.shares());
            m.put("reason", o.reason());
            return m;
        }).toList());
        jdbc.update("UPDATE debate SET status = 'SUPERSEDED' WHERE data_date = ? AND status = 'PUBLISHED'",
                Date.valueOf(d));
        long id = insert(d, "PUBLISHED", content, plans.stream().map(PositionPlan::toMap).toList(), problems, model);
        sims.storeOrders(solo, null, d, orders);
        return new Stored(id, true, items.size(), orders.size(), problems);
    }

    /** 收盤離上次裁決那天超過這個百分比，就不能沿用，要重新辯論 */
    static final double CARRY_MAX_MOVE_PCT = 3;

    /** 上次的裁決：沿用過的，日期與收盤都算最早裁決那天的（理由裡的數字是那天的） */
    private static Map<String, Object> previousOf(Map<String, Object> i, String date) {
        Map<String, Object> p = new LinkedHashMap<>();
        boolean carried = Boolean.TRUE.equals(i.get("carried"));
        p.put("date", carried ? i.get("carriedFrom") : date);
        p.put("close", carried ? i.get("decidedClose") : i.get("close"));
        for (String k : List.of("side", "stance", "key", "wrongIf")) {
            p.put(k, i.get(k));
        }
        return p;
    }

    /** 一定要重新辯論：沒有上次、不知道是哪天裁決的，或收盤已經離那天太遠 */
    static boolean mustDebate(Map<String, Object> previous, Object close) {
        if (previous == null || previous.get("date") == null || !(previous.get("close") instanceof Number was)
                || !(close instanceof Number now) || was.doubleValue() <= 0) {
            return true;
        }
        return Math.abs(now.doubleValue() / was.doubleValue() - 1) * 100 >= CARRY_MAX_MOVE_PCT;
    }

    /** 沿用的裁決由程式照抄上次的，並標明是哪天的；不該沿用的記下來 */
    private static void carry(Map<String, Object> item, Map<String, Object> previous, List<String> problems) {
        if (mustDebate(previous, item.get("close"))) {
            problems.add(item.get("stockId") + "：股價已離上次裁決太遠，應該重新辯論卻沿用");
        }
        if (previous == null) {
            item.put("carried", false);
            return;
        }
        for (String k : List.of("side", "stance", "key", "wrongIf")) {
            item.put(k, previous.get(k));
        }
        item.put("carriedFrom", previous.get("date"));
        item.put("decidedClose", previous.get("close"));
    }

    private static Map<String, Object> item(Map<String, Object> r, Map<String, Object> stock, String group) {
        String side = str(r.get("side")).toUpperCase();
        String stance = str(r.get("stance")).toUpperCase();
        if (!SIDES.contains(side) || !STANCES.contains(stance)) {
            throw new IllegalArgumentException("side 要是 BULL／BEAR，stance 要是 BUY／HOLD／SELL／WAIT");
        }
        String key = cut(str(r.get("key")), 400);
        String wrongIf = cut(str(r.get("wrongIf")), 400);
        if (key.isBlank() || wrongIf.isBlank()) {
            throw new IllegalArgumentException("缺最關鍵的理由（key）或什麼情況代表看錯（wrongIf）");
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("stockId", stock.get("stockId"));
        m.put("name", stock.get("name"));
        m.put("group", group);
        m.put("close", stock.get("close"));
        m.put("changePct", stock.get("changePct"));
        m.put("bull", texts(r.get("bull")));
        m.put("bear", texts(r.get("bear")));
        m.put("bullReply", cut(str(r.get("bullReply")), 400));
        m.put("bearReply", cut(str(r.get("bearReply")), 400));
        m.put("side", side);
        m.put("stance", stance);
        m.put("confidence", r.get("confidence") instanceof Number n ? Math.max(1, Math.min(5, n.intValue())) : null);
        m.put("key", key);
        m.put("wrongIf", wrongIf);
        m.put("carried", Boolean.TRUE.equals(r.get("carried")));
        return m;
    }

    private static Map<String, Object> market(Object o) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (o instanceof Map<?, ?> r) {
            for (String k : List.of("bull", "bear", "verdict", "sentiment")) {
                m.put(k, cut(str(r.get(k)), 800));
            }
        }
        return m;
    }

    /** 買進的部位上限與核心煞車由程式把關：單檔 15%、同產業 30%（占總資產，衛星才算）；0050 急跌隔天不補倉 */
    static List<SimService.Order> limits(List<SimService.Order> orders, Map<String, Object> sim,
            java.util.function.Function<String, Map<String, Object>> stockOf, List<String> problems) {
        double total = ((Number) sim.get("total")).doubleValue();
        Map<String, Double> single = new HashMap<>();
        Map<String, Double> industry = new HashMap<>();
        for (Map<String, Object> h : maps(sim.get("holdings"))) {
            String id = str(h.get("stockId"));
            if (!PriceMath.isEtf(id) && h.get("value") instanceof Number v) {
                single.merge(id, v.doubleValue(), Double::sum);
                industry.merge(industryOf(stockOf.apply(id)), v.doubleValue(), Double::sum);
            }
        }
        List<SimService.Order> out = new ArrayList<>();
        for (SimService.Order o : orders) {
            if (!o.side().equals("BUY")) {
                out.add(o);
                continue;
            }
            Map<String, Object> s = stockOf.apply(o.stockId());
            String why = null;
            if (PriceMath.isEtf(o.stockId())) {
                if (s.get("ret5dPct") instanceof Number n && n.doubleValue() <= -8) {
                    why = "核心煞車：近 5 日 " + n + "%";
                } else if (s.get("changePct") instanceof Number n && n.doubleValue() <= -4) {
                    why = "核心煞車：單日 " + n + "%";
                }
            } else {
                double amount = o.price().doubleValue() * o.shares();
                String ind = industryOf(s);
                if (single.getOrDefault(o.stockId(), 0.0) + amount > total * MAX_SINGLE) {
                    why = "單檔會超過總資產 15%";
                } else if (industry.getOrDefault(ind, 0.0) + amount > total * MAX_INDUSTRY) {
                    why = "「" + ind + "」會超過總資產 30%";
                } else {
                    single.merge(o.stockId(), amount, Double::sum);
                    industry.merge(ind, amount, Double::sum);
                }
            }
            if (why == null) {
                out.add(o);
            } else {
                problems.add("辯論帳戶 " + o.stockId() + " BUY：" + why);
            }
        }
        return out;
    }

    private static String industryOf(Map<String, Object> stock) {
        String v = IndustryExposure.normalize((String) stock.get("industry"));
        return v == null ? "未分類" : v;
    }

    // ------------------------------------------------------------------ 讀取

    /** 最近一篇採用的辯論 */
    Optional<Map<String, Object>> latest() {
        return jdbc.queryForList("SELECT id FROM debate WHERE status = 'PUBLISHED' ORDER BY data_date DESC, id DESC LIMIT 1",
                Long.class).stream().findFirst().flatMap(this::get);
    }

    public Optional<Map<String, Object>> get(long id) {
        return jdbc.query("""
                SELECT id, to_char(data_date, 'YYYY-MM-DD'), content::text, coalesce(sim_plans::text, '[]'), problems::text,
                       to_char(created_at AT TIME ZONE 'Asia/Taipei', 'YYYY-MM-DD HH24:MI')
                FROM debate WHERE id = ? AND status = 'PUBLISHED'
                """, (rs, i) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", rs.getLong(1));
            m.put("dataDate", rs.getString(2));
            m.put("content", JsonParserFactory.getJsonParser().parseMap(rs.getString(3)));
            m.put("simPlans", JsonParserFactory.getJsonParser().parseList(rs.getString(4)));
            m.put("problems", JsonParserFactory.getJsonParser().parseList(rs.getString(5)));
            m.put("createdAt", rs.getString(6));
            return m;
        }, id).stream().findFirst();
    }

    public List<Map<String, Object>> list(int limit) {
        return jdbc.queryForList("""
                SELECT id, to_char(data_date, 'YYYY-MM-DD') AS "dataDate", content ->> 'headline' AS headline,
                       jsonb_array_length(content -> 'items') AS items, jsonb_array_length(content -> 'orders') AS orders
                FROM debate WHERE status = 'PUBLISHED' ORDER BY data_date DESC, id DESC LIMIT ?
                """, limit);
    }

    /** 辯論帳戶的快照，走勢多一條原本 AI 帳戶（從辯論帳戶開戶日歸零算起） */
    @SuppressWarnings("unchecked")
    public Map<String, Object> account(long admin) {
        Optional<Long> solo = soloId(admin);
        LocalDate d = packs.dataDate();
        if (solo.isEmpty() || d == null || sims.existing(solo.get()).isEmpty()) {
            return Map.of("opened", false);
        }
        Map<String, Object> out = new LinkedHashMap<>(sims.snapshot(solo.get(), d, 400, 100));
        String start = str(out.get("startDate"));
        Map<String, Double> other = new HashMap<>();
        Double base = null;
        for (Map<String, Object> p : sims.curve(sims.existing(admin).orElseThrow(), admin)) {
            if (str(p.get("date")).compareTo(start) >= 0 && p.get("ai") instanceof Number n) {
                double level = 1 + n.doubleValue() / 100;
                base = base == null ? level : base;
                other.put(str(p.get("date")), Math.round((level / base - 1) * 10000) / 100.0);
            }
        }
        Double lastSolo = null;
        for (Map<String, Object> p : (List<Map<String, Object>>) out.get("curve")) {
            Double v = other.get(str(p.get("date")));
            p.put("solo", v);
            lastSolo = v == null ? lastSolo : v;
        }
        out.put("soloReturnPct", lastSolo);
        out.put("plans", latest().map(m -> m.get("simPlans")).orElse(List.of()));
        return out;
    }

    private long insert(LocalDate d, String status, Map<String, Object> content, List<Map<String, Object>> plans,
            List<String> problems, String model) {
        Long id = jdbc.queryForObject("""
                INSERT INTO debate (data_date, status, content, sim_plans, problems, model)
                VALUES (?, ?, ?::jsonb, ?::jsonb, ?::jsonb, ?) RETURNING id
                """, Long.class, Date.valueOf(d), status, ReportService.json(content),
                plans == null ? null : ReportService.json(plans), ReportService.json(problems), model);
        return id == null ? 0 : id;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> maps(Object o) {
        return o instanceof List<?> l ? (List<Map<String, Object>>) (List<?>) l.stream().filter(x -> x instanceof Map<?, ?>)
                .toList() : List.of();
    }

    private static List<String> texts(Object o) {
        return o instanceof List<?> l ? l.stream().map(x -> cut(str(x), 400)).filter(x -> !x.isBlank()).limit(3).toList()
                : List.of();
    }

    private static String str(Object o) {
        return o == null ? "" : o.toString().strip();
    }

    private static String cut(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }
}
