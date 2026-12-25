-- 外資動向的兩個輔助指標（FinMind，資料源頭是期交所與臺灣銀行）
-- 台指期（TX）三大法人的多空未平倉（口數與契約金額，千元）：外資淨未平倉 = 多 − 空，負數代表淨空單
CREATE TABLE futures_institutional (
    trade_date       DATE         NOT NULL,
    investor         VARCHAR(20)  NOT NULL,     -- 外資、投信、自營商（FinMind 的名稱）
    long_oi          BIGINT       NOT NULL,
    short_oi         BIGINT       NOT NULL,
    long_oi_amount   BIGINT,
    short_oi_amount  BIGINT,
    long_deal        BIGINT,
    short_deal       BIGINT,
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (trade_date, investor)
);

-- 新台幣匯率（臺灣銀行牌告即期買入／賣出）：數字變大 = 新台幣貶值
CREATE TABLE fx_daily (
    trade_date  DATE           NOT NULL,
    currency    VARCHAR(5)     NOT NULL,
    spot_buy    NUMERIC(10, 4) NOT NULL,
    spot_sell   NUMERIC(10, 4) NOT NULL,
    updated_at  TIMESTAMPTZ    NOT NULL DEFAULT now(),
    PRIMARY KEY (trade_date, currency)
);
