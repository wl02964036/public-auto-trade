-- 行事曆：會影響股市的事件（除權息、股利發放、法說會、月營收與財報截止、休市、FOMC、美國 CPI、台灣央行理監事會）
-- 「市場事件」排程每天整批重建未來的事件（來源成功的種類才覆蓋）；過去的保留當紀錄。
CREATE TABLE market_event (
    id          BIGSERIAL PRIMARY KEY,
    event_date  DATE          NOT NULL,
    kind        VARCHAR(20)   NOT NULL,
    stock_id    VARCHAR(10)   NOT NULL DEFAULT '',
    title       VARCHAR(200)  NOT NULL,
    detail      VARCHAR(1000),
    amount      NUMERIC(12, 4),          -- 除權息：每股現金股利（元）；除權：每股配幾股
    time_text   VARCHAR(40),             -- 例：14:00、台灣時間隔天 02:00
    source      VARCHAR(40)   NOT NULL,
    url         VARCHAR(500),
    updated_at  TIMESTAMPTZ   NOT NULL DEFAULT now(),
    UNIQUE (event_date, kind, stock_id, title)
);
CREATE INDEX market_event_date ON market_event (event_date);
