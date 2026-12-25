-- 賣完的股票移出自選股時改成封存：自選股、收資料、AI 都略過，交易與股利紀錄（含已實現損益）留著；再加回來就解除封存
ALTER TABLE user_stock ADD COLUMN archived_at TIMESTAMPTZ;
