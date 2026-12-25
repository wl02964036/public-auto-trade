package com.autotrade.collect;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;

import org.springframework.stereotype.Service;

import com.autotrade.finmind.FinmindClient;
import com.autotrade.finmind.Rows;
import com.autotrade.job.JobContext;

/**
 * 從 FinMind 收集行情資料並寫入資料庫。
 *
 * 參考【台股專業投資研究】整理出的資料紀律：
 * 1. 每一列都要證明「它就是我要的」：代號相同、日期在查詢區間內，否則不寫。
 * 2. 抓不到或驗證不過就不寫，不猜、不用前一天頂替。
 * 3. 只新增不覆蓋：已存在的資料一律不動，失敗時絕不刪除好資料。
 * 4. 用官方給的恆等式自我檢查（例如融資：前日餘額 + 買進 − 賣出 − 現償 = 今日餘額）。
 *    注意：自我檢查只能證明解析正確，不能證明來源正確，跟外部來源比對要另外做。
 */
@Service
public class MarketCollector {

    static final Set<String> STOCK_INVESTORS = Set.of("Foreign_Investor", "Foreign_Dealer_Self",
            "Investment_Trust", "Dealer_self", "Dealer_Hedging", "Dealer");
    private static final int MAX_REJECT_LOGS = 5;
    /** 大盤融資金額（元，來源為千元）的四捨五入容許誤差：±2 千元 */
    private static final long MONEY_ROUNDING_TOLERANCE = 2_000;
    private static final String FOREIGN_DEALER_SELF = "Foreign_Dealer_Self";
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    /** 外資持股比例的容許誤差（百分點） */
    static final double SHAREHOLDING_RATIO_TOLERANCE = 0.05;

    private final FinmindClient finmind;
    private final MarketDataRepository repository;

    public MarketCollector(FinmindClient finmind, MarketDataRepository repository) {
        this.finmind = finmind;
        this.repository = repository;
    }

    // ---------------------------------------------------------------- 日 K

    public CollectResult stockPrice(String stockId, LocalDate start, LocalDate end, JobContext ctx) {
        return daily("TaiwanStockPrice", stockId, start, end, ctx, repository::insertStockDaily);
    }

    /** 指數：TAIEX（加權）、TPEx（櫃買） */
    public CollectResult indexPrice(String indexId, LocalDate start, LocalDate end, JobContext ctx) {
        return daily("TaiwanStockPrice", indexId, start, end, ctx, repository::insertIndexDaily);
    }

    private CollectResult daily(String dataset, String id, LocalDate start, LocalDate end, JobContext ctx,
            Predicate<MarketDataRepository.Daily> insert) {
        List<Map<String, Object>> rows = finmind.fetch(dataset, range(id, start, end));
        Counter c = new Counter(dataset + " " + id, ctx);
        repository.beginBatch();
        try {
            for (Map<String, Object> row : rows) {
                try {
                    LocalDate date = Rows.date(row, "date");
                    checkIdAndDate(row, id, date, start, end);
                    BigDecimal open = Rows.decimal(row, "open");
                    BigDecimal high = Rows.decimal(row, "max");
                    BigDecimal low = Rows.decimal(row, "min");
                    BigDecimal close = Rows.decimal(row, "close");
                    if (close.signum() <= 0 || open.signum() <= 0 || low.signum() <= 0) {
                        throw new IllegalArgumentException("價格為 0（可能當日無成交）");
                    }
                    if (high.compareTo(open.max(close)) < 0 || low.compareTo(open.min(close)) > 0) {
                        throw new IllegalArgumentException("高低價與開收盤矛盾");
                    }
                    long volume = Rows.whole(row, "Trading_Volume");
                    long value = Rows.whole(row, "Trading_money");
                    if (volume < 0 || value < 0) {
                        throw new IllegalArgumentException("成交量為負");
                    }
                    c.record(insert.test(new MarketDataRepository.Daily(id, date, open, high, low, close,
                            Rows.decimal(row, "spread"), volume, value, Rows.whole(row, "Trading_turnover"))));
                } catch (IllegalArgumentException | java.time.DateTimeException e) {
                    c.reject(row, e);
                }
            }
        } finally {
            c.flushed(repository.flushBatch());
        }
        return c.result(rows.size());
    }

    // ---------------------------------------------------------------- 三大法人

    public CollectResult stockInstitutional(String stockId, LocalDate start, LocalDate end, JobContext ctx) {
        List<Map<String, Object>> rows = finmind.fetch("TaiwanStockInstitutionalInvestorsBuySell",
                range(stockId, start, end));
        Counter c = new Counter("法人 " + stockId, ctx);
        repository.beginBatch();
        try {
            for (Map<String, Object> row : rows) {
                try {
                    LocalDate date = Rows.date(row, "date");
                    checkIdAndDate(row, stockId, date, start, end);
                    String investor = Rows.str(row, "name");
                    if (!STOCK_INVESTORS.contains(investor)) {
                        throw new IllegalArgumentException("未知的法人類別 " + investor);
                    }
                    long buy = Rows.whole(row, "buy");
                    long sell = Rows.whole(row, "sell");
                    if (buy < 0 || sell < 0) {
                        throw new IllegalArgumentException("買賣股數為負");
                    }
                    c.record(repository.insertStockInstitutional(stockId, date, investor, buy, sell));
                } catch (IllegalArgumentException | java.time.DateTimeException e) {
                    c.reject(row, e);
                }
            }
        } finally {
            c.flushed(repository.flushBatch());
        }
        return c.result(rows.size());
    }

    /**
     * 大盤三大法人（單位：元）。FinMind 每天會給一列 total，
     * 各法人加總必須等於 total，不符的那一天整天不寫。
     * <p>
     * 外資自營商（Foreign_Dealer_Self）的買賣已經包含在自營商裡，證交所的「合計」不會重複計算，
     * 所以加總時要排除它（2024 年 8 月以後這一列多半是 0，所以以前看不出差別）。
     */
    public CollectResult marketInstitutional(LocalDate start, LocalDate end, JobContext ctx) {
        List<Map<String, Object>> rows = finmind.fetch("TaiwanStockTotalInstitutionalInvestors", range(null, start, end));
        Counter c = new Counter("大盤法人", ctx);
        repository.beginBatch();
        try {
            Map<LocalDate, List<Map<String, Object>>> byDate = groupByDate(rows, start, end, c);
            for (var entry : byDate.entrySet()) {
                LocalDate date = entry.getKey();
                try {
                    long sumBuy = 0;
                    long sumSell = 0;
                    Long totalBuy = null;
                    Long totalSell = null;
                    for (Map<String, Object> row : entry.getValue()) {
                        String name = Rows.str(row, "name");
                        long buy = Rows.whole(row, "buy");
                        long sell = Rows.whole(row, "sell");
                        if ("total".equals(name)) {
                            totalBuy = buy;
                            totalSell = sell;
                        } else if (!FOREIGN_DEALER_SELF.equals(name)) {
                            sumBuy += buy;
                            sumSell += sell;
                        }
                    }
                    if (totalBuy == null) {
                        throw new IllegalArgumentException("缺少 total 合計列");
                    }
                    if (sumBuy != totalBuy || sumSell != totalSell) {
                        throw new IllegalArgumentException("各法人加總與 total 不符（買進 " + sumBuy + " vs " + totalBuy
                                + "，差 " + (totalBuy - sumBuy) + "；賣出 " + sumSell + " vs " + totalSell + "，差 "
                                + (totalSell - sumSell) + "）");
                    }
                    for (Map<String, Object> row : entry.getValue()) {
                        c.record(repository.insertMarketInstitutional(date, Rows.str(row, "name"), Rows.whole(row, "buy"),
                                Rows.whole(row, "sell")));
                    }
                } catch (IllegalArgumentException e) {
                    c.rejectGroup(date, entry.getValue().size(), e);
                }
            }
        } finally {
            c.flushed(repository.flushBatch());
        }
        return c.result(rows.size());
    }

    // ---------------------------------------------------------------- 融資融券

    /**
     * 個股融資融券（單位：張）。恆等式檢查：
     * 融資：前日餘額 + 買進 − 賣出 − 現金償還 = 今日餘額
     * 融券：前日餘額 + 賣出 − 買進 − 現券償還 = 今日餘額
     */
    public CollectResult stockMargin(String stockId, LocalDate start, LocalDate end, JobContext ctx) {
        List<Map<String, Object>> rows = finmind.fetch("TaiwanStockMarginPurchaseShortSale", range(stockId, start, end));
        Counter c = new Counter("融資融券 " + stockId, ctx);
        repository.beginBatch();
        try {
            for (Map<String, Object> row : rows) {
                try {
                    LocalDate date = Rows.date(row, "date");
                    checkIdAndDate(row, stockId, date, start, end);
                    var m = new MarketDataRepository.Margin(stockId, date,
                            Rows.whole(row, "MarginPurchaseBuy"), Rows.whole(row, "MarginPurchaseSell"),
                            Rows.whole(row, "MarginPurchaseCashRepayment"), Rows.whole(row, "MarginPurchaseYesterdayBalance"),
                            Rows.whole(row, "MarginPurchaseTodayBalance"), Rows.whole(row, "MarginPurchaseLimit"),
                            Rows.whole(row, "ShortSaleBuy"), Rows.whole(row, "ShortSaleSell"),
                            Rows.whole(row, "ShortSaleCashRepayment"), Rows.whole(row, "ShortSaleYesterdayBalance"),
                            Rows.whole(row, "ShortSaleTodayBalance"), Rows.whole(row, "ShortSaleLimit"),
                            Rows.whole(row, "OffsetLoanAndShort"), Rows.optionalStr(row, "Note"));
                    if (m.marginPrev() + m.marginBuy() - m.marginSell() - m.marginRepay() != m.marginBalance()) {
                        throw new IllegalArgumentException("融資餘額恆等式不成立");
                    }
                    if (m.shortPrev() + m.shortSell() - m.shortBuy() - m.shortRepay() != m.shortBalance()) {
                        throw new IllegalArgumentException("融券餘額恆等式不成立");
                    }
                    c.record(repository.insertStockMargin(m));
                } catch (IllegalArgumentException | java.time.DateTimeException e) {
                    c.reject(row, e);
                }
            }
        } finally {
            c.flushed(repository.flushBatch());
        }
        return c.result(rows.size());
    }

    /** 大盤融資融券：MarginPurchase / ShortSale（張）、MarginPurchaseMoney（元），同樣做恆等式檢查 */
    public CollectResult marketMargin(LocalDate start, LocalDate end, JobContext ctx) {
        List<Map<String, Object>> rows = finmind.fetch("TaiwanStockTotalMarginPurchaseShortSale", range(null, start, end));
        Counter c = new Counter("大盤融資融券", ctx);
        repository.beginBatch();
        try {
            int roundingDays = 0;
            for (Map<String, Object> row : rows) {
                try {
                    LocalDate date = Rows.date(row, "date");
                    checkDate(date, start, end);
                    String item = Rows.str(row, "name");
                    long buy = Rows.whole(row, "buy");
                    long sell = Rows.whole(row, "sell");
                    long repay = Rows.whole(row, "Return");
                    long prev = Rows.whole(row, "YesBalance");
                    long balance = Rows.whole(row, "TodayBalance");
                    long expected = switch (item) {
                        case "MarginPurchase", "MarginPurchaseMoney" -> prev + buy - sell - repay;
                        case "ShortSale" -> prev - buy + sell - repay;
                        default -> throw new IllegalArgumentException("未知項目 " + item);
                    };
                    long diff = balance - expected;
                    // 融資金額來源單位是千元（FinMind 乘以 1000 後給元），五個數字各自四捨五入到千元，
                    // 恆等式最多差 ±2 千元。實測 2023-11-08：預期 226134897000、實際 226134896000，差 1 千元。
                    // 張數必須完全相符。
                    long tolerance = "MarginPurchaseMoney".equals(item) ? MONEY_ROUNDING_TOLERANCE : 0;
                    if (Math.abs(diff) > tolerance) {
                        throw new IllegalArgumentException(item + " 餘額恆等式不成立（預期 " + expected + "，實際 " + balance
                                + "，差 " + diff + "）");
                    }
                    if (diff != 0) {
                        roundingDays++;
                    }
                    c.record(repository.insertMarketMargin(date, item, buy, sell, repay, prev, balance));
                } catch (IllegalArgumentException | java.time.DateTimeException e) {
                    c.reject(row, e);
                }
            }
            if (roundingDays > 0) {
                ctx.log("大盤融資金額：" + roundingDays + " 天有千元四捨五入誤差（±2 千元內），已寫入原始數字");
            }
        } finally {
            c.flushed(repository.flushBatch());
        }
        return c.result(rows.size());
    }

    // ---------------------------------------------------------------- 本益比、月營收

    public CollectResult valuation(String stockId, LocalDate start, LocalDate end, JobContext ctx) {
        List<Map<String, Object>> rows = finmind.fetch("TaiwanStockPER", range(stockId, start, end));
        Counter c = new Counter("本益比 " + stockId, ctx);
        repository.beginBatch();
        try {
            for (Map<String, Object> row : rows) {
                try {
                    LocalDate date = Rows.date(row, "date");
                    checkIdAndDate(row, stockId, date, start, end);
                    c.record(repository.insertValuation(stockId, date, positiveOrNull(Rows.decimal(row, "PER")),
                            positiveOrNull(Rows.decimal(row, "PBR")), Rows.decimal(row, "dividend_yield")));
                } catch (IllegalArgumentException | java.time.DateTimeException e) {
                    c.reject(row, e);
                }
            }
        } finally {
            c.flushed(repository.flushBatch());
        }
        return c.result(rows.size());
    }

    // ---------------------------------------------------------------- 外資持股

    /**
     * 外資持股（股、%）。自我檢查：外資持股比例 ≈ 外資持股股數 ÷ 發行股數 × 100。
     * 來源的比例只有兩位小數（可能四捨五入或無條件捨去），所以容許 ±0.05 個百分點。
     * 文件範例（2330，2020-04-01）：19,621,337,616 ÷ 25,930,380,458 = 75.669%，來源給 75.66。
     */
    public CollectResult shareholding(String stockId, LocalDate start, LocalDate end, JobContext ctx) {
        List<Map<String, Object>> rows = finmind.fetch("TaiwanStockShareholding", range(stockId, start, end));
        Counter c = new Counter("外資持股 " + stockId, ctx);
        repository.beginBatch();
        try {
            for (Map<String, Object> row : rows) {
                try {
                    LocalDate date = Rows.date(row, "date");
                    checkIdAndDate(row, stockId, date, start, end);
                    long shares = Rows.whole(row, "ForeignInvestmentShares");
                    long issued = Rows.whole(row, "NumberOfSharesIssued");
                    BigDecimal ratio = Rows.decimal(row, "ForeignInvestmentSharesRatio");
                    if (issued <= 0 || shares < 0 || shares > issued) {
                        throw new IllegalArgumentException("股數不合理（外資 " + shares + "、發行 " + issued + "）");
                    }
                    if (ratio.signum() < 0 || ratio.compareTo(HUNDRED) > 0) {
                        throw new IllegalArgumentException("持股比例超出 0~100：" + ratio);
                    }
                    double computed = shares * 100.0 / issued;
                    if (Math.abs(computed - ratio.doubleValue()) > SHAREHOLDING_RATIO_TOLERANCE) {
                        throw new IllegalArgumentException(String.format("持股比例不一致（計算 %.3f、來源 %s）", computed, ratio));
                    }
                    c.record(repository.insertShareholding(new MarketDataRepository.Shareholding(stockId, date, shares,
                            ratio, optionalWhole(row, "ForeignInvestmentRemainingShares"),
                            optionalDecimal(row, "ForeignInvestmentRemainRatio"),
                            optionalDecimal(row, "ForeignInvestmentUpperLimitRatio"),
                            optionalDecimal(row, "ChineseInvestmentUpperLimitRatio"), issued,
                            truncate(Rows.optionalStr(row, "RecentlyDeclareDate"), 20),
                            truncate(Rows.optionalStr(row, "note"), 200))));
                } catch (IllegalArgumentException | java.time.DateTimeException e) {
                    c.reject(row, e);
                }
            }
        } finally {
            c.flushed(repository.flushBatch());
        }
        return c.result(rows.size());
    }

    // ---------------------------------------------------------------- 融券與借券賣出餘額

    /**
     * 融券與借券賣出餘額（股）。恆等式檢查（2026-10 用 2330 實際資料驗證過，5 天全部成立）：
     * 融券：前日餘額 + 當日賣出 − 當日買回 − 現券償還 = 今日餘額
     *       例 2026-10-13：39,000 + 1,000 − 10,000 − 7,000 = 23,000
     * 借券賣出：前日餘額 + 當日賣出 − 當日還券 + 當日調整 = 今日餘額
     *       例 2026-10-13：11,995,514 + 42,000 − 6,000 + 0 = 12,031,514
     * 來源另有「借券賣出買回」欄位，實測都是 0，看不出要不要算進恆等式；
     * 不為 0 時，扣或不扣其中一種成立就接受，並在紀錄中標記，等有實際資料再確認。
     */
    public CollectResult shortBalance(String stockId, LocalDate start, LocalDate end, JobContext ctx) {
        List<Map<String, Object>> rows = finmind.fetch("TaiwanDailyShortSaleBalances", range(stockId, start, end));
        Counter c = new Counter("借券賣出餘額 " + stockId, ctx);
        repository.beginBatch();
        try {
            for (Map<String, Object> row : rows) {
                try {
                    LocalDate date = Rows.date(row, "date");
                    checkIdAndDate(row, stockId, date, start, end);
                    var b = new MarketDataRepository.ShortBalance(stockId, date,
                            Rows.whole(row, "MarginShortSalesPreviousDayBalance"),
                            Rows.whole(row, "MarginShortSalesShortSales"),
                            Rows.whole(row, "MarginShortSalesShortCovering"),
                            Rows.whole(row, "MarginShortSalesStockRedemption"),
                            Rows.whole(row, "MarginShortSalesCurrentDayBalance"),
                            optionalWhole(row, "MarginShortSalesQuota"),
                            Rows.whole(row, "SBLShortSalesPreviousDayBalance"),
                            Rows.whole(row, "SBLShortSalesShortSales"),
                            Rows.whole(row, "SBLShortSalesReturns"),
                            Rows.whole(row, "SBLShortSalesAdjustments"),
                            optionalWhole(row, "SBLShortSalesShortCovering"),
                            Rows.whole(row, "SBLShortSalesCurrentDayBalance"),
                            optionalWhole(row, "SBLShortSalesQuota"));
                    if (b.marginPrev() + b.marginSales() - b.marginCovering() - b.marginRedemption() != b.marginBalance()) {
                        throw new IllegalArgumentException("融券餘額恆等式不成立");
                    }
                    long sblExpected = b.sblPrev() + b.sblSales() - b.sblReturns() + b.sblAdjustments();
                    long covering = b.sblCovering() == null ? 0 : b.sblCovering();
                    if (sblExpected != b.sblBalance() && sblExpected - covering != b.sblBalance()) {
                        throw new IllegalArgumentException("借券賣出餘額恆等式不成立（預期 " + sblExpected + "，實際 "
                                + b.sblBalance() + "）");
                    }
                    if (covering != 0) {
                        ctx.log("NOTE 借券賣出餘額 " + stockId + " " + date + "：借券賣出買回 " + covering + "，恆等式"
                                + (sblExpected - covering == b.sblBalance() ? "要扣掉" : "不用扣") + "買回");
                    }
                    c.record(repository.insertShortBalance(b));
                } catch (IllegalArgumentException | java.time.DateTimeException e) {
                    c.reject(row, e);
                }
            }
        } finally {
            c.flushed(repository.flushBatch());
        }
        return c.result(rows.size());
    }

    // ---------------------------------------------------------------- 除權息結果

    /**
     * 除權息結果（還原股價用）。欄位依 2026-10 用資料檢視查的 2330 實際回應：
     * date（除權息日）、before_price（除權息前收盤）、after_price（除權息參考價）、reference_price、
     * stock_and_cache_dividend（權息合計）、stock_or_cache_dividend（「息」／「權」）。
     * 檢查：代號、日期在查詢區間內、兩個價格都大於 0。
     */
    public CollectResult dividendResult(String stockId, LocalDate start, LocalDate end, JobContext ctx) {
        List<Map<String, Object>> rows = finmind.fetch("TaiwanStockDividendResult", range(stockId, start, end));
        Counter c = new Counter("除權息結果 " + stockId, ctx);
        repository.beginBatch();
        try {
            for (Map<String, Object> row : rows) {
                try {
                    LocalDate date = Rows.date(row, "date");
                    checkIdAndDate(row, stockId, date, start, end);
                    BigDecimal before = Rows.decimal(row, "before_price");
                    BigDecimal after = Rows.decimal(row, "after_price");
                    if (before.signum() <= 0 || after.signum() <= 0) {
                        throw new IllegalArgumentException("價格不大於 0（前 " + before + "、後 " + after + "）");
                    }
                    c.record(repository.insertDividendResult(stockId, date, before, after,
                            optionalDecimal(row, "reference_price"), optionalDecimal(row, "stock_and_cache_dividend"),
                            truncate(Rows.optionalStr(row, "stock_or_cache_dividend"), 10)));
                } catch (IllegalArgumentException | java.time.DateTimeException e) {
                    c.reject(row, e);
                }
            }
        } finally {
            c.flushed(repository.flushBatch());
        }
        return c.result(rows.size());
    }

    /**
     * 面額變更、股票分割的參考價（TaiwanStockSplitPrice），存進 stock_dividend_result（kind = 類型）。
     * 例 5904 2026-08-10「面額變更」before_price 720、after_price 72。
     * 檢查：代號、日期在查詢區間內、兩個價格都大於 0。
     */
    public CollectResult splitPrice(String stockId, LocalDate start, LocalDate end, JobContext ctx) {
        List<Map<String, Object>> rows = finmind.fetch("TaiwanStockSplitPrice", range(stockId, start, end));
        Counter c = new Counter("面額變更／分割 " + stockId, ctx);
        repository.beginBatch();
        try {
            for (Map<String, Object> row : rows) {
                try {
                    LocalDate date = Rows.date(row, "date");
                    checkIdAndDate(row, stockId, date, start, end);
                    BigDecimal before = Rows.decimal(row, "before_price");
                    BigDecimal after = Rows.decimal(row, "after_price");
                    if (before.signum() <= 0 || after.signum() <= 0) {
                        throw new IllegalArgumentException("價格不大於 0（前 " + before + "、後 " + after + "）");
                    }
                    c.record(repository.insertDividendResult(stockId, date, before, after, after, null,
                            truncate(Rows.optionalStr(row, "type"), 10)));
                } catch (IllegalArgumentException | java.time.DateTimeException e) {
                    c.reject(row, e);
                }
            }
        } finally {
            c.flushed(repository.flushBatch());
        }
        return c.result(rows.size());
    }

    private static Long optionalWhole(Map<String, Object> row, String key) {
        Object v = row.get(key);
        return v == null || v.toString().isBlank() ? null : Rows.whole(row, key);
    }

    private static BigDecimal optionalDecimal(Map<String, Object> row, String key) {
        Object v = row.get(key);
        return v == null || v.toString().isBlank() ? null : Rows.decimal(row, key);
    }

    /** 截斷過長的文字（null 原樣傳回） */
    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }

    /**
     * 月營收（單位：元）。FinMind 的 date 是「次月 1 日」，revenue_year/revenue_month 才是營收所屬月份，
     * 兩者必須對得上，否則不寫。
     */
    public CollectResult revenue(String stockId, LocalDate start, LocalDate end, JobContext ctx) {
        List<Map<String, Object>> rows = finmind.fetch("TaiwanStockMonthRevenue", range(stockId, start, end));
        Counter c = new Counter("月營收 " + stockId, ctx);
        repository.beginBatch();
        try {
            for (Map<String, Object> row : rows) {
                try {
                    LocalDate posted = Rows.date(row, "date");
                    checkIdAndDate(row, stockId, posted, start, end);
                    int year = (int) Rows.whole(row, "revenue_year");
                    int month = (int) Rows.whole(row, "revenue_month");
                    LocalDate expectedPosted = LocalDate.of(year, month, 1).plusMonths(1);
                    if (!posted.equals(expectedPosted)) {
                        throw new IllegalArgumentException("營收月份 " + year + "/" + month + " 與日期 " + posted + " 對不上");
                    }
                    long revenue = Rows.whole(row, "revenue");
                    if (revenue < 0) {
                        throw new IllegalArgumentException("營收為負");
                    }
                    String created = Rows.optionalStr(row, "create_time");
                    c.record(repository.insertRevenue(stockId, year, month, revenue, posted,
                            created == null ? null : LocalDate.parse(created.substring(0, 10))));
                } catch (IllegalArgumentException | java.time.DateTimeException e) {
                    c.reject(row, e);
                }
            }
        } finally {
            c.flushed(repository.flushBatch());
        }
        return c.result(rows.size());
    }

    // ---------------------------------------------------------------- 季報

    /**
     * 季報綜合損益表（金額單位：元；EPS：元）。date 必須是季底日，否則整列拒收。
     */
    public CollectResult financials(String stockId, LocalDate start, LocalDate end, JobContext ctx) {
        List<Map<String, Object>> rows = finmind.fetch("TaiwanStockFinancialStatements", range(stockId, start, end));
        Counter c = new Counter("季報 " + stockId, ctx);
        repository.beginBatch();
        try {
            for (Map<String, Object> row : rows) {
                try {
                    LocalDate period = Rows.date(row, "date");
                    checkIdAndDate(row, stockId, period, start, end);
                    if (!isQuarterEnd(period)) {
                        throw new IllegalArgumentException("不是季底日：" + period);
                    }
                    String item = Rows.str(row, "type");
                    if (item.isBlank() || item.length() > 100) {
                        throw new IllegalArgumentException("科目名稱不合法");
                    }
                    c.record(repository.insertFinancial(stockId, period, item, Rows.decimal(row, "value")));
                } catch (IllegalArgumentException | java.time.DateTimeException e) {
                    c.reject(row, e);
                }
            }
        } finally {
            c.flushed(repository.flushBatch());
        }
        return c.result(rows.size());
    }

    static boolean isQuarterEnd(LocalDate d) {
        return d.getMonthValue() % 3 == 0 && d.getDayOfMonth() == d.lengthOfMonth();
    }

    // ---------------------------------------------------------------- 新聞

    /** 某一天的個股新聞標題（FinMind 的 start_date 單獨給時只回那一天） */
    public CollectResult news(String stockId, LocalDate day, JobContext ctx) {
        List<Map<String, Object>> rows = finmind.fetch("TaiwanStockNews",
                Map.of("data_id", stockId, "start_date", day.toString()));
        Counter c = new Counter("新聞 " + stockId + " " + day, ctx);
        repository.beginBatch();
        try {
            for (Map<String, Object> row : rows) {
                try {
                    LocalDateTime published = Rows.dateTime(row, "date");
                    if (!Rows.str(row, "stock_id").equals(stockId)) {
                        throw new IllegalArgumentException("代號不符");
                    }
                    if (!published.toLocalDate().equals(day)) {
                        throw new IllegalArgumentException("日期 " + published.toLocalDate() + " 不是查詢的 " + day);
                    }
                    String title = Rows.str(row, "title").trim();
                    String link = Rows.str(row, "link").trim();
                    if (title.isEmpty() || !link.startsWith("http")) {
                        throw new IllegalArgumentException("標題或連結無效");
                    }
                    c.record(repository.insertNews(stockId, published, truncate(title, 500), Rows.optionalStr(row, "source"),
                            truncate(link, 1000)));
                } catch (IllegalArgumentException | java.time.DateTimeException e) {
                    c.reject(row, e);
                }
            }
        } finally {
            c.flushed(repository.flushBatch());
        }
        return c.result(rows.size());
    }

    // ---------------------------------------------------------------- 參考資料

    public CollectResult tradingDays(LocalDate start, LocalDate end, JobContext ctx) {
        List<Map<String, Object>> rows = finmind.fetch("TaiwanStockTradingDate", range(null, start, end));
        Counter c = new Counter("交易日", ctx);
        repository.beginBatch();
        try {
            for (Map<String, Object> row : rows) {
                try {
                    LocalDate date = Rows.date(row, "date");
                    checkDate(date, start, end);
                    c.record(repository.insertTradingDay(date));
                } catch (IllegalArgumentException | java.time.DateTimeException e) {
                    c.reject(row, e);
                }
            }
        } finally {
            c.flushed(repository.flushBatch());
        }
        return c.result(rows.size());
    }

    /**
     * 股票名稱、上市/上櫃、產業。FinMind 同一檔可能有多列（多個產業別），產業用「、」合併。
     *
     * @return 找不到這檔股票時回傳 null
     */
    /**
     * 全部上市櫃股票的基本資料（TaiwanStockInfo 不帶代號，1 次請求）。
     * 同一檔可能有多列（多個產業別），合併成一筆；寫進 stock_info，追蹤清單新增時用來確認代號。
     */
    public CollectResult allStockInfo(JobContext ctx) {
        List<Map<String, Object>> rows = finmind.fetch("TaiwanStockInfo", Map.of());
        Counter c = new Counter("股票基本資料", ctx);
        Map<String, String[]> byId = new LinkedHashMap<>();
        Map<String, Set<String>> industries = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            String id = Rows.optionalStr(row, "stock_id");
            String name = Rows.optionalStr(row, "stock_name");
            if (id == null || name == null || !id.matches("[0-9A-Z]{4,6}")) {
                c.reject(row, new IllegalArgumentException("代號或名稱缺漏：" + id));
                continue;
            }
            byId.putIfAbsent(id, new String[] { name, Rows.optionalStr(row, "type") });
            String industry = Rows.optionalStr(row, "industry_category");
            if (industry != null) {
                industries.computeIfAbsent(id, k -> new LinkedHashSet<>()).add(industry);
            }
        }
        if (byId.size() < 1000) {
            // 正常約 3000 檔以上，太少代表回應不完整，整批不寫
            throw new IllegalStateException("股票基本資料只有 " + byId.size() + " 檔，疑似不完整，不寫入");
        }
        List<String[]> batch = new ArrayList<>();
        byId.forEach((id, v) -> {
            Set<String> ind = industries.get(id);
            batch.add(new String[] { id, v[0], v[1], ind == null ? null : String.join("、", ind) });
            c.record(true);
        });
        repository.upsertStockInfo(batch);
        return c.result(rows.size());
    }

    public record StockInfo(String stockId, String name, String market, String industry) {
    }

    // ---------------------------------------------------------------- 共用

    private static Map<String, String> range(String id, LocalDate start, LocalDate end) {
        Map<String, String> p = new LinkedHashMap<>();
        if (id != null) {
            p.put("data_id", id);
        }
        p.put("start_date", start.toString());
        p.put("end_date", end.toString());
        return p;
    }

    private static void checkIdAndDate(Map<String, Object> row, String id, LocalDate date, LocalDate start,
            LocalDate end) {
        if (!Rows.str(row, "stock_id").equals(id)) {
            throw new IllegalArgumentException("代號不符：" + row.get("stock_id"));
        }
        checkDate(date, start, end);
    }

    private static void checkDate(LocalDate date, LocalDate start, LocalDate end) {
        if (date.isBefore(start) || date.isAfter(end)) {
            throw new IllegalArgumentException("日期 " + date + " 不在查詢區間 " + start + "~" + end);
        }
    }

    private static Map<LocalDate, List<Map<String, Object>>> groupByDate(List<Map<String, Object>> rows,
            LocalDate start, LocalDate end, Counter c) {
        Map<LocalDate, List<Map<String, Object>>> byDate = new TreeMap<>();
        for (Map<String, Object> row : rows) {
            try {
                LocalDate date = Rows.date(row, "date");
                checkDate(date, start, end);
                byDate.computeIfAbsent(date, d -> new ArrayList<>()).add(row);
            } catch (IllegalArgumentException | java.time.DateTimeException e) {
                c.reject(row, e);
            }
        }
        return byDate;
    }

    private static BigDecimal positiveOrNull(BigDecimal v) {
        return v.signum() > 0 ? v : null;
    }

    /** 計數，並把前幾筆驗證失敗的原因寫進執行紀錄 */
    private static final class Counter {
        private final String label;
        private final JobContext ctx;
        private int inserted;
        private int existing;
        private int rejected;
        private int rejectedGroups;

        Counter(String label, JobContext ctx) {
            this.label = label;
            this.ctx = ctx;
        }

        /** 批次送出後：實際新增 n 列（排隊時都先算成「已存在」） */
        void flushed(int n) {
            inserted += n;
            existing -= n;
        }

        void record(boolean wasInserted) {
            if (wasInserted) {
                inserted++;
            } else {
                existing++;
            }
        }

        void reject(Map<String, Object> row, Exception e) {
            rejected++;
            if (rejected <= MAX_REJECT_LOGS) {
                ctx.log("WARN " + label + " 不寫入 " + row.getOrDefault("date", "?") + "：" + e.getMessage());
            }
        }

        void rejectGroup(LocalDate date, int size, Exception e) {
            rejected += size;
            rejectedGroups++;
            if (rejectedGroups <= MAX_REJECT_LOGS) {
                ctx.log("WARN " + label + " " + date + " 整天不寫入：" + e.getMessage());
            }
        }

        CollectResult result(int received) {
            int hiddenRows = rejectedGroups == 0 ? rejected - MAX_REJECT_LOGS : 0;
            int hiddenGroups = rejectedGroups - MAX_REJECT_LOGS;
            if (hiddenGroups > 0) {
                ctx.log("WARN " + label + " 另有 " + hiddenGroups + " 天整天不寫入（原因同上類型，未逐一列出）");
            } else if (hiddenRows > 0) {
                ctx.log("WARN " + label + " 另有 " + hiddenRows + " 筆不寫入（未逐一列出）");
            }
            return new CollectResult(received, inserted, existing, rejected);
        }
    }
}
