-- AI 對話（管理員）：一問一答，由 GitHub Actions 上的 Claude 回答（約 2～5 分鐘），回答好了推播通知
CREATE TABLE ai_question (
    id           BIGSERIAL    PRIMARY KEY,
    user_id      BIGINT       NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    question     TEXT         NOT NULL CHECK (length(question) BETWEEN 1 AND 1000),
    answer       TEXT,
    status       VARCHAR(10)  NOT NULL CHECK (status IN ('QUEUED', 'DONE', 'FAILED')),
    error        VARCHAR(300),
    run_id       BIGINT,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    answered_at  TIMESTAMPTZ
);
CREATE INDEX idx_ai_question_user ON ai_question (user_id, created_at DESC);
