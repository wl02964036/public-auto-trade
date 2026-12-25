-- AI 分析師：報告、每一筆判斷（之後對答案）、筆記本（反省與規則）

-- 報告：Claude 產生的 JSON 原樣保存；同一天同一種報告重跑時，舊的標 SUPERSEDED（判斷不再計分）
CREATE TABLE ai_report (
    id          BIGSERIAL PRIMARY KEY,
    kind        VARCHAR(12)  NOT NULL CHECK (kind IN ('POSTMARKET', 'PREMARKET')),
    data_date   DATE         NOT NULL,                 -- 資料包基準日（台股最新交易日）
    status      VARCHAR(12)  NOT NULL CHECK (status IN ('PUBLISHED', 'REJECTED', 'SUPERSEDED')),
    content     JSONB        NOT NULL,
    validation  JSONB        NOT NULL DEFAULT '[]',     -- 驗證不過被拿掉的判斷與原因
    model       VARCHAR(60),
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_ai_report_date ON ai_report (data_date DESC, kind);

-- 判斷：一檔一筆，價格都經過程式驗證（跳動單位、漲跌停範圍、預算）
CREATE TABLE ai_call (
    id                BIGSERIAL PRIMARY KEY,
    report_id         BIGINT        NOT NULL REFERENCES ai_report (id) ON DELETE CASCADE,
    stock_id          VARCHAR(20)   NOT NULL,
    action            VARCHAR(10)   NOT NULL CHECK (action IN ('BUY', 'ADD', 'HOLD', 'REDUCE', 'SELL', 'WATCH', 'AVOID')),
    pick              BOOLEAN       NOT NULL DEFAULT false,   -- 每日選股（不在自選股裡的新標的）
    data_date         DATE          NOT NULL,
    base_close        NUMERIC(14, 4) NOT NULL,                -- 基準日收盤（原始價）
    entry_price       NUMERIC(14, 4),
    target_price      NUMERIC(14, 4),
    stop_price        NUMERIC(14, 4),
    shares            INTEGER       CHECK (shares IS NULL OR shares > 0),
    horizon_days      SMALLINT      NOT NULL CHECK (horizon_days IN (5, 10, 20)),
    confidence        SMALLINT      CHECK (confidence BETWEEN 1 AND 5),
    rationale         TEXT          NOT NULL,
    conditions        TEXT,                                   -- WATCH：什麼條件成立才建議買
    active            BOOLEAN       NOT NULL DEFAULT true,    -- 被同日重跑取代就 false
    -- 對答案（交易日；從基準日收盤算的漲跌幅，%）
    ret_5d            NUMERIC(8, 2),
    ret_10d           NUMERIC(8, 2),
    ret_20d           NUMERIC(8, 2),
    filled_date       DATE,
    target_hit_date   DATE,
    stop_hit_date     DATE,
    outcome           VARCHAR(10)   NOT NULL DEFAULT 'PENDING'
                      CHECK (outcome IN ('PENDING', 'WIN', 'LOSS', 'FLAT', 'UNFILLED', 'NA')),
    trade_ret         NUMERIC(8, 2),                          -- 有成交的買進：從買價算到出場（停利、停損或期滿）
    evaluated_through DATE,
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX idx_ai_call_pending ON ai_call (outcome, data_date) WHERE active;
CREATE INDEX idx_ai_call_stock ON ai_call (stock_id, data_date DESC);

-- 筆記本：NOTE 是 AI 自己的觀察（參考用）；RULE 是要遵守的規則，必須樣本數 ≥ 10 且管理員核准才生效
CREATE TABLE ai_lesson (
    id           BIGSERIAL PRIMARY KEY,
    report_id    BIGINT       REFERENCES ai_report (id) ON DELETE SET NULL,
    kind         VARCHAR(6)   NOT NULL CHECK (kind IN ('NOTE', 'RULE')),
    text         TEXT         NOT NULL,
    evidence     TEXT,
    sample_size  INTEGER,
    status       VARCHAR(10)  NOT NULL CHECK (status IN ('ACTIVE', 'PROPOSED', 'APPROVED', 'REJECTED', 'RETIRED')),
    decided_at   TIMESTAMPTZ,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now()
);
