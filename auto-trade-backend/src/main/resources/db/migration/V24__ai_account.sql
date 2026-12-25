-- AI 帳戶（模擬帳戶）：AI 分析師用虛擬資金照自己的判斷下單，每天收盤後依實際行情撮合，跟 0050 比報酬
--
-- AI 帳戶是一列 app_user（ai_owner_id = 擁有者，也就是管理員）：
--   - 共用自選股的持股、交易紀錄、券商設定（user_stock / user_lot / user_trade / user_broker）
--   - 不能登入：google_sub 是 'ai-account:<擁有者 id>'（Google 的 sub 只有數字，不可能撞到），沒有帳號密碼
--   - 角色固定 MEMBER（不影響「唯一管理員」的邏輯）
ALTER TABLE app_user ADD COLUMN ai_owner_id BIGINT REFERENCES app_user (id) ON DELETE CASCADE;
CREATE UNIQUE INDEX ux_app_user_ai_owner ON app_user (ai_owner_id) WHERE ai_owner_id IS NOT NULL;

-- 起始條件
CREATE TABLE sim_account (
    user_id          BIGINT         PRIMARY KEY REFERENCES app_user (id) ON DELETE CASCADE,
    start_date       DATE           NOT NULL,             -- 開戶時的台股最新交易日
    start_cash       BIGINT         NOT NULL CHECK (start_cash > 0),
    benchmark        VARCHAR(10)    NOT NULL DEFAULT '0050',
    benchmark_start  NUMERIC(14, 4),                      -- 開戶日 0050 收盤
    created_at       TIMESTAMPTZ    NOT NULL DEFAULT now()
);

-- 現金帳：入金、買進（負）、賣出（正，已扣手續費與稅）、除權息（正）
CREATE TABLE sim_cash (
    id          BIGSERIAL     PRIMARY KEY,
    user_id     BIGINT        NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    trade_date  DATE          NOT NULL,
    kind        VARCHAR(10)   NOT NULL CHECK (kind IN ('DEPOSIT', 'BUY', 'SELL', 'DIVIDEND')),
    amount      BIGINT        NOT NULL,
    stock_id    VARCHAR(20),
    order_id    BIGINT,
    note        VARCHAR(200),
    created_at  TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX ix_sim_cash_user ON sim_cash (user_id, trade_date);
-- 同一檔同一個除權息日只入帳一次（結算可以重跑）
CREATE UNIQUE INDEX ux_sim_cash_dividend ON sim_cash (user_id, stock_id, trade_date) WHERE kind = 'DIVIDEND';

-- 掛單：報告基準日 base_date 下的單，只在下一個交易日有效
CREATE TABLE sim_order (
    id          BIGSERIAL      PRIMARY KEY,
    user_id     BIGINT         NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    report_id   BIGINT         REFERENCES ai_report (id) ON DELETE SET NULL,
    base_date   DATE           NOT NULL,
    stock_id    VARCHAR(20)    NOT NULL,
    side        VARCHAR(4)     NOT NULL CHECK (side IN ('BUY', 'SELL')),
    order_type  VARCHAR(5)     NOT NULL CHECK (order_type IN ('LIMIT', 'OPEN')),
    price       NUMERIC(14, 4) CHECK (price IS NULL OR price > 0),
    shares      BIGINT         NOT NULL CHECK (shares > 0),
    reason      VARCHAR(300),
    status      VARCHAR(10)    NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'FILLED', 'EXPIRED', 'REPLACED')),
    trade_date  DATE,                                    -- 實際撮合的交易日
    fill_price  NUMERIC(14, 4),
    amount      BIGINT,
    fee         INTEGER,
    tax         INTEGER,
    note        VARCHAR(200),                            -- 沒成交的原因等
    created_at  TIMESTAMPTZ    NOT NULL DEFAULT now(),
    settled_at  TIMESTAMPTZ,
    CHECK ((order_type = 'LIMIT') = (price IS NOT NULL)),
    CHECK (order_type = 'LIMIT' OR side = 'SELL')
);
CREATE INDEX ix_sim_order_user ON sim_order (user_id, base_date DESC);
CREATE INDEX ix_sim_order_open ON sim_order (status) WHERE status = 'OPEN';

-- 每日總資產（收盤價計算），benchmark_value = 同樣的起始資金全部買 0050 的價值（含配息）
CREATE TABLE sim_nav (
    user_id          BIGINT   NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    trade_date       DATE     NOT NULL,
    cash             BIGINT   NOT NULL,
    market_value     BIGINT   NOT NULL,
    total            BIGINT   NOT NULL,
    benchmark_value  BIGINT,
    PRIMARY KEY (user_id, trade_date)
);
