package com.autotrade.analyst;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 分批買進計畫（管理員的持股建議與 AI 帳戶共用）：
 * <ul>
 * <li>先決定總股數，分 1～{@link #MAX_TRANCHES} 批；每批有股數、價格（或沒有價格只有條件，例如「站回日均線」）、是否已買</li>
 * <li>每批的價格都要高於停損（加碼，不是攤平）；停損是整個部位共用一條</li>
 * <li>還沒買的批次要先預留資金：所有計畫的預留合計不能超過可投入金額</li>
 * <li>計畫從 {@code since} 起最多 {@link #MAX_AGE_DAYS} 天（約 10 個交易日），過期沒買完的批次就不再保留，資金釋放</li>
 * </ul>
 * <li>第一批連續 {@link #REVIEW_AFTER_DAYS} 個交易日沒買到，就要重新評估：改價、縮小或放棄，並在 {@code review} 寫理由</li>
 * <li>每個計畫碰到停損的最大虧損，不能超過總資產的 {@link #RISK_PCT}%（部位大小由風險決定）</li>
 * </ul>
 * 每份報告都要把還在進行的計畫重新寫一次（延續、修改或放棄），程式只認最新一份報告的計畫。
 *
 * @param reviewedAt 上次重新評估的基準日（程式記錄，從這天重新數等待的交易日）
 * @param review     AI 重新評估的理由
 */
public record PositionPlan(String stockId, long totalShares, double stop, LocalDate since, List<Tranche> tranches,
        LocalDate reviewedAt, String review) {

    public static final int MAX_TRANCHES = 4;
    public static final int MAX_AGE_DAYS = 14;
    /** 核心補倉（大盤 ETF）照時間分批，跨好幾週：計畫最長 60 天、最多 6 批，也不受每計畫 1% 風險上限（停損是「暫停加碼價」，不賣） */
    public static final int CORE_MAX_AGE_DAYS = 60;
    public static final int CORE_MAX_TRANCHES = 6;
    /** 第一批幾個交易日沒買到就要重新評估 */
    public static final int REVIEW_AFTER_DAYS = 3;
    /** 每個計畫碰到停損最多虧總資產的幾 % */
    public static final double RISK_PCT = 1.0;

    public PositionPlan(String stockId, long totalShares, double stop, LocalDate since, List<Tranche> tranches) {
        this(stockId, totalShares, stop, since, tranches, null, null);
    }

    public record Tranche(long shares, Double price, String condition, boolean done) {
    }

    /** 碰到停損的最大虧損（每批股數 ×（價格 − 停損）；沒有價格的批次用 fallback 估） */
    public long risk(double fallbackPrice) {
        double sum = 0;
        for (Tranche t : tranches) {
            double p = t.price() == null ? fallbackPrice : t.price();
            sum += t.shares() * Math.max(0, p - stop);
        }
        return Math.round(sum);
    }

    /** 每個計畫的風險上限（總資產 × {@link #RISK_PCT}%） */
    public static long riskLimit(double equity) {
        return Math.round(equity * RISK_PCT / 100);
    }

    /** 檢查風險：超過上限就不收 */
    public void checkRisk(double fallbackPrice, Long limit) {
        if (limit == null) {
            return;
        }
        long r = risk(fallbackPrice);
        if (r > limit) {
            throw new IllegalArgumentException("碰到停損最多虧 " + r + " 元，超過每個計畫的上限 " + limit + " 元（總資產 "
                    + RISK_PCT + "%）；請減少股數或把停損設近一點");
        }
    }

    /** 第一批還沒買到（沒有任何一批成交） */
    public boolean unfilled() {
        return tranches.stream().noneMatch(Tranche::done);
    }

    /**
     * 跟上一份報告的同一檔計畫比對「3 個交易日重新評估」：
     * 上次的計畫第一批已經等了 {@link #REVIEW_AFTER_DAYS} 個交易日（資料包的 waitingDays）還沒買到，這次又還沒買到的話，
     * 一定要寫 review，而且要真的改過（改價、改條件或縮小股數）；做到了就從今天重新數。
     *
     * @param prev 資料包裡上一份報告的計畫（含 waitingDays、reviewedAt），沒有就是新計畫
     */
    public PositionPlan reviewedAgainst(Map<String, Object> prev, LocalDate dataDate) {
        if (prev == null) {
            return new PositionPlan(stockId, totalShares, stop, since, tranches, null, review);
        }
        LocalDate lastReview = null;
        if (prev.get("reviewedAt") != null) {
            try {
                lastReview = LocalDate.parse(prev.get("reviewedAt").toString());
            } catch (RuntimeException e) {
                lastReview = null;
            }
        }
        int waited = prev.get("waitingDays") instanceof Number n ? n.intValue() : 0;
        if (waited < REVIEW_AFTER_DAYS || !unfilled()) {
            return new PositionPlan(stockId, totalShares, stop, since, tranches, lastReview, review);
        }
        if (review == null || review.isBlank()) {
            throw new IllegalArgumentException("第一批已經 " + waited + " 個交易日沒買到，要重新評估（改價、縮小或放棄），"
                    + "並在 plan.review 寫理由");
        }
        if (!changedFrom(prev)) {
            throw new IllegalArgumentException("第一批已經 " + waited + " 個交易日沒買到，但計畫跟上次一樣；"
                    + "要改價、改條件或縮小股數，不然就不要寫這個計畫（放棄）");
        }
        return new PositionPlan(stockId, totalShares, stop, since, tranches, dataDate, review);
    }

    /** 跟上次比有沒有改：總股數變少，或還沒買的批次價格／條件不同 */
    @SuppressWarnings("unchecked")
    private boolean changedFrom(Map<String, Object> prev) {
        long prevTotal = prev.get("totalShares") instanceof Number n ? n.longValue() : Long.MAX_VALUE;
        if (totalShares < prevTotal) {
            return true;
        }
        List<Object> raw = prev.get("tranches") instanceof List<?> l ? (List<Object>) l : List.of();
        List<String> before = new ArrayList<>();
        for (Object o : raw) {
            if (o instanceof Map<?, ?> t && !Boolean.TRUE.equals(t.get("done"))) {
                Object price = t.get("price");
                before.add((price instanceof Number n ? String.valueOf(n.doubleValue()) : "-") + "|"
                        + (t.get("condition") == null ? "" : t.get("condition").toString().strip()));
            }
        }
        List<String> now = new ArrayList<>();
        for (Tranche t : tranches) {
            if (!t.done()) {
                now.add((t.price() == null ? "-" : String.valueOf(t.price())) + "|"
                        + (t.condition() == null ? "" : t.condition()));
            }
        }
        return !before.equals(now);
    }

    /** 還沒買的股數 */
    public long remainingShares() {
        return tranches.stream().filter(t -> !t.done()).mapToLong(Tranche::shares).sum();
    }

    /** 還沒買的批次要預留的金額（含手續費）；沒有價格的批次用 fallback（通常是收盤價）估 */
    public long reserved(double fallbackPrice, double discount, int minFee) {
        long sum = 0;
        for (Tranche t : tranches) {
            if (!t.done()) {
                long amount = SellCost.amount(t.shares(), t.price() == null ? fallbackPrice : t.price());
                sum += amount + SellCost.fee(amount, discount, minFee);
            }
        }
        return sum;
    }

    /** 存進資料庫與資料包的樣子 */
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("stockId", stockId);
        m.put("totalShares", totalShares);
        m.put("stopPrice", stop);
        m.put("since", since.toString());
        List<Map<String, Object>> list = new ArrayList<>();
        for (Tranche t : tranches) {
            Map<String, Object> x = new LinkedHashMap<>();
            x.put("shares", t.shares());
            x.put("price", t.price());
            x.put("condition", t.condition());
            x.put("done", t.done());
            list.add(x);
        }
        m.put("tranches", list);
        m.put("reviewedAt", reviewedAt == null ? null : reviewedAt.toString());
        m.put("review", review);
        return m;
    }

    /**
     * 驗證 AI 寫的計畫。
     *
     * @param raw      AI 寫的 {totalShares, since?, tranches:[{shares, price?, condition?, done?}]}
     * @param stop     停損（整個部位共用）
     * @param dataDate 報告基準日
     * @throws IllegalArgumentException 不合格（訊息給報告的「程式驗證拿掉的內容」）
     */
    @SuppressWarnings("unchecked")
    public static PositionPlan parse(String stockId, Object raw, Double stop, boolean etf, LocalDate dataDate) {
        if (!(raw instanceof Map<?, ?> m)) {
            throw new IllegalArgumentException("買進要有分批計畫（plan）");
        }
        if (stop == null) {
            throw new IllegalArgumentException("分批計畫要有停損");
        }
        Map<String, Object> p = (Map<String, Object>) m;
        long total = whole(p.get("totalShares"), "總股數");
        LocalDate since = dataDate;
        if (p.get("since") != null) {
            try {
                since = LocalDate.parse(p.get("since").toString());
            } catch (RuntimeException e) {
                throw new IllegalArgumentException("計畫開始日 since 格式不對");
            }
            if (since.isAfter(dataDate)) {
                throw new IllegalArgumentException("計畫開始日不能晚於基準日");
            }
        }
        int maxTranches = etf ? CORE_MAX_TRANCHES : MAX_TRANCHES;
        if (!(p.get("tranches") instanceof List<?> rawTranches) || rawTranches.isEmpty()
                || rawTranches.size() > maxTranches) {
            throw new IllegalArgumentException("分批要 1～" + maxTranches + " 批");
        }
        List<Tranche> tranches = new ArrayList<>();
        long sum = 0;
        for (Object o : rawTranches) {
            if (!(o instanceof Map<?, ?> tm)) {
                throw new IllegalArgumentException("分批的每一批要是物件");
            }
            Map<String, Object> t = (Map<String, Object>) tm;
            long shares = whole(t.get("shares"), "每批股數");
            Double price = t.get("price") instanceof Number n ? n.doubleValue() : null;
            String condition = t.get("condition") == null ? "" : t.get("condition").toString().strip();
            if (condition.length() > 200) {
                condition = condition.substring(0, 200);
            }
            if (price == null && condition.isEmpty()) {
                throw new IllegalArgumentException("每一批要有價格或條件");
            }
            if (price != null) {
                ReportService.checkTick("分批價格", price, etf);
                if (!(price > stop)) {
                    throw new IllegalArgumentException("分批價格 " + price + " 要高於停損 " + stop + "（只加碼、不攤平）");
                }
            }
            boolean done = Boolean.TRUE.equals(t.get("done"));
            tranches.add(new Tranche(shares, price, condition.isEmpty() ? null : condition, done));
            sum += shares;
        }
        if (sum != total) {
            throw new IllegalArgumentException("各批股數合計 " + sum + " 不等於總股數 " + total);
        }
        boolean open = tranches.stream().anyMatch(t -> !t.done());
        int maxAge = etf ? CORE_MAX_AGE_DAYS : MAX_AGE_DAYS;
        if (open && ChronoUnit.DAYS.between(since, dataDate) > maxAge) {
            throw new IllegalArgumentException("計畫從 " + since + " 開始已超過 " + maxAge
                    + " 天，沒買完的批次不再保留（要繼續就重新開一個計畫）");
        }
        String review = p.get("review") == null ? null : p.get("review").toString().strip();
        if (review != null && review.length() > 300) {
            review = review.substring(0, 300);
        }
        return new PositionPlan(stockId, total, stop, since, tranches, null,
                review == null || review.isEmpty() ? null : review);
    }

    private static long whole(Object o, String what) {
        if (!(o instanceof Number n) || n.doubleValue() != Math.rint(n.doubleValue()) || n.longValue() < 1) {
            throw new IllegalArgumentException(what + "要是 1 以上的整數");
        }
        return n.longValue();
    }
}
