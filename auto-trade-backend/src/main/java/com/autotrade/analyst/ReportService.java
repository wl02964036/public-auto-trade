package com.autotrade.analyst;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.springframework.boot.json.JsonWriter;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.autotrade.analyst.AnalystRepository.NewCall;

/**
 * 收 AI 報告：先用程式驗證，再存。AI 寫錯的判斷不會進資料庫（記在 validation 裡給管理員看）。
 * <p>
 * 報告層級（種類、基準日、標題、calls 格式）不對 → 整份 REJECTED，判斷一筆都不存。
 * 判斷層級的規則：
 * <ul>
 * <li>代號要存在、基準日要有收盤價</li>
 * <li>買進（BUY／ADD）：資料要齊全（canSuggestBuy）；要有買價、停損、股數；買價在跳動單位上、在次一交易日漲跌停之間；
 * 停損 &lt; 買價 &lt; 停利；所有買進的金額合計不能超過可投入預算</li>
 * <li>觀察（WATCH）：要寫條件；不給價格（有給就拿掉）</li>
 * <li>續抱、減碼、賣出（HOLD／REDUCE／SELL）：要有持股；賣出股數不超過持股；賣價（可省略）同樣要合法</li>
 * <li>每日選股（pick）只能是 BUY 或 WATCH，而且不能是已經在自選股的股票</li>
 * <li>同一檔只收第一筆</li>
 * </ul>
 * 筆記本：RULE 樣本數 &lt; 10 降為 NOTE；RULE 要管理員核准才生效。
 */
@Service
public class ReportService {

    static final Set<String> KINDS = Set.of("POSTMARKET", "PREMARKET");
    /** 每週反省：沒有判斷與掛單，只存內容與筆記 */
    static final String WEEKLY = "WEEKLY";
    static final Set<String> ACTIONS = Set.of("BUY", "ADD", "HOLD", "REDUCE", "SELL", "WATCH", "AVOID");
    static final Set<Integer> HORIZONS = Set.of(5, 10, 20);
    static final int MIN_RULE_SAMPLES = 10;
    static final int MAX_CALLS = 40;
    static final Set<String> ROLES = Set.of("CORE", "SATELLITE");
    /** 移動停損的百分比範圍 */
    static final double MIN_TRAILING_PCT = 5;
    static final double MAX_TRAILING_PCT = 20;
    private static final Pattern STOCK_ID = Pattern.compile("[0-9A-Z]{4,6}");

    private final AnalystRepository repository;
    private final DataPackService packs;
    private final com.autotrade.push.Notifier notifier;
    private final SimService sims;

    public ReportService(AnalystRepository repository, DataPackService packs, com.autotrade.push.Notifier notifier,
            SimService sims) {
        this.sims = sims;
        this.repository = repository;
        this.packs = packs;
        this.notifier = notifier;
    }

    public record Stored(long id, String status, int calls, List<String> problems, int simOrders) {
        public Stored(long id, String status, int calls, List<String> problems) {
            this(id, status, calls, problems, 0);
        }
    }

    /** 用管理員的資料包驗證後存起來 */
    @Transactional
    public Stored store(Map<String, Object> report) {
        Long admin = repository.adminUserId();
        if (admin == null) {
            throw new IllegalStateException("沒有管理員帳號");
        }
        // 只建驗證需要的部分（自選股與預算），候選股在驗證時逐檔查
        Map<String, Object> pack = packs.build(admin, false);
        return store(report, pack);
    }

    @SuppressWarnings("unchecked")
    Stored store(Map<String, Object> report, Map<String, Object> pack) {
        if (WEEKLY.equals(str(report.get("kind")))) {
            return storeWeekly(report, pack);
        }
        List<String> problems = new ArrayList<>();
        String kind = str(report.get("kind"));
        String dataDate = str(report.get("dataDate"));
        String model = trim(str(report.get("model")), 60);
        if (!KINDS.contains(kind)) {
            problems.add("kind 必須是 POSTMARKET 或 PREMARKET：" + kind);
        }
        if (pack.get("dataDate") == null || !pack.get("dataDate").equals(dataDate)) {
            problems.add("dataDate " + dataDate + " 跟資料包基準日 " + pack.get("dataDate") + " 不同");
        }
        if (str(report.get("headline")).isBlank()) {
            problems.add("缺 headline");
        }
        Object callsObj = report.getOrDefault("calls", List.of());
        List<?> rawCalls = callsObj instanceof List<?> l ? l : List.of();
        if (!(callsObj instanceof List<?>)) {
            problems.add("calls 必須是陣列");
        } else if (rawCalls.size() > MAX_CALLS) {
            problems.add("calls 超過 " + MAX_CALLS + " 筆");
        }
        LocalDate d = parseDate(dataDate);
        if (!problems.isEmpty() || d == null) {
            long id = repository.insertReport(KINDS.contains(kind) ? kind : "POSTMARKET",
                    d == null ? LocalDate.now() : d, "REJECTED", json(report), json(problems), model);
            return new Stored(id, "REJECTED", 0, problems);
        }

        Map<String, Map<String, Object>> mine = new HashMap<>();
        for (Map<String, Object> s : (List<Map<String, Object>>) pack.getOrDefault("stocks", List.of())) {
            mine.put((String) s.get("stockId"), s);
        }
        Map<String, Object> portfolio = (Map<String, Object>) pack.get("portfolio");
        Long available = portfolio == null || portfolio.get("available") == null ? null
                : ((Number) portfolio.get("available")).longValue();
        double[] fees = fees(portfolio == null ? null : portfolio.get("broker"));
        Map<String, Map<String, Object>> prevPlans = byStock(portfolio == null ? null : portfolio.get("plans"));
        Long riskLimit = portfolio != null && portfolio.get("riskPerPlan") instanceof Number r ? r.longValue() : null;

        List<NewCall> accepted = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        // 分批計畫還沒買的批次（含這次要買的）都要先預留資金
        long reservedTotal = 0;
        for (Object o : rawCalls) {
            if (!(o instanceof Map<?, ?> m)) {
                problems.add("calls 裡有不是物件的項目");
                continue;
            }
            Map<String, Object> c = (Map<String, Object>) m;
            String id = str(c.get("stockId"));
            String label = id + " " + str(c.get("action")) + "：";
            try {
                if (!seen.add(id)) {
                    throw new IllegalArgumentException("同一檔重複，只收第一筆");
                }
                Map<String, Object> s = mine.containsKey(id) ? mine.get(id) : lookUp(id, d);
                NewCall call = check(c, s, mine.containsKey(id), d, problems, label);
                if (call.plan() != null) {
                    double fallback = call.entry() != null ? call.entry().doubleValue() : call.baseClose().doubleValue();
                    // 3 個交易日沒買到要重新評估；碰到停損最多虧總資產 1%
                    try {
                        PositionPlan reviewed = call.plan().reviewedAgainst(prevPlans.get(id), d);
                        // 核心補倉（大盤 ETF）的停損是「暫停加碼價」、不賣，不套每計畫 1% 的風險上限
                        reviewed.checkRisk(fallback, PriceMath.isEtf(id) ? null : riskLimit);
                        call = call.withPlan(reviewed);
                    } catch (IllegalArgumentException e) {
                        if (!call.action().equals("HOLD")) {
                            throw e;
                        }
                        problems.add(label + "分批計畫不採用：" + e.getMessage());
                        call = call.withPlan(null);
                    }
                }
                if (call.plan() != null) {
                    double fallback = call.entry() != null ? call.entry().doubleValue() : call.baseClose().doubleValue();
                    long reserve = call.plan().reserved(fallback, fees[0], (int) fees[1]);
                    if (available != null && reservedTotal + reserve > available) {
                        throw new IllegalArgumentException("分批計畫預留合計 " + (reservedTotal + reserve) + " 超過可投入 "
                                + available);
                    }
                    reservedTotal += reserve;
                }
                accepted.add(call);
            } catch (IllegalArgumentException e) {
                problems.add(label + e.getMessage());
            }
        }

        // AI 帳戶的分批計畫：null 延續上一份報告的計畫（過期的自動放掉）；陣列取代
        List<SimService.Order> simOrders = null;
        Object simRaw = report.get("simOrders");
        Map<String, Object> sim = (Map<String, Object>) pack.get("simAccount");
        boolean simOpen = sim != null && sim.get("ownerId") != null && !Boolean.FALSE.equals(sim.get("opened"));
        List<PositionPlan> simPlans = null;
        if (simOpen) {
            Object rawPlans = report.get("simPlans");
            boolean replace = rawPlans != null;
            if (replace && !(rawPlans instanceof List<?>)) {
                problems.add("AI 帳戶：simPlans 必須是陣列");
                replace = false;
            }
            List<?> source = replace ? (List<?>) rawPlans
                    : (List<?>) sim.getOrDefault("plans", List.of());
            simPlans = SimService.validatePlans(source, sim, id -> stockFor(id, mine, sim, d), d, problems, !replace);
        }
        if (simRaw != null) {
            if (!(simRaw instanceof List<?> list)) {
                problems.add("AI 帳戶：simOrders 必須是陣列");
            } else if (!simOpen) {
                problems.add("AI 帳戶：資料包沒有 AI 帳戶，掛單略過");
            } else {
                simOrders = SimService.validate(list, sim, id -> stockFor(id, mine, sim, d), simPlans, problems);
            }
        }

        long reportId = repository.insertReport(kind, d, "PUBLISHED", json(report), json(problems), model);
        repository.supersede(kind, d, reportId);
        for (NewCall c : accepted) {
            repository.insertCall(reportId, c);
            saveHolding(reportId, mine.get(c.stockId()));
        }
        if (simOrders != null) {
            sims.storeOrders(((Number) sim.get("ownerId")).longValue(), reportId, d, simOrders);
        }
        if (simPlans != null) {
            repository.saveSimPlans(reportId, simPlans.stream().map(PositionPlan::toMap).toList());
        }
        storeLessons(reportId, report.get("lessons"), problems);
        notifier.aiReport(kind.equals("PREMARKET") ? "盤前" : "盤後", dataDate, str(report.get("headline")),
                accepted.size());
        return new Stored(reportId, "PUBLISHED", accepted.size(), problems, simOrders == null ? -1 : simOrders.size());
    }

    /** 週報：基準日要跟資料包一樣、要有一句話總結與 weekly 內容；筆記照一般規則（規則要 10 筆樣本、要核准） */
    private Stored storeWeekly(Map<String, Object> report, Map<String, Object> pack) {
        List<String> problems = new ArrayList<>();
        String dataDate = str(report.get("dataDate"));
        String model = trim(str(report.get("model")), 60);
        LocalDate d = parseDate(dataDate);
        if (pack.get("dataDate") == null || !pack.get("dataDate").equals(dataDate)) {
            problems.add("dataDate " + dataDate + " 跟資料包基準日 " + pack.get("dataDate") + " 不同");
        }
        if (str(report.get("headline")).isBlank()) {
            problems.add("缺 headline");
        }
        if (!(report.get("weekly") instanceof Map<?, ?>)) {
            problems.add("缺 weekly（週報內容）");
        }
        if (report.get("calls") instanceof List<?> l && !l.isEmpty()) {
            problems.add("週報不收判斷，calls 已忽略");
        }
        if (d == null || problems.stream().anyMatch(p -> !p.startsWith("週報不收判斷"))) {
            long id = repository.insertReport(WEEKLY, d == null ? LocalDate.now() : d, "REJECTED", json(report),
                    json(problems), model);
            return new Stored(id, "REJECTED", 0, problems);
        }
        Map<String, Object> content = new java.util.LinkedHashMap<>(report);
        content.remove("calls");
        content.remove("simOrders");
        content.remove("simPlans");
        long reportId = repository.insertReport(WEEKLY, d, "PUBLISHED", json(content), json(problems), model);
        repository.supersede(WEEKLY, d, reportId);
        storeLessons(reportId, report.get("lessons"), problems);
        notifier.aiWeekly(dataDate, str(report.get("headline")));
        return new Stored(reportId, "PUBLISHED", 0, problems);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> stockFor(String id, Map<String, Map<String, Object>> mine, Map<String, Object> sim,
            LocalDate d) {
        if (mine.containsKey(id)) {
            return mine.get(id);
        }
        for (Map<String, Object> s : (List<Map<String, Object>>) sim.getOrDefault("stocks", List.of())) {
            if (id.equals(s.get("stockId"))) {
                return s;
            }
        }
        return lookUp(id, d);
    }

    /** 券商手續費設定 {折扣, 最低手續費}；沒有就用預設（國泰 2.8 折、最低 1 元） */
    @SuppressWarnings("unchecked")
    static double[] fees(Object broker) {
        if (broker instanceof Map<?, ?> b && b.get("feeDiscount") instanceof Number disc
                && b.get("minFee") instanceof Number min) {
            return new double[] { disc.doubleValue(), min.doubleValue() };
        }
        return new double[] { 0.28, 1 };
    }

    private Map<String, Object> lookUp(String id, LocalDate d) {
        if (!STOCK_ID.matcher(id).matches()) {
            throw new IllegalArgumentException("代號格式不對");
        }
        Map<String, Object> s = packs.stock(id, d);
        if (s.get("name") == null) {
            throw new IllegalArgumentException("查無此股票");
        }
        return s;
    }

    @SuppressWarnings("unchecked")
    static NewCall check(Map<String, Object> c, Map<String, Object> s, boolean inMyList, LocalDate d,
            List<String> problems, String label) {
        String id = (String) s.get("stockId");
        String action = str(c.get("action"));
        if (!ACTIONS.contains(action)) {
            throw new IllegalArgumentException("action 不合法");
        }
        Object closeObj = s.get("close");
        if (closeObj == null) {
            throw new IllegalArgumentException("基準日沒有收盤價");
        }
        boolean etf = PriceMath.isEtf(id);
        double close = ((Number) closeObj).doubleValue();
        double up = ((Number) s.get("nextLimitUp")).doubleValue();
        double down = ((Number) s.get("nextLimitDown")).doubleValue();
        Integer horizon = integer(c.get("horizonDays"));
        if (horizon == null || !HORIZONS.contains(horizon)) {
            throw new IllegalArgumentException("horizonDays 只能是 5、10、20");
        }
        Integer confidence = integer(c.get("confidence"));
        if (confidence != null && (confidence < 1 || confidence > 5)) {
            throw new IllegalArgumentException("confidence 只能是 1～5");
        }
        String rationale = str(c.get("rationale")).strip();
        if (rationale.isEmpty()) {
            throw new IllegalArgumentException("缺理由");
        }
        String conditions = str(c.get("conditions")).strip();
        boolean pick = Boolean.TRUE.equals(c.get("pick"));
        // 每日選股只是分類：標錯（自選股裡的股票、或不是買進／觀察）只拿掉標記，判斷本身照常檢查與保留
        if (pick && (inMyList || !(action.equals("BUY") || action.equals("WATCH")))) {
            pick = false;
            problems.add(label + (inMyList ? "已在自選股裡，不算每日選股，已改成一般判斷"
                    : "每日選股只能是買進或觀察，已改成一般判斷"));
        }
        Double entry = number(c.get("entryPrice"));
        Double target = number(c.get("targetPrice"));
        Double stop = number(c.get("stopPrice"));
        Integer shares = integer(c.get("shares"));
        Map<String, Object> holding = (Map<String, Object>) s.get("holding");
        long held = holding == null ? 0 : ((Number) holding.get("shares")).longValue();

        switch (action) {
            case "BUY", "ADD" -> {
                if (!Boolean.TRUE.equals(s.get("canSuggestBuy"))) {
                    throw new IllegalArgumentException("資料不齊全，不能建議買進：" + s.get("missing"));
                }
                if (action.equals("ADD") && held == 0) {
                    throw new IllegalArgumentException("沒有持股不能加碼");
                }
                if (entry == null || stop == null || shares == null || shares < 1) {
                    throw new IllegalArgumentException("買進要有買價、停損、股數");
                }
                checkPrice("買價", entry, etf, down, up);
                if (!(stop < entry)) {
                    throw new IllegalArgumentException("停損要低於買價");
                }
                checkTick("停損", stop, etf);
                if (target != null) {
                    if (!(target > entry)) {
                        throw new IllegalArgumentException("停利要高於買價");
                    }
                    checkTick("停利", target, etf);
                }
            }
            case "HOLD", "REDUCE", "SELL" -> {
                if (held == 0) {
                    throw new IllegalArgumentException("沒有持股");
                }
                if (shares != null && (shares < 1 || shares > held)) {
                    throw new IllegalArgumentException("股數超過持股 " + held);
                }
                if (entry != null) {
                    checkPrice("賣價", entry, etf, down, up);
                }
                if (action.equals("HOLD")) {
                    shares = null;
                }
            }
            case "WATCH" -> {
                if (conditions.isEmpty()) {
                    throw new IllegalArgumentException("觀察要寫條件（什麼時候才建議買）");
                }
                if (entry != null || target != null || stop != null || shares != null) {
                    problems.add(label + "觀察不給價格與股數，已拿掉");
                }
                entry = target = stop = null;
                shares = null;
            }
            default -> {
                entry = target = stop = null;
                shares = null;
            }
        }
        // 分批計畫：買進、加碼一定要有；續抱可以帶著還在進行的計畫（等下一批）；其他動作不留計畫
        PositionPlan plan = null;
        if (action.equals("BUY") || action.equals("ADD")) {
            plan = PositionPlan.parse(id, c.get("plan"), stop, etf, d);
            if (shares > plan.remainingShares()) {
                throw new IllegalArgumentException("這次買 " + shares + " 股超過計畫還沒買的 " + plan.remainingShares() + " 股");
            }
            if (!(entry > plan.stop())) {
                throw new IllegalArgumentException("買價要高於停損");
            }
        } else if (action.equals("HOLD") && c.get("plan") != null) {
            try {
                plan = PositionPlan.parse(id, c.get("plan"), stop, etf, d);
            } catch (IllegalArgumentException e) {
                problems.add(label + "分批計畫不採用：" + e.getMessage());
            }
        } else if (c.get("plan") != null) {
            problems.add(label + "只有買進、加碼、續抱可以帶分批計畫，已拿掉");
        }
        // 持股角色：核心（長期、定期定額）或衛星（分批進出）；只給持股或要買的股票
        String role = str(c.get("role")).strip().toUpperCase();
        if (!role.isEmpty() && !ROLES.contains(role)) {
            problems.add(label + "role 只能是 CORE 或 SATELLITE，已拿掉");
            role = "";
        }
        if (!role.isEmpty() && held == 0 && !(action.equals("BUY") || action.equals("ADD"))) {
            role = "";
        }
        // 分批賣出：到目標價先賣一部分，其餘用移動停損
        Map<String, Object> exit = null;
        if (c.get("exit") != null) {
            if (held == 0 || !(action.equals("HOLD") || action.equals("REDUCE"))) {
                problems.add(label + "只有持股的續抱、減碼可以帶分批賣出計畫，已拿掉");
            } else {
                try {
                    exit = parseExit(c.get("exit"), held, close, etf);
                } catch (IllegalArgumentException e) {
                    problems.add(label + "分批賣出計畫不採用：" + e.getMessage());
                }
            }
        }
        return new NewCall(id, action, pick, d, BigDecimal.valueOf(close), bd(entry), bd(target), bd(stop), shares,
                horizon, confidence, trim(rationale, 2000), conditions.isEmpty() ? null : trim(conditions, 1000), plan,
                role.isEmpty() ? null : role, exit);
    }

    /** 判斷表格要顯示均價：記下寫報告時這檔的持股股數與每股均價 */
    private void saveHolding(long reportId, Map<String, Object> stock) {
        if (stock == null || !(stock.get("holding") instanceof Map<?, ?> h) || !(h.get("shares") instanceof Number n)
                || n.longValue() <= 0) {
            return;
        }
        long shares = n.longValue();
        BigDecimal avg = h.get("cost") instanceof Number c
                ? BigDecimal.valueOf(c.doubleValue()).divide(BigDecimal.valueOf(shares), 4, java.math.RoundingMode.HALF_UP)
                : null;
        repository.saveHolding(reportId, (String) stock.get("stockId"), shares, avg);
    }

    /** 分批賣出計畫：{targetPrice（高於收盤）, targetShares（不超過持股）, trailingPct（5～20，預設 8）, note} */
    @SuppressWarnings("unchecked")
    static Map<String, Object> parseExit(Object raw, long held, double close, boolean etf) {
        if (!(raw instanceof Map<?, ?> m)) {
            throw new IllegalArgumentException("exit 要是物件");
        }
        Map<String, Object> e = (Map<String, Object>) m;
        Map<String, Object> out = new java.util.LinkedHashMap<>();
        Double target = number(e.get("targetPrice"));
        Integer shares = integer(e.get("targetShares"));
        if (target != null || shares != null) {
            if (target == null || shares == null) {
                throw new IllegalArgumentException("目標價與目標區要賣的股數要一起給");
            }
            checkTick("目標價", target, etf);
            if (!(target > close)) {
                throw new IllegalArgumentException("目標價 " + target + " 要高於收盤 " + close + "（已經到了就直接減碼）");
            }
            if (shares < 1 || shares > held) {
                throw new IllegalArgumentException("目標區要賣的股數要在 1～" + held + " 之間");
            }
        }
        Double pct = number(e.get("trailingPct"));
        if (pct == null) {
            pct = 8.0;
        }
        if (pct < MIN_TRAILING_PCT || pct > MAX_TRAILING_PCT) {
            throw new IllegalArgumentException("移動停損要在 " + MIN_TRAILING_PCT + "%～" + MAX_TRAILING_PCT + "% 之間");
        }
        out.put("targetPrice", target);
        out.put("targetShares", shares);
        out.put("trailingPct", pct);
        String note = str(e.get("note")).strip();
        out.put("note", note.isEmpty() ? null : trim(note, 300));
        return out;
    }

    /** 資料包裡的計畫清單 → 代號對計畫 */
    @SuppressWarnings("unchecked")
    static Map<String, Map<String, Object>> byStock(Object plans) {
        Map<String, Map<String, Object>> out = new HashMap<>();
        if (plans instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof Map<?, ?> m && m.get("stockId") != null) {
                    out.put(m.get("stockId").toString(), (Map<String, Object>) m);
                }
            }
        }
        return out;
    }

    static void checkPrice(String what, double p, boolean etf, double down, double up) {
        checkTick(what, p, etf);
        if (p < down || p > up) {
            throw new IllegalArgumentException(what + " " + p + " 超出次一交易日漲跌停 " + down + "～" + up);
        }
    }

    static void checkTick(String what, double p, boolean etf) {
        BigDecimal v = BigDecimal.valueOf(p);
        if (v.signum() <= 0 || PriceMath.floorToTick(v, etf).compareTo(v) != 0) {
            throw new IllegalArgumentException(what + " " + p + " 不在跳動單位上");
        }
    }

    @SuppressWarnings("unchecked")
    private void storeLessons(long reportId, Object lessons, List<String> problems) {
        if (!(lessons instanceof List<?> list)) {
            return;
        }
        for (Object o : list) {
            if (!(o instanceof Map<?, ?> m)) {
                continue;
            }
            Map<String, Object> l = (Map<String, Object>) m;
            String text = str(l.get("text")).strip();
            if (text.isEmpty()) {
                continue;
            }
            String kind = str(l.get("kind"));
            Integer n = integer(l.get("sampleSize"));
            if (kind.equals("RULE") && (n == null || n < MIN_RULE_SAMPLES)) {
                problems.add("規則「" + trim(text, 30) + "」樣本數 " + n + " 不到 " + MIN_RULE_SAMPLES + "，改存成筆記");
                kind = "NOTE";
            }
            if (!kind.equals("RULE")) {
                kind = "NOTE";
            }
            repository.insertLesson(reportId, kind, trim(text, 1000), trim(str(l.get("evidence")), 2000), n,
                    kind.equals("RULE") ? "PROPOSED" : "ACTIVE");
        }
    }

    // ------------------------------------------------------------ 小工具

    static String json(Object o) {
        return JsonWriter.standard().writeToString(o);
    }

    /** 縮排過的 JSON（給 Claude 用 Read 讀：一行太長會被截斷） */
    static String prettyJson(Object o) {
        String s = json(o);
        StringBuilder out = new StringBuilder(s.length() * 2);
        int indent = 0;
        boolean inString = false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (inString) {
                out.append(ch);
                if (ch == '\\') {
                    out.append(s.charAt(++i));
                } else if (ch == '"') {
                    inString = false;
                }
                continue;
            }
            switch (ch) {
                case '"' -> {
                    inString = true;
                    out.append(ch);
                }
                case '{', '[' -> {
                    char close = ch == '{' ? '}' : ']';
                    if (i + 1 < s.length() && s.charAt(i + 1) == close) {
                        out.append(ch).append(close);
                        i++;
                    } else {
                        out.append(ch).append('\n').append("  ".repeat(++indent));
                    }
                }
                case '}', ']' -> out.append('\n').append("  ".repeat(--indent)).append(ch);
                case ',' -> out.append(ch).append('\n').append("  ".repeat(indent));
                case ':' -> out.append(": ");
                default -> out.append(ch);
            }
        }
        return out.append('\n').toString();
    }

    private static String str(Object o) {
        return o == null ? "" : o.toString();
    }

    private static String trim(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }

    private static Double number(Object o) {
        if (o == null) {
            return null;
        }
        if (o instanceof Number n) {
            return n.doubleValue();
        }
        throw new IllegalArgumentException("數字格式不對：" + o);
    }

    private static Integer integer(Object o) {
        Double v = number(o);
        if (v == null) {
            return null;
        }
        if (v != Math.rint(v)) {
            throw new IllegalArgumentException("必須是整數：" + o);
        }
        return v.intValue();
    }

    private static BigDecimal bd(Double v) {
        return v == null ? null : BigDecimal.valueOf(v);
    }

    private static LocalDate parseDate(String s) {
        try {
            return LocalDate.parse(s);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** 測試用：把 LinkedHashMap 當 JSON 物件 */
    static Map<String, Object> obj(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }
}
