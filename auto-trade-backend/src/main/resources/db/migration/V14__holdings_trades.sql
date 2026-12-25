-- 持股改成「分筆」：同一檔可以有一般（NORMAL）與定期定額（DCA）兩筆，跟券商庫存一樣分開算
-- cost = 買進實付總金額（成交金額＋手續費），直接對應券商 App 的「成本」
-- 子表都用 (user_id, stock_id) 參照 user_stock：移出自選股會一併刪除；帳號合併改 user_id 時跟著搬
CREATE TABLE user_lot (
    user_id   BIGINT         NOT NULL,
    stock_id  VARCHAR(10)    NOT NULL,
    kind      VARCHAR(10)    NOT NULL CHECK (kind IN ('NORMAL', 'DCA')),
    shares    BIGINT         NOT NULL CHECK (shares > 0),
    cost      NUMERIC(16, 2) NOT NULL CHECK (cost >= 0),
    updated_at TIMESTAMPTZ   NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, stock_id, kind),
    FOREIGN KEY (user_id, stock_id) REFERENCES user_stock (user_id, stock_id) ON DELETE CASCADE ON UPDATE CASCADE
);

-- 原本的「每股平均成本」換算成總成本，放進一般那筆
INSERT INTO user_lot (user_id, stock_id, kind, shares, cost)
SELECT user_id, stock_id, 'NORMAL', shares, round(shares * cost, 0) FROM user_stock WHERE shares IS NOT NULL;

ALTER TABLE user_stock DROP CONSTRAINT user_stock_holding_pair;
ALTER TABLE user_stock DROP COLUMN shares;
ALTER TABLE user_stock DROP COLUMN cost;

-- 交易紀錄（照對帳單填）；PENDING = 定期定額的預填估算，確認後才計入持股
CREATE TABLE user_trade (
    id           BIGSERIAL      PRIMARY KEY,
    user_id      BIGINT         NOT NULL,
    stock_id     VARCHAR(10)    NOT NULL,
    kind         VARCHAR(10)    NOT NULL CHECK (kind IN ('NORMAL', 'DCA')),
    side         VARCHAR(4)     NOT NULL CHECK (side IN ('BUY', 'SELL')),
    trade_date   DATE           NOT NULL,
    shares       BIGINT         NOT NULL CHECK (shares > 0),
    amount       BIGINT         NOT NULL CHECK (amount >= 0),   -- 成交金額（元）
    fee          INT            NOT NULL CHECK (fee >= 0),
    tax          INT            NOT NULL CHECK (tax >= 0),
    status       VARCHAR(10)    NOT NULL CHECK (status IN ('PENDING', 'CONFIRMED')),
    plan_period  CHAR(7),                                       -- 定期定額預填的月份 YYYY-MM（同月只預填一次）
    realized     NUMERIC(16, 2),                                -- 賣出的已實現損益（平均成本法）
    created_at   TIMESTAMPTZ    NOT NULL DEFAULT now(),
    FOREIGN KEY (user_id, stock_id) REFERENCES user_stock (user_id, stock_id) ON DELETE CASCADE ON UPDATE CASCADE,
    UNIQUE (user_id, stock_id, plan_period)
);
CREATE INDEX ix_user_trade_user ON user_trade (user_id, trade_date DESC);

-- 定期定額規則：每月 day_of_month 扣款 amount 元（每檔一個）
CREATE TABLE user_dca_plan (
    user_id       BIGINT      NOT NULL,
    stock_id      VARCHAR(10) NOT NULL,
    amount        INT         NOT NULL CHECK (amount >= 100),
    day_of_month  SMALLINT    NOT NULL CHECK (day_of_month BETWEEN 1 AND 31),
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, stock_id),
    FOREIGN KEY (user_id, stock_id) REFERENCES user_stock (user_id, stock_id) ON DELETE CASCADE ON UPDATE CASCADE
);

-- 券商費用設定（預設國泰：電子下單 2.8 折、最低手續費 1 元，2026-09 對帳單載明）
CREATE TABLE user_broker (
    user_id       BIGINT        PRIMARY KEY REFERENCES app_user (id) ON DELETE CASCADE,
    broker        VARCHAR(20)   NOT NULL DEFAULT 'CATHAY',
    fee_discount  NUMERIC(6, 4) NOT NULL DEFAULT 0.28 CHECK (fee_discount > 0 AND fee_discount <= 1),
    min_fee       INT           NOT NULL DEFAULT 1 CHECK (min_fee >= 0),
    updated_at    TIMESTAMPTZ   NOT NULL DEFAULT now()
);
