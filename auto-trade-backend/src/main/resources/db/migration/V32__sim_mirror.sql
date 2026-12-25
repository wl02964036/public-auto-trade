-- 影子帳戶：AI 帳戶重設時複製管理員當時的一般持股與可投入現金（mirror = true），之後完全照 AI 的判斷操作，
-- 管理員改預算（入金／出金）時同一天同步入金；跟管理員自己的操作、0050 比時間加權報酬
ALTER TABLE sim_account ADD COLUMN mirror BOOLEAN NOT NULL DEFAULT false;

-- 管理員自己帳戶的每日總資產：一般持股市值（收盤）＋ 可投入（預算 + 已實現損益 − 一般持股成本）；定期定額不算
CREATE TABLE owner_nav (
    user_id       BIGINT   NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    trade_date    DATE     NOT NULL,
    cash          BIGINT   NOT NULL,
    market_value  BIGINT   NOT NULL,
    total         BIGINT   NOT NULL,
    PRIMARY KEY (user_id, trade_date)
);

-- 預算變動（使用者自己改預算才記；正 = 入金、負 = 出金）：時間加權報酬要扣掉，影子帳戶同步入金
CREATE TABLE budget_flow (
    id          BIGSERIAL    PRIMARY KEY,
    user_id     BIGINT       NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    flow_date   DATE         NOT NULL,
    amount      BIGINT       NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX ix_budget_flow_user ON budget_flow (user_id, flow_date);
