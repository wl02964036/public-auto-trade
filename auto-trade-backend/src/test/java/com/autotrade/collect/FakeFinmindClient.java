package com.autotrade.collect;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.autotrade.finmind.FinmindClient;
import com.autotrade.finmind.FinmindException;

/** 測試用的 FinMind：依「dataset + data_id」回傳預先放好的資料列，也可以模擬錯誤 */
public class FakeFinmindClient implements FinmindClient {

    private final Map<String, List<Map<String, Object>>> responses = new HashMap<>();
    private final Map<String, FinmindException> errors = new HashMap<>();
    public final List<String> calls = new ArrayList<>();

    public void put(String dataset, String dataId, List<Map<String, Object>> rows) {
        responses.put(key(dataset, dataId), rows);
    }

    public void fail(String dataset, String dataId, FinmindException e) {
        errors.put(key(dataset, dataId), e);
    }

    public void reset() {
        responses.clear();
        errors.clear();
        calls.clear();
    }

    @Override
    public List<Map<String, Object>> fetch(String dataset, Map<String, String> params) {
        String key = key(dataset, params.get("data_id"));
        calls.add(key);
        if (errors.containsKey(key)) {
            throw errors.get(key);
        }
        return responses.getOrDefault(key, List.of());
    }

    private static String key(String dataset, String dataId) {
        return dataset + "|" + (dataId == null ? "" : dataId);
    }

    // ---- 依 FinMind 實際回應（2026-10 探測）建立的範例資料列

    public static Map<String, Object> price(String id, String date, double open, double max, double min, double close,
            double spread, long volume, long money) {
        Map<String, Object> m = new HashMap<>();
        m.put("date", date);
        m.put("stock_id", id);
        m.put("Trading_Volume", volume);
        m.put("Trading_money", money);
        m.put("open", open);
        m.put("max", max);
        m.put("min", min);
        m.put("close", close);
        m.put("spread", spread);
        m.put("Trading_turnover", 1000);
        return m;
    }

    public static Map<String, Object> insti(String id, String date, String name, long buy, long sell) {
        return new HashMap<>(Map.of("date", date, "stock_id", id, "name", name, "buy", buy, "sell", sell));
    }

    public static Map<String, Object> totalInsti(String date, String name, long buy, long sell) {
        return new HashMap<>(Map.of("date", date, "name", name, "buy", buy, "sell", sell));
    }

    public static Map<String, Object> margin(String id, String date, long mBuy, long mSell, long mRepay, long mPrev,
            long mToday, long sBuy, long sSell, long sRepay, long sPrev, long sToday) {
        Map<String, Object> m = new HashMap<>();
        m.put("date", date);
        m.put("stock_id", id);
        m.put("MarginPurchaseBuy", mBuy);
        m.put("MarginPurchaseSell", mSell);
        m.put("MarginPurchaseCashRepayment", mRepay);
        m.put("MarginPurchaseYesterdayBalance", mPrev);
        m.put("MarginPurchaseTodayBalance", mToday);
        m.put("MarginPurchaseLimit", 6483092L);
        m.put("ShortSaleBuy", sBuy);
        m.put("ShortSaleSell", sSell);
        m.put("ShortSaleCashRepayment", sRepay);
        m.put("ShortSaleYesterdayBalance", sPrev);
        m.put("ShortSaleTodayBalance", sToday);
        m.put("ShortSaleLimit", 6483092L);
        m.put("OffsetLoanAndShort", 0L);
        m.put("Note", " ");
        return m;
    }

    public static Map<String, Object> revenue(String id, String date, long revenue, int year, int month) {
        return new HashMap<>(Map.of("date", date, "stock_id", id, "country", "Taiwan", "revenue", revenue,
                "revenue_year", year, "revenue_month", month, "create_time", date));
    }

    /** 外資持股：欄位依 FinMind 文件 TaiwanStockShareholding 範例（2330，2020-04-01） */
    public static Map<String, Object> shareholding(String id, String date, long foreignShares, double ratio,
            long issued) {
        Map<String, Object> m = new HashMap<>();
        m.put("date", date);
        m.put("stock_id", id);
        m.put("stock_name", "台積電");
        m.put("InternationalCode", "TW0002330008");
        m.put("ForeignInvestmentRemainingShares", issued - foreignShares);
        m.put("ForeignInvestmentShares", foreignShares);
        m.put("ForeignInvestmentRemainRatio", 100 - ratio);
        m.put("ForeignInvestmentSharesRatio", ratio);
        m.put("ForeignInvestmentUpperLimitRatio", 100);
        m.put("ChineseInvestmentUpperLimitRatio", 100);
        m.put("NumberOfSharesIssued", issued);
        m.put("RecentlyDeclareDate", "2019-05-27");
        m.put("note", "");
        return m;
    }

    /** 融券與借券賣出餘額：欄位與數字取自 2026-10 用資料檢視查的 2330 實際回應 */
    public static Map<String, Object> shortBalance(String id, String date, long mPrev, long mSales, long mCover,
            long mRedeem, long mToday, long sPrev, long sSales, long sReturns, long sAdjust, long sToday) {
        Map<String, Object> m = new HashMap<>();
        m.put("date", date);
        m.put("stock_id", id);
        m.put("MarginShortSalesPreviousDayBalance", mPrev);
        m.put("MarginShortSalesShortSales", mSales);
        m.put("MarginShortSalesShortCovering", mCover);
        m.put("MarginShortSalesStockRedemption", mRedeem);
        m.put("MarginShortSalesCurrentDayBalance", mToday);
        m.put("MarginShortSalesQuota", 6483092516L);
        m.put("SBLShortSalesPreviousDayBalance", sPrev);
        m.put("SBLShortSalesShortSales", sSales);
        m.put("SBLShortSalesReturns", sReturns);
        m.put("SBLShortSalesAdjustments", sAdjust);
        m.put("SBLShortSalesCurrentDayBalance", sToday);
        m.put("SBLShortSalesQuota", 6895878);
        m.put("SBLShortSalesShortCovering", 0);
        return m;
    }

    /** 除權息結果：欄位依 2026-10 用資料檢視查的 2330 實際回應 */
    public static Map<String, Object> dividend(String id, String date, double before, double after) {
        Map<String, Object> m = new HashMap<>();
        m.put("date", date);
        m.put("stock_id", id);
        m.put("before_price", before);
        m.put("after_price", after);
        m.put("stock_and_cache_dividend", before - after);
        m.put("stock_or_cache_dividend", "息");
        m.put("max_price", before * 1.1);
        m.put("min_price", before * 0.9);
        m.put("open_price", after);
        m.put("reference_price", after);
        return m;
    }

    /** 面額變更／分割：欄位依 2026-10 查的 5904 實際回應（2026-08-10 面額變更 720 → 72） */
    public static Map<String, Object> split(String id, String date, String type, double before, double after) {
        Map<String, Object> m = new HashMap<>();
        m.put("date", date);
        m.put("stock_id", id);
        m.put("type", type);
        m.put("before_price", before);
        m.put("after_price", after);
        m.put("max_price", after * 1.1);
        m.put("min_price", after * 0.9);
        m.put("open_price", after);
        return m;
    }

    public static Map<String, Object> info(String id, String name, String type, String industry) {
        return new HashMap<>(Map.of("stock_id", id, "stock_name", name, "type", type, "industry_category", industry,
                "date", "2026-10-11"));
    }
}
