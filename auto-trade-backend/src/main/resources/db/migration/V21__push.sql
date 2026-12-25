-- 推播（Web Push）：每個瀏覽器／裝置一筆訂閱；通知先寫進 outbox，由 Render 上的程式送出
-- （GitHub Actions 上跑的排程也能寫 outbox，金鑰只放 Render）
CREATE TABLE push_subscription (
    id               BIGSERIAL    PRIMARY KEY,
    user_id          BIGINT       NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    endpoint         TEXT         NOT NULL UNIQUE,
    p256dh           VARCHAR(200) NOT NULL,
    auth             VARCHAR(100) NOT NULL,
    device           VARCHAR(200),
    failures         INT          NOT NULL DEFAULT 0,
    last_success_at  TIMESTAMPTZ,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_push_subscription_user ON push_subscription (user_id);

-- 想收哪些通知（沒有這一列 = 全部要）
CREATE TABLE push_preference (
    user_id      BIGINT  PRIMARY KEY REFERENCES app_user (id) ON DELETE CASCADE,
    job_done     BOOLEAN NOT NULL DEFAULT true,
    job_failed   BOOLEAN NOT NULL DEFAULT true,
    ai_report    BOOLEAN NOT NULL DEFAULT true,
    site_update  BOOLEAN NOT NULL DEFAULT true
);

-- 待送通知：audience USER（user_id 本人）／ADMINS／ALL
CREATE TABLE push_outbox (
    id          BIGSERIAL    PRIMARY KEY,
    category    VARCHAR(20)  NOT NULL CHECK (category IN ('JOB_DONE', 'JOB_FAILED', 'AI_REPORT', 'SITE_UPDATE', 'TEST')),
    audience    VARCHAR(10)  NOT NULL CHECK (audience IN ('USER', 'ADMINS', 'ALL')),
    user_id     BIGINT       REFERENCES app_user (id) ON DELETE CASCADE,
    title       VARCHAR(120) NOT NULL,
    body        VARCHAR(500) NOT NULL DEFAULT '',
    url         VARCHAR(200) NOT NULL DEFAULT '',  -- 相對於網站根目錄（service worker 的 scope），不要以 / 開頭
    attempts    INT          NOT NULL DEFAULT 0,
    sent_at     TIMESTAMPTZ,
    result      VARCHAR(300),
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CHECK (audience <> 'USER' OR user_id IS NOT NULL)
);
CREATE INDEX idx_push_outbox_pending ON push_outbox (created_at) WHERE sent_at IS NULL;
