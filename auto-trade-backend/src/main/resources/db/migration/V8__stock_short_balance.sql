-- 融券與借券賣出餘額（TaiwanDailyShortSaleBalances），每檔每個交易日一列，只新增不覆蓋
-- 單位：股
CREATE TABLE stock_short_balance (
    stock_id                  VARCHAR(20) NOT NULL,
    trade_date                DATE        NOT NULL,
    -- 融券
    margin_short_prev         BIGINT      NOT NULL,
    margin_short_sales        BIGINT      NOT NULL,
    margin_short_covering     BIGINT      NOT NULL,
    margin_short_redemption   BIGINT      NOT NULL,
    margin_short_balance      BIGINT      NOT NULL,
    margin_short_quota        BIGINT,
    -- 借券賣出
    sbl_prev                  BIGINT      NOT NULL,
    sbl_sales                 BIGINT      NOT NULL,
    sbl_returns               BIGINT      NOT NULL,
    sbl_adjustments           BIGINT      NOT NULL,
    sbl_covering              BIGINT,
    sbl_balance               BIGINT      NOT NULL,
    sbl_quota                 BIGINT,
    created_at                TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (stock_id, trade_date)
);
