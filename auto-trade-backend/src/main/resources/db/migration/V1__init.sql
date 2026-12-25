-- 第一個資料表：系統設定（key / value）
-- 之後「設定 > 系統」頁面會用到，也用來確認 Flyway 有正常執行
CREATE TABLE app_setting (
    setting_key   VARCHAR(100) PRIMARY KEY,
    setting_value TEXT,
    description   VARCHAR(255),
    updated_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);

INSERT INTO app_setting (setting_key, setting_value, description)
VALUES ('schema.initialized', 'true', '資料庫初始化完成');
