-- 2026-10：跳空的判斷改了（事件日可能剛好休市、沒有成交的日子不算跳空、加查面額變更／分割），
-- 之前記下的「跳空但沒有除權息結果」都要重查一次
DELETE FROM known_gap WHERE dataset = 'PRICE_JUMP';
