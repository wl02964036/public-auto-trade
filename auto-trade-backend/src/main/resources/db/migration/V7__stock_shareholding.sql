-- 外資持股（TaiwanStockShareholding），每檔每個交易日一列，只新增不覆蓋
-- 股數單位：股；比例單位：%
CREATE TABLE stock_shareholding (
    stock_id                   VARCHAR(20)   NOT NULL,
    trade_date                 DATE          NOT NULL,
    foreign_shares             BIGINT        NOT NULL,
    foreign_ratio              NUMERIC(7, 3) NOT NULL,
    foreign_remaining_shares   BIGINT,
    foreign_remaining_ratio    NUMERIC(7, 3),
    foreign_upper_limit_ratio  NUMERIC(7, 3),
    chinese_upper_limit_ratio  NUMERIC(7, 3),
    shares_issued              BIGINT        NOT NULL,
    -- 來源是文字，格式不一定，原樣保存
    recently_declare_date      VARCHAR(20),
    note                       VARCHAR(200),
    created_at                 TIMESTAMPTZ   NOT NULL DEFAULT now(),
    PRIMARY KEY (stock_id, trade_date)
);
