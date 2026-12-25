-- 分批買進計畫（見 PositionPlan）：管理員持股建議的計畫存在每筆判斷，AI 帳戶的計畫存在報告
-- 每份報告都會把還在進行的計畫重寫一次，程式只認最新一份已發布報告的計畫
ALTER TABLE ai_call ADD COLUMN plan JSONB;
ALTER TABLE ai_report ADD COLUMN sim_plans JSONB;
