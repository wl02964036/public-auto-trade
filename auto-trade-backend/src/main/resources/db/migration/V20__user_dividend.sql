-- 除權息紀錄：前端用會員自己的 FinMind token 查股利政策，在除權息日後預填（PENDING，估算），
-- 會員照存摺／集保入帳確認實際金額（CONFIRMED）。股票股利確認時加進持股（成本不變）。
CREATE TABLE user_dividend (
    id               BIGSERIAL      PRIMARY KEY,
    user_id          BIGINT         NOT NULL,
    stock_id         VARCHAR(10)    NOT NULL,
    ex_date          DATE           NOT NULL,                  -- 除權息交易日（取現金與股票較早的那天）
    pay_date         DATE,                                     -- 發放日
    shares_held      BIGINT         NOT NULL CHECK (shares_held > 0),   -- 除權息前一天持有的股數
    cash_per_share   NUMERIC(12, 6) NOT NULL DEFAULT 0 CHECK (cash_per_share >= 0),
    stock_per_share  NUMERIC(12, 6) NOT NULL DEFAULT 0 CHECK (stock_per_share >= 0),  -- 每股配幾股（股票股利 元 ÷ 10）
    cash_amount      BIGINT         NOT NULL DEFAULT 0 CHECK (cash_amount >= 0),     -- 實際入帳（扣匯費、二代健保後）
    stock_shares     BIGINT         NOT NULL DEFAULT 0 CHECK (stock_shares >= 0),    -- 配到的股數
    lot_kind         VARCHAR(10)    NOT NULL DEFAULT 'NORMAL' CHECK (lot_kind IN ('NORMAL', 'DCA')),
    status           VARCHAR(10)    NOT NULL CHECK (status IN ('PENDING', 'CONFIRMED')),
    created_at       TIMESTAMPTZ    NOT NULL DEFAULT now(),
    confirmed_at     TIMESTAMPTZ,
    FOREIGN KEY (user_id, stock_id) REFERENCES user_stock (user_id, stock_id) ON DELETE CASCADE ON UPDATE CASCADE,
    UNIQUE (user_id, stock_id, ex_date)
);
