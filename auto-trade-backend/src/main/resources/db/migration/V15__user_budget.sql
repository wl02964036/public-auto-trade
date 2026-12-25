-- 投資預算（本人才能讀寫）：AI 分析師依此建議持股分配
-- amount = 打算投入股市的總金額（含已買的持股成本），可投入 = 預算 − 持股成本
CREATE TABLE user_budget (
    user_id     BIGINT      PRIMARY KEY REFERENCES app_user (id) ON DELETE CASCADE,
    amount      BIGINT      NOT NULL CHECK (amount >= 0),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
