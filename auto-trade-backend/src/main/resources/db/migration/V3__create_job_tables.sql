-- 排程設定：每個排程一筆（程式啟動時自動建立預設值）
CREATE TABLE job_setting (
    job_key    VARCHAR(100) PRIMARY KEY,
    enabled    BOOLEAN      NOT NULL DEFAULT TRUE,
    cron       VARCHAR(100) NOT NULL,             -- Spring cron（秒 分 時 日 月 星期），台灣時間
    updated_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_by VARCHAR(320)
);

-- 排程執行紀錄
CREATE TABLE job_run (
    id           BIGSERIAL PRIMARY KEY,
    job_key      VARCHAR(100) NOT NULL,
    trigger_type VARCHAR(20)  NOT NULL CHECK (trigger_type IN ('SCHEDULED', 'MANUAL')),
    triggered_by VARCHAR(320),                    -- 手動執行的人（email）
    status       VARCHAR(20)  NOT NULL CHECK (status IN ('RUNNING', 'SUCCESS', 'FAILED')),
    started_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    finished_at  TIMESTAMPTZ,
    message      TEXT
);

CREATE INDEX idx_job_run_job_started ON job_run (job_key, started_at DESC);
CREATE INDEX idx_job_run_started ON job_run (started_at DESC);
