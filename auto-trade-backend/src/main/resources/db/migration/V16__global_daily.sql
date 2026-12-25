-- 海外行情（美股、美債、韓股）日收盤：先存 Yahoo 暫定值，有 FRED 官方值的序列之後定案覆蓋（settled = true）
-- trade_date 是該市場自己的交易日（美東日期／韓國日期），不是台股日期
-- 只有「未定案」的列可以被 FRED 覆蓋；已定案的一格都不碰（【台股專業投資研究】settle_sox 的規則）
CREATE TABLE global_daily (
    symbol      VARCHAR(20)    NOT NULL,        -- SOX / NASDAQ / SP500 / DJI / TSM / US10Y / KOSPI
    trade_date  DATE           NOT NULL,
    close       NUMERIC(14, 4) NOT NULL,
    change_pct  NUMERIC(8, 2),                   -- 跟「來源裡緊鄰的前一個場次」比，%
    source      VARCHAR(10)    NOT NULL CHECK (source IN ('yahoo', 'fred')),
    settled     BOOLEAN        NOT NULL DEFAULT false,
    created_at  TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ    NOT NULL DEFAULT now(),
    PRIMARY KEY (symbol, trade_date)
);
