package com.autotrade.market;

import java.sql.Date;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * 從資料庫讀行情，欄位名稱刻意跟 FinMind 回應一樣（例如 max/min、Trading_Volume），
 * 這樣前端只需要一套轉換：管理員讀資料庫、會員用自己的 token 讀 FinMind，畫面共用。
 * 數字照資料庫原樣（股數、元），不做換算。
 */
@Repository
public class MarketQueryRepository {

    private final JdbcTemplate jdbc;

    public MarketQueryRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<Map<String, Object>> price(String id, LocalDate start, LocalDate end) {
        boolean index = "TAIEX".equals(id) || "TPEx".equals(id);
        String table = index ? "index_daily" : "stock_daily";
        String idColumn = index ? "index_id" : "stock_id";
        return jdbc.queryForList("SELECT to_char(trade_date, 'YYYY-MM-DD') AS date, " + idColumn + " AS stock_id, "
                + "open, high AS max, low AS min, close, change AS spread, volume_shares AS \"Trading_Volume\", "
                + "turnover_value AS \"Trading_money\", transactions AS \"Trading_turnover\" FROM " + table
                + " WHERE " + idColumn + " = ? AND trade_date BETWEEN ? AND ? ORDER BY trade_date",
                id, Date.valueOf(start), Date.valueOf(end));
    }

    public List<Map<String, Object>> stockInstitutional(String id, LocalDate start, LocalDate end) {
        return jdbc.queryForList("""
                SELECT to_char(trade_date, 'YYYY-MM-DD') AS date, stock_id, investor AS name, buy, sell
                FROM stock_institutional WHERE stock_id = ? AND trade_date BETWEEN ? AND ? ORDER BY trade_date, investor
                """, id, Date.valueOf(start), Date.valueOf(end));
    }

    public List<Map<String, Object>> marketInstitutional(LocalDate start, LocalDate end) {
        return jdbc.queryForList("""
                SELECT to_char(trade_date, 'YYYY-MM-DD') AS date, investor AS name, buy, sell
                FROM market_institutional WHERE trade_date BETWEEN ? AND ? ORDER BY trade_date, investor
                """, Date.valueOf(start), Date.valueOf(end));
    }

    public List<Map<String, Object>> stockMargin(String id, LocalDate start, LocalDate end) {
        return jdbc.queryForList("""
                SELECT to_char(trade_date, 'YYYY-MM-DD') AS date, stock_id,
                       margin_buy AS "MarginPurchaseBuy", margin_sell AS "MarginPurchaseSell",
                       margin_cash_repayment AS "MarginPurchaseCashRepayment",
                       margin_prev_balance AS "MarginPurchaseYesterdayBalance",
                       margin_balance AS "MarginPurchaseTodayBalance", margin_limit AS "MarginPurchaseLimit",
                       short_buy AS "ShortSaleBuy", short_sell AS "ShortSaleSell",
                       short_cash_repayment AS "ShortSaleCashRepayment",
                       short_prev_balance AS "ShortSaleYesterdayBalance", short_balance AS "ShortSaleTodayBalance",
                       short_limit AS "ShortSaleLimit", offset_loan_and_short AS "OffsetLoanAndShort", note AS "Note"
                FROM stock_margin WHERE stock_id = ? AND trade_date BETWEEN ? AND ? ORDER BY trade_date
                """, id, Date.valueOf(start), Date.valueOf(end));
    }

    public List<Map<String, Object>> marketMargin(LocalDate start, LocalDate end) {
        return jdbc.queryForList("""
                SELECT to_char(trade_date, 'YYYY-MM-DD') AS date, item AS name, buy, sell, repayment AS "Return",
                       prev_balance AS "YesBalance", balance AS "TodayBalance"
                FROM market_margin WHERE trade_date BETWEEN ? AND ? ORDER BY trade_date, item
                """, Date.valueOf(start), Date.valueOf(end));
    }

    public List<Map<String, Object>> valuation(String id, LocalDate start, LocalDate end) {
        return jdbc.queryForList("""
                SELECT to_char(trade_date, 'YYYY-MM-DD') AS date, stock_id, per AS "PER", pbr AS "PBR", dividend_yield
                FROM stock_valuation WHERE stock_id = ? AND trade_date BETWEEN ? AND ? ORDER BY trade_date
                """, id, Date.valueOf(start), Date.valueOf(end));
    }

    public List<Map<String, Object>> shareholding(String id, LocalDate start, LocalDate end) {
        return jdbc.queryForList("""
                SELECT to_char(trade_date, 'YYYY-MM-DD') AS date, stock_id,
                       foreign_shares AS "ForeignInvestmentShares", foreign_ratio AS "ForeignInvestmentSharesRatio",
                       foreign_remaining_shares AS "ForeignInvestmentRemainingShares",
                       foreign_remaining_ratio AS "ForeignInvestmentRemainRatio",
                       foreign_upper_limit_ratio AS "ForeignInvestmentUpperLimitRatio",
                       chinese_upper_limit_ratio AS "ChineseInvestmentUpperLimitRatio",
                       shares_issued AS "NumberOfSharesIssued", recently_declare_date AS "RecentlyDeclareDate",
                       note
                FROM stock_shareholding WHERE stock_id = ? AND trade_date BETWEEN ? AND ? ORDER BY trade_date
                """, id, Date.valueOf(start), Date.valueOf(end));
    }

    public List<Map<String, Object>> shortBalance(String id, LocalDate start, LocalDate end) {
        return jdbc.queryForList("""
                SELECT to_char(trade_date, 'YYYY-MM-DD') AS date, stock_id,
                       margin_short_prev AS "MarginShortSalesPreviousDayBalance",
                       margin_short_sales AS "MarginShortSalesShortSales",
                       margin_short_covering AS "MarginShortSalesShortCovering",
                       margin_short_redemption AS "MarginShortSalesStockRedemption",
                       margin_short_balance AS "MarginShortSalesCurrentDayBalance",
                       margin_short_quota AS "MarginShortSalesQuota",
                       sbl_prev AS "SBLShortSalesPreviousDayBalance", sbl_sales AS "SBLShortSalesShortSales",
                       sbl_returns AS "SBLShortSalesReturns", sbl_adjustments AS "SBLShortSalesAdjustments",
                       sbl_covering AS "SBLShortSalesShortCovering", sbl_balance AS "SBLShortSalesCurrentDayBalance",
                       sbl_quota AS "SBLShortSalesQuota"
                FROM stock_short_balance WHERE stock_id = ? AND trade_date BETWEEN ? AND ? ORDER BY trade_date
                """, id, Date.valueOf(start), Date.valueOf(end));
    }

    /** start/end 是公布日（FinMind 的 date，營收月份的次月 1 日） */
    public List<Map<String, Object>> revenue(String id, LocalDate start, LocalDate end) {
        return jdbc.queryForList("""
                SELECT to_char(make_date(revenue_year, revenue_month, 1) + interval '1 month', 'YYYY-MM-DD') AS date,
                       stock_id, revenue, revenue_year, revenue_month
                FROM stock_revenue
                WHERE stock_id = ? AND make_date(revenue_year, revenue_month, 1) + interval '1 month' BETWEEN ? AND ?
                ORDER BY revenue_year, revenue_month
                """, id, Date.valueOf(start), Date.valueOf(end));
    }

    /** 全部股票的代號、名稱、市場、產業（約三千筆） */
    public List<Map<String, Object>> allStockInfo() {
        return jdbc.queryForList("""
                SELECT stock_id, stock_name, market AS type, industry AS industry_category
                FROM stock_info ORDER BY stock_id
                """);
    }

    public List<Map<String, Object>> stockInfo(String id) {
        return jdbc.queryForList("""
                SELECT stock_id, stock_name, market AS type, industry AS industry_category
                FROM stock_info WHERE stock_id = ?
                """, id);
    }
}
