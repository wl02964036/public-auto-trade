-- 報告寫的時候管理員這檔的持股（股數與每股均價，含定期定額）：判斷表格顯示均價、賣出價跟均價比
ALTER TABLE ai_call ADD COLUMN held_shares BIGINT;
ALTER TABLE ai_call ADD COLUMN avg_cost NUMERIC(14, 4);
