-- 判斷也跟 0050 比（扣掉大盤漲跌）：同期 0050 的 5／10／20 日漲跌幅，與相對輸贏（大跌時續抱都算錯的問題）
ALTER TABLE ai_call ADD COLUMN bench_ret_5d NUMERIC(8, 2);
ALTER TABLE ai_call ADD COLUMN bench_ret_10d NUMERIC(8, 2);
ALTER TABLE ai_call ADD COLUMN bench_ret_20d NUMERIC(8, 2);
-- PENDING（期間內）、WIN（贏 0050 超過 1 個百分點；賣出類 = 輸 0050 超過 1 個百分點）、LOSS、FLAT、NA（觀察、0050 本身、買進沒成交）
ALTER TABLE ai_call ADD COLUMN rel_outcome VARCHAR(10);
