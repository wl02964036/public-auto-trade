-- 使用者（以 Google 帳號登入）
CREATE TABLE app_user (
    id            BIGSERIAL PRIMARY KEY,
    google_sub    VARCHAR(255) NOT NULL UNIQUE,  -- Google 帳號的唯一 ID（email 可能會變，這個不會）
    email         VARCHAR(320) NOT NULL,
    display_name  VARCHAR(255),
    picture_url   VARCHAR(1024),
    role          VARCHAR(20)  NOT NULL DEFAULT 'MEMBER' CHECK (role IN ('MEMBER', 'ADMIN')),
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    last_login_at TIMESTAMPTZ
);

CREATE INDEX idx_app_user_email ON app_user (email);
