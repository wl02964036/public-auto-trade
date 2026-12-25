-- 市場大事（管理員記的：國安基金進場、選舉結果、戰爭、央行意外動作…）
-- 管理員可以只打一句話讓 AI 上網查（RESEARCHING → PENDING 待確認 / FAILED 查不到），確認後 ACTIVE 才會進資料包；也可以直接手動填（ACTIVE）
CREATE TABLE market_note (
    id            BIGSERIAL     PRIMARY KEY,
    user_id       BIGINT        NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    query         VARCHAR(300),                 -- 管理員打的那一句話（請 AI 查）
    event_date    DATE,
    title         VARCHAR(200),
    detail        VARCHAR(2000),
    valid_until   DATE,                         -- AI 參考到哪天
    sources       JSONB         NOT NULL DEFAULT '[]',   -- [{title, url}]（AI 查的來源）
    status        VARCHAR(12)   NOT NULL CHECK (status IN ('RESEARCHING', 'PENDING', 'ACTIVE', 'FAILED')),
    ai_comment    VARCHAR(1000),                -- AI 的說明（不確定的地方、查不到的原因）
    run_id        BIGINT,
    created_at    TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ   NOT NULL DEFAULT now(),
    confirmed_at  TIMESTAMPTZ,
    CHECK (status <> 'ACTIVE' OR (event_date IS NOT NULL AND title IS NOT NULL AND valid_until IS NOT NULL))
);
CREATE INDEX ix_market_note_active ON market_note (status, valid_until);
