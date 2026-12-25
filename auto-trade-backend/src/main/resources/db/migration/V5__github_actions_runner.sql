-- 排程改由 GitHub Actions 執行：Render 按「立即執行」時先建立 QUEUED 紀錄，
-- GitHub Actions 開始執行時改成 RUNNING
ALTER TABLE job_run DROP CONSTRAINT job_run_status_check;
ALTER TABLE job_run ADD CONSTRAINT job_run_status_check
    CHECK (status IN ('QUEUED', 'RUNNING', 'SUCCESS', 'FAILED'));

-- 執行者（Render 本機 / GitHub Actions），方便查問題
ALTER TABLE job_run ADD COLUMN runner VARCHAR(100);
