-- 自選股（每個會員自己的）：可以只追蹤，也可以填持股（股數＋每股平均成本）算損益
-- 只有本人能讀寫（/api/me/stocks），管理員畫面也不顯示別人的自選股與持股
-- 價格不存這裡：會員用自己瀏覽器的 FinMind token 查
CREATE TABLE user_stock (
    user_id     BIGINT         NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    stock_id    VARCHAR(10)    NOT NULL,
    note        VARCHAR(200),
    shares      BIGINT         CHECK (shares IS NULL OR shares > 0),        -- 股（零股也可以）
    cost        NUMERIC(14, 4) CHECK (cost IS NULL OR cost > 0),            -- 每股平均成本（含手續費）
    created_at  TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ    NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, stock_id),
    CONSTRAINT user_stock_holding_pair CHECK ((shares IS NULL) = (cost IS NULL))
);
