-- 美股新聞（finnhub 免費階，第三方、原文轉錄）：大盤（symbol = '-'）與半導體相關個股
-- 只存標題、摘要、來源、時間、連結；不做情緒判斷或重要性排序（那是分析側的事）
CREATE TABLE us_news (
    id            BIGSERIAL     PRIMARY KEY,
    symbol        VARCHAR(10)   NOT NULL,
    finnhub_id    BIGINT        NOT NULL,
    published_at  TIMESTAMPTZ   NOT NULL,
    source        VARCHAR(100),
    headline      VARCHAR(500)  NOT NULL,
    summary       VARCHAR(1000),
    url           VARCHAR(1000) NOT NULL,
    created_at    TIMESTAMPTZ   NOT NULL DEFAULT now(),
    UNIQUE (symbol, finnhub_id)
);
CREATE INDEX idx_us_news_time ON us_news (published_at DESC);
