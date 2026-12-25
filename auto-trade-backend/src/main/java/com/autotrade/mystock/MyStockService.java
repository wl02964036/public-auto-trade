package com.autotrade.mystock;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.regex.Pattern;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.autotrade.collect.MarketDataRepository;
import com.autotrade.mystock.MyStockModels.Broker;
import com.autotrade.mystock.MyStockModels.Dividend;
import com.autotrade.mystock.MyStockModels.Lot;
import com.autotrade.mystock.MyStockModels.LotKind;
import com.autotrade.mystock.MyStockModels.Side;
import com.autotrade.mystock.MyStockModels.Trade;
import com.autotrade.mystock.MyStockModels.TradeStatus;
import com.autotrade.mystock.MyStockModels.UserStock;

/**
 * 自選股與持股的規則（只處理本人的資料，userId 一律來自登入憑證）。
 * <p>
 * 成本用「買進實付總金額」（成交金額＋手續費），跟券商 App 的「成本」一致；
 * 賣出用平均成本法：扣掉的成本 = 這筆的總成本 × 賣出股數 ÷ 持有股數。
 */
@Service
public class MyStockService {

    /** 每人最多幾檔（價格由瀏覽器逐檔查 FinMind，太多會吃光會員自己的額度） */
    public static final int MAX_STOCKS = 50;
    /** 每人最多幾筆交易／股利紀錄（免費資料庫空間有限，也防止被灌資料） */
    public static final int MAX_TRADES = 5000;
    public static final int MAX_DIVIDENDS = 2000;
    private static final Pattern STOCK_ID = Pattern.compile("[0-9A-Z]{4,6}");
    private static final Pattern PERIOD = Pattern.compile("\\d{4}-(0[1-9]|1[0-2])");
    /** 預設券商：國泰（一般台股電子交易手續費 2.8 折、最低手續費 1 元） */
    public static final Broker DEFAULT_BROKER = new Broker("CATHAY", new BigDecimal("0.28"), 1);

    private final MyStockRepository repository;
    private final MarketDataRepository marketData;

    public MyStockService(MyStockRepository repository, MarketDataRepository marketData) {
        this.repository = repository;
        this.marketData = marketData;
    }

    public static String normalize(String stockId) {
        String id = stockId == null ? "" : stockId.trim().toUpperCase();
        if (!STOCK_ID.matcher(id).matches()) {
            throw bad("股票代號格式不正確");
        }
        return id;
    }

    // ---------------------------------------------------------------- 自選股

    public List<UserStock> list(long userId) {
        return repository.findAll(userId);
    }

    @Transactional
    public UserStock saveStock(long userId, String stockId, String note) {
        String id = normalize(stockId);
        if (!repository.exists(userId, id)) {
            if (repository.count(userId) >= MAX_STOCKS) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "自選股最多 " + MAX_STOCKS + " 檔");
            }
            // 股票清單建好之後才檢查代號（只回答有沒有，不回傳清單內容）
            if (marketData.stockInfoCount() >= 1000 && !marketData.stockExists(id)) {
                throw bad("查無此代號");
            }
        }
        repository.upsertStock(userId, id, note);
        return repository.find(userId, id).orElseThrow();
    }

    /**
     * 已經賣完的只封存：自選股看不到，交易與股利紀錄留著，已實現損益照算，預算不用動。
     * 還有持股（或完全沒有紀錄）的才真的刪掉；有紀錄的先把已實現損益與現金股利併進預算，
     * 可投入（預算 + 已實現損益 − 一般持股成本）才不會因為移除而變動。
     */
    @Transactional
    public void removeStock(long userId, String stockId) {
        String id = requireStock(userId, stockId);
        if (repository.archivable(userId, id)) {
            repository.archiveStock(userId, id);
            return;
        }
        long carried = repository.realizedCash(userId, id);
        Long budget = repository.budget(userId);
        if (!repository.deleteStock(userId, id)) {
            throw notFound("不在自選股中");
        }
        if (budget != null && carried != 0) {
            repository.saveBudget(userId, Math.max(0, budget + carried));
        }
    }

    // ---------------------------------------------------------------- 持股（直接照券商 App 填）

    @Transactional
    public UserStock saveLot(long userId, String stockId, LotKind kind, long shares, BigDecimal cost) {
        String id = requireStock(userId, stockId);
        repository.saveLot(userId, id, kind, shares, cost.setScale(2, RoundingMode.HALF_UP));
        return repository.find(userId, id).orElseThrow();
    }

    @Transactional
    public UserStock removeLot(long userId, String stockId, LotKind kind) {
        String id = requireStock(userId, stockId);
        repository.deleteLot(userId, id, kind);
        return repository.find(userId, id).orElseThrow();
    }

    // ---------------------------------------------------------------- 交易（照對帳單填）

    public List<Trade> trades(long userId, String stockId, int limit) {
        return repository.trades(userId, stockId == null ? null : normalize(stockId), Math.min(Math.max(limit, 1), 200));
    }

    /**
     * 新增交易：已確認的立刻計入持股；PENDING（定期定額預填）先不計入，同一檔同一個月只會有一筆。
     * @return 新增的交易；定期定額該月已經預填過回傳 null
     */
    @Transactional
    public Trade addTrade(long userId, String stockId, LotKind kind, Side side, LocalDate date, long shares,
            long amount, int fee, int tax, TradeStatus status, String planPeriod) {
        String id = requireStock(userId, stockId);
        if (repository.countRows("user_trade", userId) >= MAX_TRADES) {
            throw bad("交易紀錄最多 " + MAX_TRADES + " 筆，請先刪除舊的紀錄");
        }
        if (planPeriod != null && !PERIOD.matcher(planPeriod).matches()) {
            throw bad("月份格式不正確");
        }
        if (status == TradeStatus.PENDING && (side != Side.BUY || kind != LotKind.DCA || planPeriod == null)) {
            throw bad("只有定期定額的買進可以預填");
        }
        Lot before = repository.findLot(userId, id, kind).orElse(null);
        BigDecimal realized = status == TradeStatus.CONFIRMED
                ? apply(userId, id, kind, side, shares, amount, fee, tax)
                : null;
        Long tradeId = repository.insertTrade(userId, id, kind, side, date, shares, amount, fee, tax, status,
                planPeriod, realized);
        if (tradeId == null) {
            if (status == TradeStatus.CONFIRMED) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "這個月已經有定期定額紀錄");
            }
            return null;
        }
        if (status == TradeStatus.CONFIRMED) {
            recordChange("user_trade", tradeId, userId, id, kind, before);
        }
        return repository.trade(userId, tradeId).orElseThrow();
    }

    /** 確認預填的定期定額（可以改成對帳單上的實際數字），確認後計入持股 */
    @Transactional
    public Trade confirm(long userId, long tradeId, LocalDate date, long shares, long amount, int fee) {
        Trade t = repository.trade(userId, tradeId).orElseThrow(() -> notFound("找不到這筆交易"));
        if (t.status() != TradeStatus.PENDING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "這筆已經確認過了");
        }
        Lot before = repository.findLot(userId, t.stockId(), t.kind()).orElse(null);
        BigDecimal realized = apply(userId, t.stockId(), t.kind(), t.side(), shares, amount, fee, 0);
        repository.confirmTrade(userId, tradeId, date, shares, amount, fee, 0, realized);
        recordChange("user_trade", tradeId, userId, t.stockId(), t.kind(), before);
        return repository.trade(userId, tradeId).orElseThrow();
    }

    /**
     * 刪除交易紀錄。預填的直接刪；已確認的把持股還原到這筆之前。
     * 這筆之後持股又變過（別的交易、調整持股）就不能還原，回 409，請使用者從最新的一筆開始刪。
     * @param keepLot 只刪紀錄、不動持股（舊紀錄沒有還原資料，或持股已經自己改對時用）
     */
    @Transactional
    public void deleteTrade(long userId, long tradeId, boolean keepLot) {
        Trade t = repository.trade(userId, tradeId).orElseThrow(() -> notFound("找不到這筆交易"));
        if (t.status() == TradeStatus.CONFIRMED && !keepLot) {
            restoreLot("user_trade", tradeId, userId, t.stockId());
        }
        repository.deleteTrade(userId, tradeId);
    }

    private void recordChange(String table, long id, long userId, String stockId, LotKind kind, Lot before) {
        Lot after = repository.findLot(userId, stockId, kind).orElse(null);
        repository.saveLotChange(table, id, new MyStockRepository.LotChange(kind, shares(before), cost(before),
                shares(after), cost(after)));
    }

    private void restoreLot(String table, long id, long userId, String stockId) {
        if (!repository.exists(userId, stockId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "這檔已經移出自選股，請先加回來再刪除紀錄");
        }
        MyStockRepository.LotChange c = repository.lotChange(table, id).orElseThrow(() -> new ResponseStatusException(
                HttpStatus.CONFLICT, "這是舊紀錄，沒有記下當時的持股，不能自動還原"));
        Lot now = repository.findLot(userId, stockId, c.kind()).orElse(null);
        if (shares(now) != c.afterShares() || cost(now).compareTo(c.afterCost()) != 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "這筆之後持股又變動過，不能自動還原。請從最新的一筆開始刪");
        }
        if (c.beforeShares() == 0) {
            repository.deleteLot(userId, stockId, c.kind());
        } else {
            repository.saveLot(userId, stockId, c.kind(), c.beforeShares(), c.beforeCost());
        }
    }

    private static long shares(Lot lot) {
        return lot == null ? 0 : lot.shares();
    }

    private static BigDecimal cost(Lot lot) {
        return lot == null ? BigDecimal.ZERO : lot.cost();
    }

    // ------------------------------------------------------------ 除權息

    public List<Dividend> dividends(long userId) {
        return repository.dividends(userId);
    }

    /**
     * 新增除權息紀錄。PENDING = 前端依股利政策預填的估算（同一檔同一個除權息日只會有一筆，重複回傳 null）；
     * CONFIRMED = 直接記實際入帳，股票股利立刻加進持股。
     */
    @Transactional
    public Dividend addDividend(long userId, String stockId, LocalDate exDate, LocalDate payDate, long sharesHeld,
            BigDecimal cashPerShare, BigDecimal stockPerShare, long cashAmount, long stockShares, LotKind lotKind,
            TradeStatus status) {
        String id = requireStock(userId, stockId);
        if (repository.countRows("user_dividend", userId) >= MAX_DIVIDENDS) {
            throw bad("股利紀錄最多 " + MAX_DIVIDENDS + " 筆，請先刪除舊的紀錄");
        }
        if (cashPerShare.signum() == 0 && stockPerShare.signum() == 0) {
            throw bad("現金股利與股票股利至少要有一項");
        }
        Long newId = repository.insertDividend(userId, id, exDate, payDate, sharesHeld, cashPerShare, stockPerShare,
                cashAmount, stockShares, lotKind, status);
        if (newId == null) {
            if (status == TradeStatus.CONFIRMED) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "這個除權息日已經有紀錄");
            }
            return null;
        }
        if (status == TradeStatus.CONFIRMED) {
            addStockDividend(newId, userId, id, lotKind, stockShares);
        }
        return repository.dividend(userId, newId).orElseThrow();
    }

    /** 確認入帳（填存摺上的實際金額與配到的股數）；股票股利加進持股，成本不變 */
    @Transactional
    public Dividend confirmDividend(long userId, long dividendId, LocalDate payDate, long cashAmount,
            long stockShares) {
        Dividend d = repository.dividend(userId, dividendId).orElseThrow(() -> notFound("找不到這筆除權息"));
        if (d.status() != TradeStatus.PENDING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "這筆已經確認過了");
        }
        repository.confirmDividend(userId, dividendId, payDate, cashAmount, stockShares);
        addStockDividend(dividendId, userId, d.stockId(), d.lotKind(), stockShares);
        return repository.dividend(userId, dividendId).orElseThrow();
    }

    /** 刪除股利紀錄；已確認而且有配股的，持股一起還原（規則同交易紀錄） */
    @Transactional
    public void deleteDividend(long userId, long dividendId, boolean keepLot) {
        Dividend d = repository.dividend(userId, dividendId).orElseThrow(() -> notFound("找不到這筆除權息"));
        if (d.status() == TradeStatus.CONFIRMED && d.stockShares() > 0 && !keepLot) {
            restoreLot("user_dividend", dividendId, userId, d.stockId());
        }
        repository.deleteDividend(userId, dividendId);
    }

    private void addStockDividend(long dividendId, long userId, String stockId, LotKind kind, long shares) {
        if (shares <= 0) {
            return;
        }
        Lot lot = repository.findLot(userId, stockId, kind).orElse(null);
        if (lot == null && kind == LotKind.DCA) {
            kind = LotKind.NORMAL;
            lot = repository.findLot(userId, stockId, kind).orElse(null);
        }
        repository.saveLot(userId, stockId, kind, (lot == null ? 0 : lot.shares()) + shares,
                lot == null ? BigDecimal.ZERO : lot.cost());
        recordChange("user_dividend", dividendId, userId, stockId, kind, lot);
    }

    /** 把一筆已成交的交易計入持股；賣出回傳已實現損益 */
    private BigDecimal apply(long userId, String stockId, LotKind kind, Side side, long shares, long amount,
            int fee, int tax) {
        Lot lot = repository.findLot(userId, stockId, kind).orElse(null);
        if (side == Side.BUY) {
            long total = (lot == null ? 0 : lot.shares()) + shares;
            BigDecimal cost = (lot == null ? BigDecimal.ZERO : lot.cost()).add(BigDecimal.valueOf(amount + fee));
            repository.saveLot(userId, stockId, kind, total, cost);
            return null;
        }
        if (lot == null || lot.shares() < shares) {
            throw bad("賣出股數超過持有股數");
        }
        BigDecimal removed = lot.shares() == shares ? lot.cost()
                : lot.cost().multiply(BigDecimal.valueOf(shares))
                        .divide(BigDecimal.valueOf(lot.shares()), 2, RoundingMode.HALF_UP);
        if (lot.shares() == shares) {
            repository.deleteLot(userId, stockId, kind);
        } else {
            repository.saveLot(userId, stockId, kind, lot.shares() - shares, lot.cost().subtract(removed));
        }
        return BigDecimal.valueOf(amount - fee - tax).subtract(removed);
    }

    // ---------------------------------------------------------------- 定期定額

    @Transactional
    public UserStock savePlan(long userId, String stockId, int amount, int day) {
        String id = requireStock(userId, stockId);
        repository.savePlan(userId, id, amount, day);
        return repository.find(userId, id).orElseThrow();
    }

    @Transactional
    public UserStock removePlan(long userId, String stockId) {
        String id = requireStock(userId, stockId);
        repository.deletePlan(userId, id);
        return repository.find(userId, id).orElseThrow();
    }

    // ---------------------------------------------------------------- 券商設定

    public Broker broker(long userId) {
        return repository.broker(userId).orElse(DEFAULT_BROKER);
    }

    public Broker saveBroker(long userId, String broker, BigDecimal discount, int minFee) {
        repository.saveBroker(userId, broker, discount, minFee);
        return broker(userId);
    }

    // ---------------------------------------------------------------- 預算

    /** 沒設定回 null */
    public Long budget(long userId) {
        return repository.budget(userId);
    }

    /** 一般持股的已實現損益＋已入帳現金股利（元）；可投入 = 預算 + 這個 − 一般持股成本 */
    public long realizedCash(long userId) {
        return repository.realizedCash(userId, null);
    }

    /** 使用者改預算：跟原本的差額記成入金／出金（第一次設定不算） */
    @Transactional
    public Long saveBudget(long userId, long amount) {
        Long old = repository.budget(userId);
        if (old != null && old != amount) {
            repository.insertBudgetFlow(userId, java.time.LocalDate.now(java.time.ZoneId.of("Asia/Taipei")),
                    amount - old);
        }
        repository.saveBudget(userId, amount);
        return repository.budget(userId);
    }

    private String requireStock(long userId, String stockId) {
        String id = normalize(stockId);
        if (!repository.exists(userId, id)) {
            throw notFound("請先把這檔加入自選股");
        }
        return id;
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private static ResponseStatusException notFound(String message) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, message);
    }
}
