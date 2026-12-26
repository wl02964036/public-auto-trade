-- 市場情緒（官方資料算出來的指標）：先只在網站給管理員看，不放進現在 AI 的資料包
CREATE TABLE market_sentiment (
    trade_date       DATE          PRIMARY KEY,
    pc_volume_ratio  NUMERIC(8, 2),   -- 臺指選擇權 賣權／買權 成交量比（%，期交所）
    pc_oi_ratio      NUMERIC(8, 2),   -- 臺指選擇權 賣權／買權 未平倉比（%，期交所）
    mtx_oi           BIGINT,          -- 小型臺指 全市場未平倉（口）
    mtx_inst_long    BIGINT,          -- 小型臺指 三大法人多方未平倉
    mtx_inst_short   BIGINT,          -- 小型臺指 三大法人空方未平倉
    updated_at       TIMESTAMPTZ   NOT NULL DEFAULT now()
);
