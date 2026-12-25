-- 台指期夜盤（盤後交易時段，前一個交易日 15:00～次日 05:00）：FinMind TaiwanFuturesDaily trading_session = after_market。
-- trade_date 是夜盤所屬的交易日（期交所的歸屬方式：週五晚上的夜盤算下週一）；只存成交量最大的近月合約。
CREATE TABLE futures_night (
    trade_date  DATE           PRIMARY KEY,
    contract    VARCHAR(10)    NOT NULL,
    open        NUMERIC(12, 2) NOT NULL,
    high        NUMERIC(12, 2) NOT NULL,
    low         NUMERIC(12, 2) NOT NULL,
    close       NUMERIC(12, 2) NOT NULL,
    change      NUMERIC(12, 2),
    change_pct  NUMERIC(8, 2),
    volume      BIGINT,
    updated_at  TIMESTAMPTZ    NOT NULL DEFAULT now()
);
