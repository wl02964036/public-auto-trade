-- 判斷多記兩樣：持股角色（CORE 核心／SATELLITE 衛星）與分批賣出計畫（到目標區先賣一部分、其餘用移動停損）
ALTER TABLE ai_call ADD COLUMN role VARCHAR(10);
ALTER TABLE ai_call ADD COLUMN exit_plan JSONB;
