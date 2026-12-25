-- 一般帳號（帳號名稱 + 密碼）與 Google 登入並存，同一個使用者可以兩種都綁定
-- google_sub / email 改為可空：純帳號密碼的使用者沒有 Google 帳號
-- email 只存 Google 驗證過的 email（管理員身分只看它），解除 Google 綁定時一併清除
ALTER TABLE app_user ALTER COLUMN google_sub DROP NOT NULL;
ALTER TABLE app_user ALTER COLUMN email DROP NOT NULL;

ALTER TABLE app_user ADD COLUMN username VARCHAR(30);          -- 一律存小寫
ALTER TABLE app_user ADD COLUMN password_hash VARCHAR(100);     -- bcrypt，看不到原文
ALTER TABLE app_user ADD COLUMN password_updated_at TIMESTAMPTZ;
ALTER TABLE app_user ADD COLUMN failed_logins INT NOT NULL DEFAULT 0;
ALTER TABLE app_user ADD COLUMN locked_until TIMESTAMPTZ;       -- 密碼連續錯誤後暫時鎖定

CREATE UNIQUE INDEX ux_app_user_username ON app_user (username);

-- 至少要有一種登入方式
ALTER TABLE app_user ADD CONSTRAINT app_user_has_login_method
    CHECK (google_sub IS NOT NULL OR (username IS NOT NULL AND password_hash IS NOT NULL));
