package com.autotrade.mystock;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import com.autotrade.mystock.MyStockModels.Broker;
import com.autotrade.mystock.MyStockModels.DcaPlan;
import com.autotrade.mystock.MyStockModels.Dividend;
import com.autotrade.mystock.MyStockModels.Lot;
import com.autotrade.mystock.MyStockModels.LotKind;
import com.autotrade.mystock.MyStockModels.Side;
import com.autotrade.mystock.MyStockModels.Trade;
import com.autotrade.mystock.MyStockModels.TradeStatus;
import com.autotrade.mystock.MyStockModels.UserStock;

/** 自選股、持股、交易、定期定額、券商設定：每個查詢都帶 user_id，只會讀寫本人的資料 */
@Repository
public class MyStockRepository {

    private static final String TRADE_COLUMNS = "id, stock_id, kind, side, trade_date, shares, amount, fee, tax, "
            + "status, plan_period, realized, created_at";
    private static final RowMapper<Trade> TRADE = (rs, i) -> new Trade(rs.getLong(1), rs.getString(2),
            LotKind.valueOf(rs.getString(3)), Side.valueOf(rs.getString(4)), rs.getDate(5).toLocalDate(),
            rs.getLong(6), rs.getLong(7), rs.getInt(8), rs.getInt(9), TradeStatus.valueOf(rs.getString(10)),
            rs.getString(11), rs.getBigDecimal(12), instant(rs.getTimestamp(13)));

    private final JdbcTemplate jdbc;

    public MyStockRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ---------------------------------------------------------------- 自選股

    /** 依加入順序，附上持股與定期定額規則 */
    public List<UserStock> findAll(long userId) {
        Map<String, List<Lot>> lots = new HashMap<>();
        jdbc.query("SELECT stock_id, kind, shares, cost FROM user_lot WHERE user_id = ? ORDER BY kind", rs -> {
            lots.computeIfAbsent(rs.getString(1), k -> new ArrayList<>())
                    .add(new Lot(LotKind.valueOf(rs.getString(2)), rs.getLong(3), rs.getBigDecimal(4)));
        }, userId);
        Map<String, DcaPlan> plans = new HashMap<>();
        jdbc.query("SELECT stock_id, amount, day_of_month FROM user_dca_plan WHERE user_id = ?", rs -> {
            plans.put(rs.getString(1), new DcaPlan(rs.getInt(2), rs.getInt(3)));
        }, userId);
        return jdbc.query(
                "SELECT stock_id, note, created_at FROM user_stock WHERE user_id = ? AND archived_at IS NULL "
                        + "ORDER BY created_at, stock_id",
                (rs, i) -> {
                    String id = rs.getString(1);
                    return new UserStock(id, rs.getString(2), instant(rs.getTimestamp(3)),
                            lots.getOrDefault(id, List.of()), plans.get(id));
                }, userId);
    }

    public Optional<UserStock> find(long userId, String stockId) {
        return findAll(userId).stream().filter(s -> s.stockId().equals(stockId)).findFirst();
    }

    public boolean exists(long userId, String stockId) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM user_stock WHERE user_id = ? AND stock_id = ? "
                + "AND archived_at IS NULL",
                Integer.class, userId, stockId);
        return n != null && n > 0;
    }

    public int count(long userId) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM user_stock WHERE user_id = ? AND archived_at IS NULL",
                Integer.class, userId);
        return n == null ? 0 : n;
    }

    public void upsertStock(long userId, String stockId, String note) {
        jdbc.update("""
                INSERT INTO user_stock (user_id, stock_id, note) VALUES (?, ?, ?)
                ON CONFLICT (user_id, stock_id) DO UPDATE SET note = EXCLUDED.note, updated_at = now(),
                    created_at = CASE WHEN user_stock.archived_at IS NULL THEN user_stock.created_at ELSE now() END,
                    archived_at = NULL
                """, userId, stockId, note);
    }

    /** 已經賣完、而且有交易或股利紀錄：移出時封存就好 */
    public boolean archivable(long userId, String stockId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT NOT EXISTS (SELECT 1 FROM user_lot WHERE user_id = ? AND stock_id = ?)
                   AND (EXISTS (SELECT 1 FROM user_trade WHERE user_id = ? AND stock_id = ? AND status = 'CONFIRMED')
                     OR EXISTS (SELECT 1 FROM user_dividend WHERE user_id = ? AND stock_id = ?
                                AND status = 'CONFIRMED'))
                """, Boolean.class, userId, stockId, userId, stockId, userId, stockId));
    }

    /** 封存：留下已確認的交易與股利；定期定額規則與還沒確認的預填刪掉 */
    public void archiveStock(long userId, String stockId) {
        deletePlan(userId, stockId);
        jdbc.update("DELETE FROM user_trade WHERE user_id = ? AND stock_id = ? AND status = 'PENDING'", userId, stockId);
        jdbc.update("DELETE FROM user_dividend WHERE user_id = ? AND stock_id = ? AND status = 'PENDING'", userId,
                stockId);
        jdbc.update("UPDATE user_stock SET archived_at = now(), updated_at = now() WHERE user_id = ? AND stock_id = ?",
                userId, stockId);
    }

    /** 移出自選股（持股、交易紀錄、定期定額規則一併刪除） */
    public boolean deleteStock(long userId, String stockId) {
        return jdbc.update("DELETE FROM user_stock WHERE user_id = ? AND stock_id = ?", userId, stockId) == 1;
    }

    // ---------------------------------------------------------------- 持股

    public Optional<Lot> findLot(long userId, String stockId, LotKind kind) {
        return jdbc.query("SELECT kind, shares, cost FROM user_lot WHERE user_id = ? AND stock_id = ? AND kind = ?",
                (rs, i) -> new Lot(LotKind.valueOf(rs.getString(1)), rs.getLong(2), rs.getBigDecimal(3)), userId,
                stockId, kind.name()).stream().findFirst();
    }

    public void saveLot(long userId, String stockId, LotKind kind, long shares, BigDecimal cost) {
        jdbc.update("""
                INSERT INTO user_lot (user_id, stock_id, kind, shares, cost) VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (user_id, stock_id, kind) DO UPDATE
                SET shares = EXCLUDED.shares, cost = EXCLUDED.cost, updated_at = now()
                """, userId, stockId, kind.name(), shares, cost);
    }

    public boolean deleteLot(long userId, String stockId, LotKind kind) {
        return jdbc.update("DELETE FROM user_lot WHERE user_id = ? AND stock_id = ? AND kind = ?", userId, stockId,
                kind.name()) == 1;
    }

    /** 一筆交易或股票股利計入持股前後的樣子；沒有持股 = 0 股、成本 0 */
    public record LotChange(LotKind kind, long beforeShares, BigDecimal beforeCost, long afterShares,
            BigDecimal afterCost) {
    }

    public void saveLotChange(String table, long id, LotChange c) {
        jdbc.update("UPDATE " + lotTable(table) + " SET lot_change_kind = ?, before_shares = ?, before_cost = ?, "
                + "after_shares = ?, after_cost = ? WHERE id = ?", c.kind().name(), c.beforeShares(), c.beforeCost(),
                c.afterShares(), c.afterCost(), id);
    }

    /** 2026-12-25 以前的紀錄沒有記，回傳空的 */
    public Optional<LotChange> lotChange(String table, long id) {
        return jdbc.query("SELECT lot_change_kind, before_shares, before_cost, after_shares, after_cost FROM "
                + lotTable(table) + " WHERE id = ? AND lot_change_kind IS NOT NULL",
                (rs, i) -> new LotChange(LotKind.valueOf(rs.getString(1)), rs.getLong(2), rs.getBigDecimal(3),
                        rs.getLong(4), rs.getBigDecimal(5)), id).stream().findFirst();
    }

    private static String lotTable(String table) {
        if (!List.of("user_trade", "user_dividend").contains(table)) {
            throw new IllegalArgumentException(table);
        }
        return table;
    }

    // ---------------------------------------------------------------- 交易

    public List<Trade> trades(long userId, String stockId, int limit) {
        String where = stockId == null ? "" : " AND stock_id = ?";
        Object[] args = stockId == null ? new Object[] { userId, limit } : new Object[] { userId, stockId, limit };
        return jdbc.query("SELECT " + TRADE_COLUMNS + " FROM user_trade WHERE user_id = ?" + where
                + " ORDER BY CASE status WHEN 'PENDING' THEN 0 ELSE 1 END, trade_date DESC, id DESC LIMIT ?", TRADE,
                args);
    }

    public Optional<Trade> trade(long userId, long id) {
        return jdbc.query("SELECT " + TRADE_COLUMNS + " FROM user_trade WHERE user_id = ? AND id = ?", TRADE, userId,
                id).stream().findFirst();
    }

    /** 新增交易；定期定額同一個月已經預填過就不再新增，回傳 null */
    public Long insertTrade(long userId, String stockId, LotKind kind, Side side, LocalDate date, long shares,
            long amount, int fee, int tax, TradeStatus status, String planPeriod, BigDecimal realized) {
        List<Long> ids = jdbc.queryForList("""
                INSERT INTO user_trade (user_id, stock_id, kind, side, trade_date, shares, amount, fee, tax, status,
                    plan_period, realized)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (user_id, stock_id, plan_period) DO NOTHING RETURNING id
                """, Long.class, userId, stockId, kind.name(), side.name(), Date.valueOf(date), shares, amount, fee,
                tax, status.name(), planPeriod, realized);
        return ids.isEmpty() ? null : ids.get(0);
    }

    public void confirmTrade(long userId, long id, LocalDate date, long shares, long amount, int fee, int tax,
            BigDecimal realized) {
        jdbc.update("""
                UPDATE user_trade SET status = 'CONFIRMED', trade_date = ?, shares = ?, amount = ?, fee = ?, tax = ?,
                    realized = ?
                WHERE user_id = ? AND id = ?
                """, Date.valueOf(date), shares, amount, fee, tax, realized, userId, id);
    }

    public boolean deleteTrade(long userId, long id) {
        return jdbc.update("DELETE FROM user_trade WHERE user_id = ? AND id = ?", userId, id) == 1;
    }

    // ---------------------------------------------------------------- 定期定額

    public void savePlan(long userId, String stockId, int amount, int day) {
        jdbc.update("""
                INSERT INTO user_dca_plan (user_id, stock_id, amount, day_of_month) VALUES (?, ?, ?, ?)
                ON CONFLICT (user_id, stock_id) DO UPDATE SET amount = EXCLUDED.amount,
                    day_of_month = EXCLUDED.day_of_month
                """, userId, stockId, amount, day);
    }

    public boolean deletePlan(long userId, String stockId) {
        return jdbc.update("DELETE FROM user_dca_plan WHERE user_id = ? AND stock_id = ?", userId, stockId) == 1;
    }

    // ---------------------------------------------------------------- 券商設定

    public Optional<Broker> broker(long userId) {
        return jdbc.query("SELECT broker, fee_discount, min_fee FROM user_broker WHERE user_id = ?",
                (rs, i) -> new Broker(rs.getString(1), rs.getBigDecimal(2), rs.getInt(3)), userId).stream()
                .findFirst();
    }

    public void saveBroker(long userId, String broker, BigDecimal discount, int minFee) {
        jdbc.update("""
                INSERT INTO user_broker (user_id, broker, fee_discount, min_fee) VALUES (?, ?, ?, ?)
                ON CONFLICT (user_id) DO UPDATE SET broker = EXCLUDED.broker, fee_discount = EXCLUDED.fee_discount,
                    min_fee = EXCLUDED.min_fee, updated_at = now()
                """, userId, broker, discount, minFee);
    }

    // ---------------------------------------------------------------- 預算

    public Long budget(long userId) {
        List<Long> v = jdbc.queryForList("SELECT amount FROM user_budget WHERE user_id = ?", Long.class, userId);
        return v.isEmpty() ? null : v.get(0);
    }

    /**
     * 一般持股的已實現損益（賣出，已扣手續費、證交稅）＋已入帳的現金股利，四捨五入到元。
     * 定期定額另外一個口袋，不算。stockId 為 null 時算全部。
     */
    public long realizedCash(long userId, String stockId) {
        Long v = jdbc.queryForObject("""
                SELECT round(
                    coalesce((SELECT sum(realized) FROM user_trade
                              WHERE user_id = ? AND (?::text IS NULL OR stock_id = ?)
                                AND kind = 'NORMAL' AND side = 'SELL' AND status = 'CONFIRMED'), 0)
                  + coalesce((SELECT sum(cash_amount) FROM user_dividend
                              WHERE user_id = ? AND (?::text IS NULL OR stock_id = ?)
                                AND lot_kind = 'NORMAL' AND status = 'CONFIRMED'), 0))::bigint
                """, Long.class, userId, stockId, stockId, userId, stockId, stockId);
        return v == null ? 0 : v;
    }

    /** 使用者自己改預算：記一筆入金（正）或出金（負） */
    public void insertBudgetFlow(long userId, java.time.LocalDate date, long amount) {
        jdbc.update("INSERT INTO budget_flow (user_id, flow_date, amount) VALUES (?, ?, ?)", userId,
                java.sql.Date.valueOf(date), amount);
    }

    public void saveBudget(long userId, long amount) {
        jdbc.update("""
                INSERT INTO user_budget (user_id, amount) VALUES (?, ?)
                ON CONFLICT (user_id) DO UPDATE SET amount = EXCLUDED.amount, updated_at = now()
                """, userId, amount);
    }

    // ---------------------------------------------------------------- 帳號合併

    /**
     * 合併帳號：來源帳號的自選股（連同持股、交易、定期定額，靠 ON UPDATE CASCADE）搬到目標帳號；
     * 目標已經有的同一檔保留目標的。券商設定目標沒有才搬。
     */
    // ------------------------------------------------------------ 除權息

    private static final String DIVIDEND_COLUMNS = """
            id, stock_id, ex_date, pay_date, shares_held, cash_per_share, stock_per_share, cash_amount, stock_shares,
            lot_kind, status, created_at""";

    private static Dividend dividend(java.sql.ResultSet rs) throws java.sql.SQLException {
        java.sql.Date pay = rs.getDate("pay_date");
        return new Dividend(rs.getLong("id"), rs.getString("stock_id"), rs.getDate("ex_date").toLocalDate(),
                pay == null ? null : pay.toLocalDate(), rs.getLong("shares_held"), rs.getBigDecimal("cash_per_share"),
                rs.getBigDecimal("stock_per_share"), rs.getLong("cash_amount"), rs.getLong("stock_shares"),
                LotKind.valueOf(rs.getString("lot_kind")), TradeStatus.valueOf(rs.getString("status")),
                rs.getTimestamp("created_at").toInstant());
    }

    public List<Dividend> dividends(long userId) {
        return jdbc.query("SELECT " + DIVIDEND_COLUMNS
                + " FROM user_dividend WHERE user_id = ? ORDER BY ex_date DESC, stock_id",
                (rs, i) -> dividend(rs), userId);
    }

    public Optional<Dividend> dividend(long userId, long id) {
        return jdbc.query("SELECT " + DIVIDEND_COLUMNS + " FROM user_dividend WHERE user_id = ? AND id = ?",
                (rs, i) -> dividend(rs), userId, id).stream().findFirst();
    }

    /** 新增（同一檔同一個除權息日只會有一筆；已存在回 null） */
    public Long insertDividend(long userId, String stockId, LocalDate exDate, LocalDate payDate, long sharesHeld,
            BigDecimal cashPerShare, BigDecimal stockPerShare, long cashAmount, long stockShares, LotKind lotKind,
            TradeStatus status) {
        List<Long> ids = jdbc.queryForList("""
                INSERT INTO user_dividend (user_id, stock_id, ex_date, pay_date, shares_held, cash_per_share,
                    stock_per_share, cash_amount, stock_shares, lot_kind, status, confirmed_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, CASE WHEN ? = 'CONFIRMED' THEN now() END)
                ON CONFLICT DO NOTHING RETURNING id
                """, Long.class, userId, stockId, java.sql.Date.valueOf(exDate),
                payDate == null ? null : java.sql.Date.valueOf(payDate), sharesHeld, cashPerShare, stockPerShare,
                cashAmount, stockShares, lotKind.name(), status.name(), status.name());
        return ids.isEmpty() ? null : ids.get(0);
    }

    public void confirmDividend(long userId, long id, LocalDate payDate, long cashAmount, long stockShares) {
        jdbc.update("""
                UPDATE user_dividend SET pay_date = ?, cash_amount = ?, stock_shares = ?, status = 'CONFIRMED',
                    confirmed_at = now()
                WHERE user_id = ? AND id = ?
                """, payDate == null ? null : java.sql.Date.valueOf(payDate), cashAmount, stockShares, userId, id);
    }

    public boolean deleteDividend(long userId, long id) {
        return jdbc.update("DELETE FROM user_dividend WHERE user_id = ? AND id = ?", userId, id) == 1;
    }

    /** 某人在某張表的筆數（只接受固定的表名） */
    public int countRows(String table, long userId) {
        if (!List.of("user_trade", "user_dividend").contains(table)) {
            throw new IllegalArgumentException(table);
        }
        Integer n = jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE user_id = ?", Integer.class, userId);
        return n == null ? 0 : n;
    }

    public void moveAll(long fromUserId, long toUserId) {
        jdbc.update("""
                UPDATE user_stock SET user_id = ? WHERE user_id = ?
                AND stock_id NOT IN (SELECT stock_id FROM user_stock WHERE user_id = ?)
                """, toUserId, fromUserId, toUserId);
        jdbc.update("DELETE FROM user_stock WHERE user_id = ?", fromUserId);
        jdbc.update("""
                UPDATE user_broker SET user_id = ? WHERE user_id = ?
                AND NOT EXISTS (SELECT 1 FROM user_broker WHERE user_id = ?)
                """, toUserId, fromUserId, toUserId);
        jdbc.update("""
                UPDATE user_budget SET user_id = ? WHERE user_id = ?
                AND NOT EXISTS (SELECT 1 FROM user_budget WHERE user_id = ?)
                """, toUserId, fromUserId, toUserId);
    }

    private static Instant instant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}
