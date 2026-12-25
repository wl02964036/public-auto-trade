-- 除權息結果（TaiwanStockDividendResult），還原股價用；只新增不覆蓋
-- 還原：除權息日之前的股價 × (after_price ÷ before_price)
-- 2026-10 用 2330 驗證：before_price = 前一交易日收盤（2026-06-11 為 2255，06-10 收盤 2255）
CREATE TABLE stock_dividend_result (
    stock_id         VARCHAR(20)    NOT NULL,
    ex_date          DATE           NOT NULL,
    before_price     NUMERIC(14, 4) NOT NULL,
    after_price      NUMERIC(14, 4) NOT NULL,
    reference_price  NUMERIC(14, 4),
    dividend         NUMERIC(14, 6),
    kind             VARCHAR(10),
    created_at       TIMESTAMPTZ    NOT NULL DEFAULT now(),
    PRIMARY KEY (stock_id, ex_date)
);
