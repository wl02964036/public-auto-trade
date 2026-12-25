-- =========================================================
-- 追蹤清單與行情資料（資料來源：FinMind，由管理員的 token 抓取，只供管理員使用）
-- 原則：只新增、不覆蓋（INSERT ... ON CONFLICT DO NOTHING）；抓不到就留空，不猜
-- 數量單位一律保留 FinMind 原始單位：股數為「股」、金額為「元」
-- =========================================================

-- 股票基本資料
CREATE TABLE stock_info (
    stock_id   VARCHAR(20) PRIMARY KEY,
    stock_name VARCHAR(100) NOT NULL,
    market     VARCHAR(20),                 -- twse（上市）/ tpex（上櫃）/ 其他
    industry   VARCHAR(100),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- 追蹤清單：FOCUS = 重點觀察（即將入庫），WATCH = 一般觀察
CREATE TABLE watch_stock (
    stock_id   VARCHAR(20) PRIMARY KEY,
    tier       VARCHAR(10) NOT NULL CHECK (tier IN ('FOCUS', 'WATCH')),
    note       VARCHAR(500),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

INSERT INTO watch_stock (stock_id, tier) VALUES
    ('5483', 'FOCUS'), ('6488', 'FOCUS'), ('0050', 'FOCUS'), ('2330', 'FOCUS'), ('2303', 'FOCUS'),
    ('2059', 'FOCUS'), ('6414', 'FOCUS'), ('3035', 'FOCUS'), ('5347', 'FOCUS'),
    ('2454', 'WATCH'), ('2308', 'WATCH'), ('2327', 'WATCH'), ('4958', 'WATCH'), ('1303', 'WATCH'),
    ('2409', 'WATCH'), ('6213', 'WATCH'), ('3189', 'WATCH'), ('3016', 'WATCH'), ('3037', 'WATCH'),
    ('2408', 'WATCH'), ('3017', 'WATCH'), ('3653', 'WATCH'), ('3374', 'WATCH'), ('6196', 'WATCH'),
    ('2492', 'WATCH'), ('8299', 'WATCH'), ('2344', 'WATCH'), ('3044', 'WATCH'), ('4977', 'WATCH');

-- 台股交易日（FinMind TaiwanStockTradingDate）
CREATE TABLE trading_day (
    trade_date DATE PRIMARY KEY
);

-- 個股日 K（TaiwanStockPrice）
CREATE TABLE stock_daily (
    stock_id       VARCHAR(20)    NOT NULL,
    trade_date     DATE           NOT NULL,
    open           NUMERIC(14, 4) NOT NULL,
    high           NUMERIC(14, 4) NOT NULL,
    low            NUMERIC(14, 4) NOT NULL,
    close          NUMERIC(14, 4) NOT NULL,
    change         NUMERIC(14, 4),           -- 漲跌（FinMind spread）
    volume_shares  BIGINT,                   -- 成交股數
    turnover_value BIGINT,                   -- 成交金額（元）
    transactions   BIGINT,                   -- 成交筆數
    created_at     TIMESTAMPTZ    NOT NULL DEFAULT now(),
    PRIMARY KEY (stock_id, trade_date)
);

-- 指數日 K（TaiwanStockPrice data_id = TAIEX / TPEx）
CREATE TABLE index_daily (
    index_id       VARCHAR(20)    NOT NULL,  -- TAIEX 加權指數 / TPEx 櫃買指數
    trade_date     DATE           NOT NULL,
    open           NUMERIC(14, 4) NOT NULL,
    high           NUMERIC(14, 4) NOT NULL,
    low            NUMERIC(14, 4) NOT NULL,
    close          NUMERIC(14, 4) NOT NULL,
    change         NUMERIC(14, 4),
    volume_shares  BIGINT,
    turnover_value BIGINT,
    transactions   BIGINT,
    created_at     TIMESTAMPTZ    NOT NULL DEFAULT now(),
    PRIMARY KEY (index_id, trade_date)
);

-- 個股三大法人（TaiwanStockInstitutionalInvestorsBuySell，單位：股）
CREATE TABLE stock_institutional (
    stock_id   VARCHAR(20) NOT NULL,
    trade_date DATE        NOT NULL,
    investor   VARCHAR(30) NOT NULL,         -- Foreign_Investor / Foreign_Dealer_Self / Investment_Trust / Dealer_self / Dealer_Hedging / Dealer
    buy        BIGINT      NOT NULL,
    sell       BIGINT      NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (stock_id, trade_date, investor)
);

-- 大盤三大法人（TaiwanStockTotalInstitutionalInvestors，單位：元，含 total 合計列）
CREATE TABLE market_institutional (
    trade_date DATE        NOT NULL,
    investor   VARCHAR(30) NOT NULL,
    buy        BIGINT      NOT NULL,
    sell       BIGINT      NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (trade_date, investor)
);

-- 個股融資融券（TaiwanStockMarginPurchaseShortSale，單位：張）
CREATE TABLE stock_margin (
    stock_id               VARCHAR(20) NOT NULL,
    trade_date             DATE        NOT NULL,
    margin_buy             BIGINT,
    margin_sell            BIGINT,
    margin_cash_repayment  BIGINT,
    margin_prev_balance    BIGINT,
    margin_balance         BIGINT,
    margin_limit           BIGINT,
    short_buy              BIGINT,
    short_sell             BIGINT,
    short_cash_repayment   BIGINT,
    short_prev_balance     BIGINT,
    short_balance          BIGINT,
    short_limit            BIGINT,
    offset_loan_and_short  BIGINT,
    note                   VARCHAR(50),
    created_at             TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (stock_id, trade_date)
);

-- 大盤融資融券（TaiwanStockTotalMarginPurchaseShortSale）
-- item：MarginPurchase（融資，張）/ ShortSale（融券，張）/ MarginPurchaseMoney（融資金額，元）
CREATE TABLE market_margin (
    trade_date   DATE        NOT NULL,
    item         VARCHAR(30) NOT NULL,
    buy          BIGINT,
    sell         BIGINT,
    repayment    BIGINT,
    prev_balance BIGINT,
    balance      BIGINT,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (trade_date, item)
);

-- 本益比、股價淨值比、殖利率（TaiwanStockPER）
CREATE TABLE stock_valuation (
    stock_id       VARCHAR(20) NOT NULL,
    trade_date     DATE        NOT NULL,
    per            NUMERIC(12, 2),            -- 0 或虧損時為空
    pbr            NUMERIC(12, 2),
    dividend_yield NUMERIC(8, 2),             -- %
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (stock_id, trade_date)
);

-- 月營收（TaiwanStockMonthRevenue，單位：元）
CREATE TABLE stock_revenue (
    stock_id      VARCHAR(20) NOT NULL,
    revenue_year  INT         NOT NULL,
    revenue_month INT         NOT NULL CHECK (revenue_month BETWEEN 1 AND 12),
    revenue       BIGINT      NOT NULL,
    posted_date   DATE,                       -- FinMind date 欄（次月 1 日）
    finmind_created DATE,                     -- FinMind 收錄日
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (stock_id, revenue_year, revenue_month)
);

-- 個股新聞標題（TaiwanStockNews，只存標題與連結，不存內文）
CREATE TABLE stock_news (
    id           BIGSERIAL PRIMARY KEY,
    stock_id     VARCHAR(20)   NOT NULL,
    published_at TIMESTAMP     NOT NULL,       -- FinMind 提供的時間（台灣時間，無時區）
    title        VARCHAR(500)  NOT NULL,
    source       VARCHAR(100),
    link         VARCHAR(1000) NOT NULL,
    created_at   TIMESTAMPTZ   NOT NULL DEFAULT now(),
    UNIQUE (stock_id, link)
);

CREATE INDEX idx_stock_news_stock_time ON stock_news (stock_id, published_at DESC);
