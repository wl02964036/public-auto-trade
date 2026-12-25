-- 已知缺口：歷史回補查過、FinMind 確定沒有資料的日期（例如 ETF 沒有本益比、停牌日）。
-- 回補時跳過這些日期，不再重複花額度；checked_at 超過 90 天會再查一次，避免來源後來補上卻永遠跳過。
-- dataset 是 MarketDataRepository.DatedTable 的名稱（或 STOCK_REVENUE），item_id 是代號（大盤資料為空字串）
CREATE TABLE known_gap (
    dataset     VARCHAR(40) NOT NULL,
    item_id     VARCHAR(20) NOT NULL DEFAULT '',
    gap_date    DATE        NOT NULL,
    checked_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (dataset, item_id, gap_date)
);
