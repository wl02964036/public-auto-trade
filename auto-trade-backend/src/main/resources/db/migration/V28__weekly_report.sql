-- AI 每週反省報告（週六）：跟盤前、盤後報告存在同一張表，kind = WEEKLY，沒有判斷與掛單
ALTER TABLE ai_report DROP CONSTRAINT ai_report_kind_check;
ALTER TABLE ai_report ADD CONSTRAINT ai_report_kind_check CHECK (kind IN ('POSTMARKET', 'PREMARKET', 'WEEKLY'));
