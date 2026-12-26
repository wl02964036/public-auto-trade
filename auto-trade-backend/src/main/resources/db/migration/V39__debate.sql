-- 多空辯論：每天盤後一篇（唱多、唱空、裁決），另開一個模擬帳戶照裁決下單，跟原本的 AI 帳戶比。
-- 辯論帳戶是一列 app_user，ai_owner_id = 原本 AI 帳戶的 id（掛在它底下），撮合與結算共用 SimService。
-- 判斷刻意不寫進 ai_call：成績單、週報、原本 AI 的資料包都不讀這張表。
CREATE TABLE debate (
    id          BIGSERIAL    PRIMARY KEY,
    data_date   DATE         NOT NULL,
    status      VARCHAR(10)  NOT NULL CHECK (status IN ('PUBLISHED', 'SUPERSEDED', 'REJECTED')),
    content     JSONB        NOT NULL,
    sim_plans   JSONB,
    problems    JSONB        NOT NULL,
    model       VARCHAR(60),
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_debate_date ON debate (data_date DESC, id DESC);
