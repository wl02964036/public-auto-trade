package com.autotrade.analyst;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Pattern;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.autotrade.mystock.MyStockModels.Broker;
import com.autotrade.mystock.MyStockModels.LotKind;
import com.autotrade.mystock.MyStockModels.Side;
import com.autotrade.mystock.MyStockModels.TradeStatus;
import com.autotrade.mystock.MyStockRepository;
import com.autotrade.mystock.MyStockService;

/**
 * AI 帳戶（模擬帳戶）：AI 分析師用虛擬資金照自己的判斷下單。
 * <ul>
 * <li>開戶：起始 {@link #START_CASH} 元現金，券商設定複製擁有者的</li>
 * <li>下單：報告的 simOrders，只在報告基準日的下一個交易日有效；同一個基準日再下單（盤前報告）會取代之前的單</li>
 * <li>撮合：限價買當天最低價碰到就成交（開盤更低用開盤價）；限價賣當天最高價碰到就成交（開盤更高用開盤價）；
 * 開盤賣用開盤價。先處理賣再處理買。手續費、證交稅照券商設定；不自動停損停利</li>
 * <li>除權息：除權息日前一天有持股，就把除權息參考價的差額（前一日收盤 − 參考價）× 股數記成現金</li>
 * <li>每日總資產跟「同樣的錢全部買 0050」比</li>
 * </ul>
 * 結算可以重跑（每張單只會撮合一次、除權息只入帳一次、每日總資產覆蓋）。
 */
@Service
public class SimService {

    public static final long START_CASH = 300_000;
    public static final String BENCHMARK = "0050";
    static final int MAX_ORDERS = 20;
    private static final ZoneId TAIPEI = ZoneId.of("Asia/Taipei");
    private static final Pattern STOCK_ID = Pattern.compile("[0-9A-Z]{4,6}");
    private static final List<String> DIVIDEND_KINDS = List.of("息", "權", "權息");

    private final JdbcTemplate jdbc;
    private final MyStockService myStocks;
    private final MyStockRepository myStockRepository;

    public SimService(JdbcTemplate jdbc, MyStockService myStocks, MyStockRepository myStockRepository) {
        this.jdbc = jdbc;
        this.myStocks = myStocks;
        this.myStockRepository = myStockRepository;
    }

    public record Account(long userId, LocalDate startDate, long startCash, String benchmark,
            BigDecimal benchmarkStart, boolean mirror) {
    }

    /** 驗證過的掛單 */
    public record Order(String stockId, String side, String type, BigDecimal price, long shares, String reason) {
    }

    // ------------------------------------------------------------------ 開戶

    /** 擁有者（管理員）的 AI 帳戶；還沒有就開戶 */
    @Transactional
    public Account account(long ownerId) {
        Optional<Account> found = find(ownerId);
        if (found.isPresent()) {
            return found.get();
        }
        jdbc.update("""
                INSERT INTO app_user (google_sub, display_name, role, ai_owner_id)
                VALUES (?, 'AI 帳戶', 'MEMBER', ?) ON CONFLICT DO NOTHING
                """, "ai-account:" + ownerId, ownerId);
        long uid = jdbc.queryForObject("SELECT id FROM app_user WHERE ai_owner_id = ?", Long.class, ownerId);
        LocalDate start = latestTradingDate();
        if (start == null) {
            start = LocalDate.now(TAIPEI);
        }
        BigDecimal benchmarkStart = close(BENCHMARK, start);
        int created = jdbc.update("""
                INSERT INTO sim_account (user_id, start_date, start_cash, benchmark, benchmark_start)
                VALUES (?, ?, ?, ?, ?) ON CONFLICT DO NOTHING
                """, uid, Date.valueOf(start), START_CASH, BENCHMARK, benchmarkStart);
        if (created == 1) {
            jdbc.update("INSERT INTO sim_cash (user_id, trade_date, kind, amount, note) VALUES (?, ?, 'DEPOSIT', ?, ?)",
                    uid, Date.valueOf(start), START_CASH, "開戶");
            Broker b = myStocks.broker(ownerId);
            myStockRepository.saveBroker(uid, b.broker(), b.feeDiscount(), b.minFee());
            saveNav(uid, start, START_CASH, 0, START_CASH, START_CASH);
        }
        return find(ownerId).orElseThrow();
    }

    /**
     * 重設 AI 帳戶（不可逆）：刪掉整個 AI 帳戶（持股、交易、現金帳、掛單、每日總資產，資料表都是 ON DELETE CASCADE）、
     * 報告裡的 AI 帳戶分批計畫與擁有者的每日總資產，用最新交易日重新開戶。
     * <p>
     * 影子帳戶：複製擁有者當時的一般持股（股數、成本）與可投入現金（預算 + 已實現損益 − 一般持股成本，定期定額不算），
     * 之後完全照 AI 的判斷操作；擁有者改預算時同一天同步入金。起始資產 = 現金 + 持股市值（那天收盤），0050 對照也從這個金額算起。
     * 擁有者沒有預算也沒有一般持股就照舊用 30 萬現金開戶。報告裡的 AI 下單紀錄（報告內容本身）保留。
     */
    @Transactional
    public Account reset(long ownerId) {
        jdbc.update("DELETE FROM app_user WHERE ai_owner_id = ?", ownerId);
        jdbc.update("UPDATE ai_report SET sim_plans = NULL WHERE sim_plans IS NOT NULL");
        jdbc.update("DELETE FROM owner_nav WHERE user_id = ?", ownerId);
        LocalDate start = latestTradingDate();
        if (start == null) {
            start = LocalDate.now(TAIPEI);
        }
        List<Map<String, Object>> lots = jdbc.queryForList("""
                SELECT stock_id, shares, cost FROM user_lot WHERE user_id = ? AND kind = 'NORMAL' ORDER BY stock_id
                """, ownerId);
        Long budget = myStocks.budget(ownerId);
        if (budget == null && lots.isEmpty()) {
            return account(ownerId);
        }
        long cash = ownerCash(ownerId);
        long mv = 0;
        for (Map<String, Object> l : lots) {
            BigDecimal close = close((String) l.get("stock_id"), start);
            if (close != null) {
                mv += SellCost.amount(((Number) l.get("shares")).longValue(), close.doubleValue());
            }
        }
        long total = cash + mv;
        if (total <= 0) {
            return account(ownerId);
        }
        jdbc.update("""
                INSERT INTO app_user (google_sub, display_name, role, ai_owner_id)
                VALUES (?, 'AI 帳戶', 'MEMBER', ?) ON CONFLICT DO NOTHING
                """, "ai-account:" + ownerId, ownerId);
        long uid = jdbc.queryForObject("SELECT id FROM app_user WHERE ai_owner_id = ?", Long.class, ownerId);
        jdbc.update("""
                INSERT INTO sim_account (user_id, start_date, start_cash, benchmark, benchmark_start, mirror)
                VALUES (?, ?, ?, ?, ?, true)
                """, uid, Date.valueOf(start), total, BENCHMARK, close(BENCHMARK, start));
        if (cash != 0) {
            jdbc.update("INSERT INTO sim_cash (user_id, trade_date, kind, amount, note) VALUES (?, ?, 'DEPOSIT', ?, ?)",
                    uid, Date.valueOf(start), cash, "開戶：複製管理員的可投入");
        }
        for (Map<String, Object> l : lots) {
            openingLot(uid, (String) l.get("stock_id"), ((Number) l.get("shares")).longValue(),
                    (BigDecimal) l.get("cost"), start);
        }
        Broker b = myStocks.broker(ownerId);
        myStockRepository.saveBroker(uid, b.broker(), b.feeDiscount(), b.minFee());
        saveNav(uid, start, cash, mv, total, total);
        saveOwnerNav(ownerId, start, cash, mv);
        return find(ownerId).orElseThrow();
    }

    /**
     * 多空辯論帳戶：複製一個 AI 帳戶現在的持股（股數、成本）與現金另開一個，之後各走各的。
     * 掛在原帳戶底下（ai_owner_id = 原帳戶的使用者），所以 ownerId 用原帳戶的使用者 id；不是影子帳戶，不同步入金。
     */
    @Transactional
    public Account openCopy(long sourceUserId) {
        if (find(sourceUserId).isPresent()) {
            return find(sourceUserId).orElseThrow();
        }
        LocalDate start = latestTradingDate();
        List<Map<String, Object>> lots = jdbc.queryForList(
                "SELECT stock_id, sum(shares) AS shares, sum(cost) AS cost FROM user_lot WHERE user_id = ? "
                        + "GROUP BY stock_id ORDER BY stock_id", sourceUserId);
        long cash = cash(sourceUserId);
        long mv = 0;
        for (Map<String, Object> l : lots) {
            BigDecimal close = close((String) l.get("stock_id"), start);
            if (close != null) {
                mv += SellCost.amount(((Number) l.get("shares")).longValue(), close.doubleValue());
            }
        }
        long total = cash + mv;
        if (start == null || total <= 0) {
            throw new IllegalStateException("沒有收盤資料或原帳戶沒有資產，不能複製");
        }
        long uid = jdbc.queryForObject("""
                INSERT INTO app_user (google_sub, display_name, role, ai_owner_id)
                VALUES (?, '多空辯論帳戶', 'MEMBER', ?) RETURNING id
                """, Long.class, "ai-account:" + sourceUserId, sourceUserId);
        jdbc.update("""
                INSERT INTO sim_account (user_id, start_date, start_cash, benchmark, benchmark_start)
                VALUES (?, ?, ?, ?, ?)
                """, uid, Date.valueOf(start), total, BENCHMARK, close(BENCHMARK, start));
        if (cash != 0) {
            jdbc.update("INSERT INTO sim_cash (user_id, trade_date, kind, amount, note) VALUES (?, ?, 'DEPOSIT', ?, ?)",
                    uid, Date.valueOf(start), cash, "開戶：複製 AI 帳戶的現金");
        }
        for (Map<String, Object> l : lots) {
            openingLot(uid, (String) l.get("stock_id"), ((Number) l.get("shares")).longValue(),
                    (BigDecimal) l.get("cost"), start);
        }
        Broker b = myStocks.broker(sourceUserId);
        myStockRepository.saveBroker(uid, b.broker(), b.feeDiscount(), b.minFee());
        saveNav(uid, start, cash, mv, total, total);
        return find(sourceUserId).orElseThrow();
    }

    /** 開戶時複製來的持股：也記成一筆交易，除權息入帳看「除權息日前一天持有的股數」要用到 */
    private void openingLot(long uid, String id, long shares, BigDecimal cost, LocalDate start) {
        myStockRepository.upsertStock(uid, id, null);
        myStockRepository.saveLot(uid, id, LotKind.NORMAL, shares, cost);
        jdbc.update("""
                INSERT INTO user_trade (user_id, stock_id, kind, side, trade_date, shares, amount, fee, tax, status)
                VALUES (?, ?, 'NORMAL', 'BUY', ?, ?, ?, 0, 0, 'CONFIRMED')
                """, uid, id, Date.valueOf(start), shares, cost.setScale(0, RoundingMode.HALF_UP).longValue());
    }

    /** 擁有者的可投入（預算 + 已實現損益 − 一般持股成本，不小於 0）；沒有預算當 0 */
    private long ownerCash(long ownerId) {
        Long budget = myStocks.budget(ownerId);
        BigDecimal normalCost = jdbc.queryForObject(
                "SELECT coalesce(sum(cost), 0) FROM user_lot WHERE user_id = ? AND kind = 'NORMAL'", BigDecimal.class,
                ownerId);
        long cost = normalCost == null ? 0 : normalCost.setScale(0, RoundingMode.HALF_UP).longValue();
        return Math.max(0, (budget == null ? 0 : budget) + myStocks.realizedCash(ownerId) - cost);
    }

    /** 擁有者那天的總資產（一般持股市值 + 可投入），跟影子帳戶比 */
    private void saveOwnerNav(long ownerId, LocalDate d, long cash, long mv) {
        jdbc.update("""
                INSERT INTO owner_nav (user_id, trade_date, cash, market_value, total) VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (user_id, trade_date) DO UPDATE SET cash = EXCLUDED.cash,
                    market_value = EXCLUDED.market_value, total = EXCLUDED.total
                """, ownerId, Date.valueOf(d), cash, mv, cash + mv);
    }

    private void saveOwnerNav(long ownerId, LocalDate d) {
        long mv = 0;
        for (Map<String, Object> l : jdbc.queryForList(
                "SELECT stock_id, shares FROM user_lot WHERE user_id = ? AND kind = 'NORMAL'", ownerId)) {
            BigDecimal close = close((String) l.get("stock_id"), d);
            if (close != null) {
                mv += SellCost.amount(((Number) l.get("shares")).longValue(), close.doubleValue());
            }
        }
        saveOwnerNav(ownerId, d, ownerCash(ownerId), mv);
    }

    /** 影子帳戶：擁有者開戶後改預算的入金／出金，同一天同步進 AI 帳戶（每筆只同步一次） */
    private List<String> syncDeposits(Account a, long ownerId) {
        List<String> log = new ArrayList<>();
        for (Map<String, Object> f : jdbc.queryForList("""
                SELECT f.id, GREATEST(f.flow_date, a.start_date + 1) AS flow_date, f.amount
                FROM budget_flow f JOIN sim_account a ON a.user_id = ?
                WHERE f.user_id = ? AND f.created_at > a.created_at
                  AND NOT EXISTS (SELECT 1 FROM sim_cash c WHERE c.user_id = ? AND c.note = 'budget_flow:' || f.id)
                ORDER BY f.id
                """, a.userId(), ownerId, a.userId())) {
            long amount = ((Number) f.get("amount")).longValue();
            jdbc.update("""
                    INSERT INTO sim_cash (user_id, trade_date, kind, amount, note) VALUES (?, ?, 'DEPOSIT', ?, ?)
                    """, a.userId(), f.get("flow_date"), amount, "budget_flow:" + f.get("id"));
            log.add("管理員改預算，AI 帳戶同步" + (amount >= 0 ? "入金 " : "出金 ") + Math.abs(amount) + " 元");
        }
        return log;
    }

    /** AI 帳戶（不開戶，查不到就是 empty） */
    public Optional<Account> existing(long ownerId) {
        return find(ownerId);
    }

    private Optional<Account> find(long ownerId) {
        return jdbc.query("""
                SELECT a.user_id, a.start_date, a.start_cash, a.benchmark, a.benchmark_start, a.mirror
                FROM sim_account a JOIN app_user u ON u.id = a.user_id WHERE u.ai_owner_id = ?
                """, (rs, i) -> new Account(rs.getLong(1), rs.getDate(2).toLocalDate(), rs.getLong(3),
                rs.getString(4), rs.getBigDecimal(5), rs.getBoolean(6)), ownerId).stream().findFirst();
    }

    // ------------------------------------------------------------------ 資料包與畫面

    /**
     * AI 帳戶目前的狀態（資料包與後台用）：現金、持股（基準日收盤估值）、掛單、最近的成交、每日總資產。
     */
    public Map<String, Object> snapshot(long ownerId, LocalDate d, int navLimit, int orderLimit) {
        Account a = account(ownerId);
        long uid = a.userId();
        Broker broker = myStocks.broker(uid);
        long cash = cash(uid);
        List<Map<String, Object>> holdings = new ArrayList<>();
        long marketValue = 0;
        for (Map<String, Object> row : jdbc.queryForList("""
                SELECT l.stock_id, sum(l.shares) AS shares, sum(l.cost) AS cost, i.stock_name AS name
                FROM user_lot l LEFT JOIN stock_info i ON i.stock_id = l.stock_id
                WHERE l.user_id = ? GROUP BY l.stock_id, i.stock_name ORDER BY l.stock_id
                """, uid)) {
            String id = (String) row.get("stock_id");
            long shares = ((Number) row.get("shares")).longValue();
            long cost = ((BigDecimal) row.get("cost")).setScale(0, RoundingMode.HALF_UP).longValue();
            BigDecimal close = close(id, d);
            Map<String, Object> h = new LinkedHashMap<>();
            h.put("stockId", id);
            h.put("name", row.get("name"));
            h.put("shares", shares);
            h.put("cost", cost);
            h.put("avgCost", Math.round(cost * 100.0 / shares) / 100.0);
            h.put("close", close == null ? null : close.doubleValue());
            if (close != null) {
                long value = SellCost.amount(shares, close.doubleValue());
                marketValue += value;
                h.put("value", value);
                h.put("pnl", value - cost);
                h.put("pnlPct", cost == 0 ? null : Math.round((value - cost) * 10000.0 / cost) / 100.0);
            }
            holdings.add(h);
        }
        long total = cash + marketValue;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("startDate", a.startDate().toString());
        m.put("startCash", a.startCash());
        m.put("mirror", a.mirror());
        m.put("cash", cash);
        m.put("marketValue", marketValue);
        m.put("total", total);
        Long bench = benchmarkValue(a, d);
        // 報酬率一律用時間加權（扣掉中途的入金／出金）；沒有入金時跟（總資產 − 起始）÷ 起始一樣
        List<Map<String, Object>> curve = curve(a, ownerId);
        Map<String, Object> last = curve.isEmpty() ? null : curve.get(curve.size() - 1);
        m.put("returnPct", last != null && last.get("ai") != null ? last.get("ai")
                : Math.round((total - a.startCash()) * 10000.0 / a.startCash()) / 100.0);
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("stockId", a.benchmark());
        b.put("value", bench);
        b.put("returnPct", last != null && last.get("benchmark") != null ? last.get("benchmark")
                : bench == null ? null : Math.round((bench - a.startCash()) * 10000.0 / a.startCash()) / 100.0);
        m.put("benchmark", b);
        if (a.mirror()) {
            Map<String, Object> o = new LinkedHashMap<>();
            Map<String, Object> on = jdbc.queryForList("""
                    SELECT to_char(trade_date, 'YYYY-MM-DD') AS date, cash, market_value AS "marketValue", total
                    FROM owner_nav WHERE user_id = ? ORDER BY trade_date DESC LIMIT 1
                    """, ownerId).stream().findFirst().orElse(null);
            o.put("date", on == null ? null : on.get("date"));
            o.put("total", on == null ? null : on.get("total"));
            o.put("returnPct", last == null ? null : last.get("owner"));
            m.put("owner", o);
        }
        m.put("curve", curve);
        m.put("broker", Map.of("feeDiscount", broker.feeDiscount(), "minFee", broker.minFee()));
        m.put("holdings", holdings);
        m.put("openOrders", orders(uid, "status = 'OPEN'", 50));
        m.put("recentOrders", orders(uid, "status IN ('FILLED', 'EXPIRED')", orderLimit));
        List<Map<String, Object>> nav = jdbc.queryForList("""
                SELECT to_char(trade_date, 'YYYY-MM-DD') AS date, cash, market_value AS "marketValue", total,
                    benchmark_value AS "benchmarkValue"
                FROM sim_nav WHERE user_id = ? ORDER BY trade_date DESC LIMIT ?
                """, uid, navLimit);
        java.util.Collections.reverse(nav);
        m.put("nav", nav);
        return m;
    }

    /**
     * 已開戶才給快照；還沒開戶回傳 empty（畫面與資料包預覽不開戶，開戶只在結算時：
     * 開戶日 = 當時最新的交易日，0050 對照組從那天收盤算起，跟 AI 第一次能下單的時間一致）
     */
    public Optional<Map<String, Object>> snapshotIfOpened(long ownerId, LocalDate d, int navLimit, int orderLimit) {
        return find(ownerId).isPresent() ? Optional.of(snapshot(ownerId, d, navLimit, orderLimit)) : Optional.empty();
    }

    private List<Map<String, Object>> orders(long uid, String where, int limit) {
        return jdbc.queryForList("""
                SELECT o.id, to_char(o.base_date, 'YYYY-MM-DD') AS "baseDate", o.stock_id AS "stockId",
                    i.stock_name AS name, o.side, o.order_type AS type, o.price, o.shares, o.reason, o.status,
                    to_char(o.trade_date, 'YYYY-MM-DD') AS "tradeDate", o.fill_price AS "fillPrice", o.amount, o.fee,
                    o.tax, o.note, o.report_id AS "reportId"
                FROM sim_order o LEFT JOIN stock_info i ON i.stock_id = o.stock_id
                WHERE o.user_id = ? AND o.""" + where + """
                 ORDER BY o.base_date DESC, o.id DESC LIMIT ?
                """, uid, limit);
    }

    // ------------------------------------------------------------------ 下單

    /**
     * 驗證報告的 simOrders。不合格的單拿掉並寫進 problems。
     *
     * @param sim     資料包的 simAccount（現金、持股、券商設定）
     * @param stockOf 查一檔股票的資料包內容（收盤、漲跌停、資料齊全度）；查無此股丟 IllegalArgumentException
     */
    @SuppressWarnings("unchecked")
    static List<Order> validate(List<?> raw, Map<String, Object> sim, Function<String, Map<String, Object>> stockOf,
            List<PositionPlan> plans, List<String> problems) {
        Map<String, PositionPlan> planOf = new HashMap<>();
        if (plans != null) {
            plans.forEach(p -> planOf.put(p.stockId(), p));
        }
        List<Order> out = new ArrayList<>();
        if (raw.size() > MAX_ORDERS) {
            problems.add("AI 帳戶：掛單超過 " + MAX_ORDERS + " 筆，只收前 " + MAX_ORDERS + " 筆");
        }
        Map<String, Object> broker = (Map<String, Object>) sim.get("broker");
        double discount = ((Number) broker.get("feeDiscount")).doubleValue();
        int minFee = ((Number) broker.get("minFee")).intValue();
        double cashLeft = ((Number) sim.get("cash")).doubleValue();
        Map<String, Long> held = new HashMap<>();
        for (Map<String, Object> h : (List<Map<String, Object>>) sim.getOrDefault("holdings", List.of())) {
            held.put((String) h.get("stockId"), ((Number) h.get("shares")).longValue());
        }
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Object o : raw.subList(0, Math.min(raw.size(), MAX_ORDERS))) {
            if (!(o instanceof Map<?, ?> m)) {
                problems.add("AI 帳戶：掛單裡有不是物件的項目");
                continue;
            }
            Map<String, Object> c = (Map<String, Object>) m;
            String id = str(c.get("stockId"));
            String side = str(c.get("side")).toUpperCase();
            String type = c.get("type") == null ? "LIMIT" : str(c.get("type")).toUpperCase();
            String label = "AI 帳戶 " + id + " " + side + "：";
            try {
                if (!STOCK_ID.matcher(id).matches()) {
                    throw new IllegalArgumentException("代號格式不對");
                }
                if (!side.equals("BUY") && !side.equals("SELL")) {
                    throw new IllegalArgumentException("side 只能是 BUY 或 SELL");
                }
                if (!type.equals("LIMIT") && !type.equals("OPEN")) {
                    throw new IllegalArgumentException("type 只能是 LIMIT 或 OPEN");
                }
                if (type.equals("OPEN") && side.equals("BUY")) {
                    throw new IllegalArgumentException("開盤價只能用在賣出，買進要用限價");
                }
                if (!seen.add(id + side)) {
                    throw new IllegalArgumentException("同一檔同方向重複，只收第一筆");
                }
                Long shares = longValue(c.get("shares"));
                if (shares == null || shares < 1) {
                    throw new IllegalArgumentException("股數要是 1 以上的整數");
                }
                Map<String, Object> s = stockOf.apply(id);
                if (s == null || s.get("close") == null) {
                    throw new IllegalArgumentException("基準日沒有收盤價");
                }
                boolean etf = PriceMath.isEtf(id);
                double up = ((Number) s.get("nextLimitUp")).doubleValue();
                double down = ((Number) s.get("nextLimitDown")).doubleValue();
                Double price = c.get("price") instanceof Number n ? n.doubleValue() : null;
                if (type.equals("LIMIT")) {
                    if (price == null) {
                        throw new IllegalArgumentException("限價單要有價格");
                    }
                    ReportService.checkPrice(side.equals("BUY") ? "買價" : "賣價", price, etf, down, up);
                } else {
                    price = null;
                }
                if (side.equals("BUY")) {
                    PositionPlan plan = planOf.get(id);
                    if (plan == null) {
                        throw new IllegalArgumentException("買進要先在 simPlans 有這檔的分批計畫");
                    }
                    if (shares > plan.remainingShares()) {
                        throw new IllegalArgumentException("買 " + shares + " 股超過計畫還沒買的 " + plan.remainingShares() + " 股");
                    }
                    if (!(price > plan.stop())) {
                        throw new IllegalArgumentException("買價要高於計畫停損 " + plan.stop());
                    }
                    if (!Boolean.TRUE.equals(s.get("canSuggestBuy"))) {
                        throw new IllegalArgumentException("資料不齊全，不能買進：" + s.get("missing"));
                    }
                    long amount = SellCost.amount(shares, price);
                    long cost = amount + SellCost.fee(amount, discount, minFee);
                    if (cost > cashLeft) {
                        throw new IllegalArgumentException("買進金額（含手續費）" + cost + " 超過剩下的現金 "
                                + Math.round(cashLeft));
                    }
                    cashLeft -= cost;
                } else {
                    long have = held.getOrDefault(id, 0L);
                    if (shares > have) {
                        throw new IllegalArgumentException("賣出股數超過持股 " + have);
                    }
                }
                String reason = str(c.get("reason")).strip();
                out.add(new Order(id, side, type, price == null ? null : BigDecimal.valueOf(price), shares,
                        reason.length() > 300 ? reason.substring(0, 300) : reason));
            } catch (IllegalArgumentException e) {
                problems.add(label + e.getMessage());
            }
        }
        return out;
    }

    /**
     * 驗證 AI 帳戶的分批計畫：每檔一個，停損與各批價格在跳動單位上，還沒買的批次預留合計不超過現金。
     *
     * @param carried true = 延續上一份報告的計畫（盤前報告沒給 simPlans）：過期的放掉並註明
     */
    @SuppressWarnings("unchecked")
    static List<PositionPlan> validatePlans(List<?> raw, Map<String, Object> sim,
            Function<String, Map<String, Object>> stockOf, LocalDate d, List<String> problems, boolean carried) {
        List<PositionPlan> out = new ArrayList<>();
        Map<String, Object> broker = (Map<String, Object>) sim.get("broker");
        double discount = broker == null ? 0.28 : ((Number) broker.get("feeDiscount")).doubleValue();
        int minFee = broker == null ? 1 : ((Number) broker.get("minFee")).intValue();
        long cash = sim.get("cash") == null ? 0 : ((Number) sim.get("cash")).longValue();
        long reserved = 0;
        Long riskLimit = sim.get("riskPerPlan") instanceof Number r ? r.longValue() : null;
        Map<String, Map<String, Object>> prev = ReportService.byStock(sim.get("plans"));
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Object o : raw.subList(0, Math.min(raw.size(), MAX_ORDERS))) {
            if (!(o instanceof Map<?, ?> m)) {
                problems.add("AI 帳戶：分批計畫裡有不是物件的項目");
                continue;
            }
            Map<String, Object> p = (Map<String, Object>) m;
            String id = str(p.get("stockId"));
            String label = "AI 帳戶 " + id + " 分批計畫" + (carried ? "（延續）" : "") + "：";
            try {
                if (!STOCK_ID.matcher(id).matches()) {
                    throw new IllegalArgumentException("代號格式不對");
                }
                if (!seen.add(id)) {
                    throw new IllegalArgumentException("同一檔只能有一個計畫");
                }
                Double stop = p.get("stopPrice") instanceof Number n ? n.doubleValue() : null;
                boolean etf = PriceMath.isEtf(id);
                if (stop != null) {
                    ReportService.checkTick("停損", stop, etf);
                }
                PositionPlan plan = PositionPlan.parse(id, p, stop, etf, d);
                Map<String, Object> s = stockOf.apply(id);
                double fallback = s != null && s.get("close") instanceof Number c ? c.doubleValue() : 0;
                if (carried) {
                    // 延續上一份的計畫：保留上次重新評估的日子（下一份盤後報告再檢查）
                    LocalDate reviewed = null;
                    try {
                        reviewed = p.get("reviewedAt") == null ? null : LocalDate.parse(p.get("reviewedAt").toString());
                    } catch (RuntimeException e) {
                        reviewed = null;
                    }
                    plan = new PositionPlan(plan.stockId(), plan.totalShares(), plan.stop(), plan.since(),
                            plan.tranches(), reviewed, plan.review());
                } else {
                    plan = plan.reviewedAgainst(prev.get(id), d);
                }
                // 核心補倉（大盤 ETF）的停損是「暫停加碼價」、不賣，不套每計畫 1% 的風險上限
                plan.checkRisk(fallback, PriceMath.isEtf(id) ? null : riskLimit);
                long need = plan.reserved(fallback, discount, minFee);
                if (reserved + need > cash) {
                    throw new IllegalArgumentException("預留合計 " + (reserved + need) + " 超過現金 " + cash);
                }
                reserved += need;
                out.add(plan);
            } catch (IllegalArgumentException e) {
                problems.add(label + e.getMessage());
            }
        }
        return out;
    }

    /** 存下一份報告的掛單：同一個基準日還沒成交的舊單標成「被取代」 */
    @Transactional
    public void storeOrders(long ownerId, Long reportId, LocalDate base, List<Order> orders) {
        long uid = account(ownerId).userId();
        jdbc.update("""
                UPDATE sim_order SET status = 'REPLACED', settled_at = now(), note = '被之後的報告取代'
                WHERE user_id = ? AND base_date = ? AND status = 'OPEN'
                """, uid, Date.valueOf(base));
        for (Order o : orders) {
            jdbc.update("""
                    INSERT INTO sim_order (user_id, report_id, base_date, stock_id, side, order_type, price, shares, reason)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, uid, reportId, Date.valueOf(base), o.stockId(), o.side(), o.type(), o.price(), o.shares(),
                    o.reason());
        }
    }

    // ------------------------------------------------------------------ 結算

    /**
     * 撮合還沒成交的單、除權息入帳、記錄最新一個交易日的總資產。
     *
     * @return 結算紀錄（給執行紀錄看）
     */
    @Transactional
    public List<String> settle(long ownerId) {
        Account a = account(ownerId);
        long uid = a.userId();
        List<String> log = new ArrayList<>();
        LocalDate latest = latestTradingDate();
        if (latest == null) {
            log.add("沒有加權指數資料，無法結算");
            return log;
        }
        Broker broker = myStocks.broker(uid);
        double discount = broker.feeDiscount().doubleValue();
        int filled = 0;
        int expired = 0;
        Map<LocalDate, Optional<LocalDate>> nextDay = new HashMap<>();
        for (Map<String, Object> o : jdbc.queryForList("""
                SELECT id, base_date, stock_id, side, order_type, price, shares FROM sim_order
                WHERE user_id = ? AND status = 'OPEN'
                ORDER BY base_date, CASE side WHEN 'SELL' THEN 0 ELSE 1 END, id
                """, uid)) {
            long id = ((Number) o.get("id")).longValue();
            LocalDate base = ((Date) o.get("base_date")).toLocalDate();
            String stock = (String) o.get("stock_id");
            String side = (String) o.get("side");
            String type = (String) o.get("order_type");
            BigDecimal price = (BigDecimal) o.get("price");
            long shares = ((Number) o.get("shares")).longValue();
            Optional<LocalDate> t = nextDay.computeIfAbsent(base, this::nextTradingDate);
            if (t.isEmpty()) {
                continue;
            }
            LocalDate day = t.get();
            Map<String, Object> bar = jdbc.queryForList(
                    "SELECT open, high, low FROM stock_daily WHERE stock_id = ? AND trade_date = ? AND open > 0",
                    stock, Date.valueOf(day)).stream().findFirst().orElse(null);
            String what = stock + " " + (side.equals("BUY") ? "買" : "賣") + " " + shares + " 股";
            if (bar == null) {
                if (day.isBefore(latest)) {
                    expire(id, day, "當天沒有成交資料");
                    expired++;
                    log.add(what + "：" + day + " 沒有成交資料，未成交");
                }
                continue;
            }
            BigDecimal open = (BigDecimal) bar.get("open");
            BigDecimal fill;
            if (type.equals("OPEN")) {
                fill = open;
            } else if (side.equals("BUY")) {
                BigDecimal low = (BigDecimal) bar.get("low");
                if (low.compareTo(price) > 0) {
                    expire(id, day, "最低價 " + plain(low) + " 沒碰到買價 " + plain(price));
                    expired++;
                    log.add(what + "：最低價 " + plain(low) + " 沒碰到 " + plain(price) + "，未成交");
                    continue;
                }
                fill = open.min(price);
            } else {
                BigDecimal high = (BigDecimal) bar.get("high");
                if (high.compareTo(price) < 0) {
                    expire(id, day, "最高價 " + plain(high) + " 沒碰到賣價 " + plain(price));
                    expired++;
                    log.add(what + "：最高價 " + plain(high) + " 沒碰到 " + plain(price) + "，未成交");
                    continue;
                }
                fill = open.max(price);
            }
            long amount = SellCost.amount(shares, fill.doubleValue());
            long fee = SellCost.fee(amount, discount, broker.minFee());
            long tax = side.equals("SELL") ? SellCost.tax(amount, stock) : 0;
            if (side.equals("BUY") && amount + fee > cash(uid)) {
                expire(id, day, "現金不足");
                expired++;
                log.add(what + "：現金不足，未成交");
                continue;
            }
            if (side.equals("SELL")) {
                long have = myStockRepository.findLot(uid, stock, LotKind.NORMAL).map(l -> l.shares()).orElse(0L);
                if (have < shares) {
                    expire(id, day, "持股不足（" + have + " 股）");
                    expired++;
                    log.add(what + "：持股不足，未成交");
                    continue;
                }
            }
            int claimed = jdbc.update("""
                    UPDATE sim_order SET status = 'FILLED', trade_date = ?, fill_price = ?, amount = ?, fee = ?, tax = ?,
                        settled_at = now()
                    WHERE id = ? AND status = 'OPEN'
                    """, Date.valueOf(day), fill, amount, fee, tax, id);
            if (claimed != 1) {
                continue;
            }
            if (!myStockRepository.exists(uid, stock)) {
                myStockRepository.upsertStock(uid, stock, null);
            }
            myStocks.addTrade(uid, stock, LotKind.NORMAL, Side.valueOf(side), day, shares, amount, (int) fee,
                    (int) tax, TradeStatus.CONFIRMED, null);
            long cashChange = side.equals("BUY") ? -(amount + fee) : amount - fee - tax;
            jdbc.update("""
                    INSERT INTO sim_cash (user_id, trade_date, kind, amount, stock_id, order_id) VALUES (?, ?, ?, ?, ?, ?)
                    """, uid, Date.valueOf(day), side, cashChange, stock, id);
            filled++;
            log.add(what + "：" + day + " 成交 " + plain(fill) + "，金額 " + amount + "、手續費 " + fee
                    + (tax > 0 ? "、證交稅 " + tax : ""));
        }
        log.addAll(dividends(a, latest));
        if (a.mirror()) {
            log.addAll(syncDeposits(a, ownerId));
            if (!latest.isAfter(a.startDate())) {
                // 影子帳戶開戶當天的總資產是起點（開戶時已記），不覆蓋
                log.add("AI 帳戶（影子帳戶）" + a.startDate() + " 開戶，下一個交易日開始結算");
                return log;
            }
            saveOwnerNav(ownerId, latest);
        }
        // 總資產
        long cash = cash(uid);
        long mv = 0;
        for (Map<String, Object> l : jdbc.queryForList(
                "SELECT stock_id, sum(shares) AS shares FROM user_lot WHERE user_id = ? GROUP BY stock_id", uid)) {
            BigDecimal close = close((String) l.get("stock_id"), latest);
            if (close != null) {
                mv += SellCost.amount(((Number) l.get("shares")).longValue(), close.doubleValue());
            }
        }
        Long bench = benchmarkValue(a, latest);
        saveNav(uid, latest, cash, mv, cash + mv, bench);
        log.add("AI 帳戶結算（" + latest + "）：成交 " + filled + " 筆、未成交 " + expired + " 筆；現金 " + cash + "、持股市值 "
                + mv + "、總資產 " + (cash + mv) + (bench == null ? "" : "（0050 對照 " + bench + "）"));
        return log;
    }

    private List<String> dividends(Account a, LocalDate latest) {
        List<String> log = new ArrayList<>();
        long uid = a.userId();
        for (Map<String, Object> r : jdbc.queryForList("""
                SELECT stock_id, ex_date, before_price - after_price AS diff FROM stock_dividend_result
                WHERE ex_date > ? AND ex_date <= ? AND kind IN ('息', '權', '權息')
                  AND before_price > after_price
                  AND stock_id IN (SELECT stock_id FROM user_trade WHERE user_id = ?)
                ORDER BY ex_date
                """, Date.valueOf(a.startDate()), Date.valueOf(latest), uid)) {
            String stock = (String) r.get("stock_id");
            LocalDate ex = ((Date) r.get("ex_date")).toLocalDate();
            Long held = jdbc.queryForObject("""
                    SELECT coalesce(sum(CASE side WHEN 'BUY' THEN shares ELSE -shares END), 0) FROM user_trade
                    WHERE user_id = ? AND stock_id = ? AND trade_date < ? AND status = 'CONFIRMED'
                    """, Long.class, uid, stock, Date.valueOf(ex));
            if (held == null || held <= 0) {
                continue;
            }
            long amount = ((BigDecimal) r.get("diff")).multiply(BigDecimal.valueOf(held))
                    .setScale(0, RoundingMode.FLOOR).longValue();
            int n = jdbc.update("""
                    INSERT INTO sim_cash (user_id, trade_date, kind, amount, stock_id, note) VALUES (?, ?, 'DIVIDEND', ?, ?, ?)
                    ON CONFLICT (user_id, stock_id, trade_date) WHERE kind = 'DIVIDEND' DO NOTHING
                    """, uid, Date.valueOf(ex), amount, stock, "除權息 " + held + " 股");
            if (n == 1) {
                log.add(stock + " 除權息（" + ex + "）入帳 " + amount + " 元（" + held + " 股）");
            }
        }
        return log;
    }

    /**
     * 同樣的起始資金在開戶日全部買 0050（可買零股、不計手續費），含之後的除權息；
     * 影子帳戶之後同步的入金／出金也在那天用 0050 收盤買進／賣出。
     */
    private Long benchmarkValue(Account a, LocalDate d) {
        BigDecimal close = close(a.benchmark(), d);
        if (a.benchmarkStart() == null || a.benchmarkStart().signum() <= 0 || close == null) {
            return null;
        }
        double value = a.startCash() / a.benchmarkStart().doubleValue()
                * (close.doubleValue() + benchmarkDividends(a, a.startDate(), d));
        for (Map<String, Object> dep : jdbc.queryForList("""
                SELECT trade_date, amount FROM sim_cash
                WHERE user_id = ? AND kind = 'DEPOSIT' AND note LIKE 'budget_flow:%' AND trade_date <= ?
                """, a.userId(), Date.valueOf(d))) {
            LocalDate on = ((Date) dep.get("trade_date")).toLocalDate();
            BigDecimal then = close(a.benchmark(), on);
            if (then == null || then.signum() <= 0) {
                continue;
            }
            value += ((Number) dep.get("amount")).doubleValue() / then.doubleValue()
                    * (close.doubleValue() + benchmarkDividends(a, on, d));
        }
        return Math.round(value);
    }

    private double benchmarkDividends(Account a, LocalDate after, LocalDate until) {
        BigDecimal dividends = jdbc.queryForObject("""
                SELECT coalesce(sum(before_price - after_price), 0) FROM stock_dividend_result
                WHERE stock_id = ? AND ex_date > ? AND ex_date <= ? AND kind IN ('息', '權', '權息')
                  AND before_price > after_price
                """, BigDecimal.class, a.benchmark(), Date.valueOf(after), Date.valueOf(until));
        return dividends == null ? 0 : dividends.doubleValue();
    }

    /**
     * 累積報酬率走勢（%，時間加權）：AI 帳戶、0050 對照，影子帳戶再加擁有者自己的帳戶。
     * 每天報酬 = (今天總資產 − 前一天之後到今天的入金) ÷ 前一天總資產，再一天一天乘起來。
     */
    List<Map<String, Object>> curve(Account a, long ownerId) {
        List<Map<String, Object>> nav = jdbc.queryForList("""
                SELECT trade_date, total, benchmark_value FROM sim_nav WHERE user_id = ? ORDER BY trade_date
                """, a.userId());
        List<Map<String, Object>> flows = jdbc.queryForList("""
                SELECT trade_date AS d, amount FROM sim_cash
                WHERE user_id = ? AND kind = 'DEPOSIT' AND note LIKE 'budget_flow:%'
                """, a.userId());
        List<LocalDate> dates = nav.stream().map(r -> ((Date) r.get("trade_date")).toLocalDate()).toList();
        List<Double> ai = twr(dates, nav.stream().map(r -> num(r.get("total"))).toList(), flows);
        List<Double> bench = twr(dates, nav.stream().map(r -> num(r.get("benchmark_value"))).toList(), flows);
        Map<LocalDate, Double> owner = new HashMap<>();
        if (a.mirror()) {
            List<Map<String, Object>> on = jdbc.queryForList(
                    "SELECT trade_date, total FROM owner_nav WHERE user_id = ? AND trade_date >= ? ORDER BY trade_date",
                    ownerId, Date.valueOf(a.startDate()));
            List<LocalDate> od = on.stream().map(r -> ((Date) r.get("trade_date")).toLocalDate()).toList();
            List<Double> ot = twr(od, on.stream().map(r -> num(r.get("total"))).toList(), jdbc.queryForList(
                    "SELECT GREATEST(f.flow_date, a.start_date + 1) AS d, f.amount FROM budget_flow f "
                            + "JOIN sim_account a ON a.user_id = ? WHERE f.user_id = ? AND f.created_at > a.created_at",
                    a.userId(), ownerId));
            for (int i = 0; i < od.size(); i++) {
                owner.put(od.get(i), ot.get(i));
            }
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = 0; i < dates.size(); i++) {
            Map<String, Object> p = new LinkedHashMap<>();
            p.put("date", dates.get(i).toString());
            p.put("ai", ai.get(i));
            p.put("benchmark", bench.get(i));
            if (a.mirror()) {
                p.put("owner", owner.get(dates.get(i)));
            }
            out.add(p);
        }
        return out;
    }

    /**
     * 時間加權累積報酬（%，四捨五入到 0.01）。flows：{d, amount}，記在 (前一天, 今天] 的入金算今天的；
     * 第一天之前（含）的入金是起始資金。沒有值的日子（例如 0050 沒收盤）回 null，之後從下一個有值的日子接著算。
     */
    static List<Double> twr(List<LocalDate> dates, List<Double> values, List<Map<String, Object>> flows) {
        List<Double> out = new ArrayList<>();
        double growth = 1;
        Double prev = null;
        LocalDate prevDate = null;
        for (int i = 0; i < dates.size(); i++) {
            Double v = values.get(i);
            LocalDate d = dates.get(i);
            if (v == null) {
                out.add(null);
                continue;
            }
            if (prev != null && prev > 0) {
                double flow = 0;
                for (Map<String, Object> f : flows) {
                    LocalDate fd = f.get("d") instanceof Date sd ? sd.toLocalDate() : (LocalDate) f.get("d");
                    if (fd.isAfter(prevDate) && !fd.isAfter(d)) {
                        flow += ((Number) f.get("amount")).doubleValue();
                    }
                }
                growth *= (v - flow) / prev;
            }
            prev = v;
            prevDate = d;
            out.add(Math.round((growth - 1) * 10000) / 100.0);
        }
        return out;
    }

    private static Double num(Object o) {
        return o instanceof Number n ? n.doubleValue() : null;
    }

    private void saveNav(long uid, LocalDate d, long cash, long mv, long total, Long bench) {
        jdbc.update("""
                INSERT INTO sim_nav (user_id, trade_date, cash, market_value, total, benchmark_value)
                VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT (user_id, trade_date) DO UPDATE SET cash = EXCLUDED.cash, market_value = EXCLUDED.market_value,
                    total = EXCLUDED.total, benchmark_value = EXCLUDED.benchmark_value
                """, uid, Date.valueOf(d), cash, mv, total, bench);
    }

    private void expire(long id, LocalDate day, String note) {
        jdbc.update("""
                UPDATE sim_order SET status = 'EXPIRED', trade_date = ?, note = ?, settled_at = now()
                WHERE id = ? AND status = 'OPEN'
                """, Date.valueOf(day), note, id);
    }

    long cash(long uid) {
        Long c = jdbc.queryForObject("SELECT coalesce(sum(amount), 0) FROM sim_cash WHERE user_id = ?", Long.class,
                uid);
        return c == null ? 0 : c;
    }

    private LocalDate latestTradingDate() {
        Date d = jdbc.queryForObject("SELECT max(trade_date) FROM index_daily WHERE index_id = 'TAIEX'", Date.class);
        return d == null ? null : d.toLocalDate();
    }

    private Optional<LocalDate> nextTradingDate(LocalDate base) {
        Date d = jdbc.queryForObject("SELECT min(trade_date) FROM index_daily WHERE index_id = 'TAIEX' AND trade_date > ?",
                Date.class, Date.valueOf(base));
        return Optional.ofNullable(d).map(Date::toLocalDate);
    }

    /** d 當天（沒有就往前找）的收盤價 */
    private BigDecimal close(String stockId, LocalDate d) {
        return jdbc.queryForList("""
                SELECT close FROM stock_daily WHERE stock_id = ? AND trade_date <= ? AND close > 0
                ORDER BY trade_date DESC LIMIT 1
                """, BigDecimal.class, stockId, Date.valueOf(d)).stream().findFirst().orElse(null);
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }

    private static String str(Object o) {
        return o == null ? "" : o.toString();
    }

    private static Long longValue(Object o) {
        if (!(o instanceof Number n)) {
            return null;
        }
        double v = n.doubleValue();
        if (v != Math.rint(v)) {
            throw new IllegalArgumentException("股數必須是整數");
        }
        return (long) v;
    }
}
