-- 熱門股排行：每個交易日上市＋上櫃普通股依成交金額合計排名的前 100 名（只新增不覆蓋）
-- 來源：證交所 MI_INDEX（ALLBUT0999）、櫃買中心 afterTrading/otc（EW，不含盤後定價）
-- 只存代號、排名、市場、成交金額（排名依據）；個股詳細資料一律另外向 FinMind 查
CREATE TABLE hot_rank (
    trade_date   DATE        NOT NULL,
    rank         SMALLINT    NOT NULL CHECK (rank BETWEEN 1 AND 100),
    stock_id     VARCHAR(10) NOT NULL,
    market       VARCHAR(4)  NOT NULL CHECK (market IN ('twse', 'tpex')),
    trade_value  BIGINT      NOT NULL,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (trade_date, rank),
    UNIQUE (trade_date, stock_id)
);
CREATE INDEX hot_rank_stock ON hot_rank (stock_id, trade_date);
