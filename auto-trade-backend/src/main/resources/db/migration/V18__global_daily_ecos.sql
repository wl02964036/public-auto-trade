-- 海外行情：KOSPI 改由韓國央行 ECOS（官方）定案
ALTER TABLE global_daily DROP CONSTRAINT IF EXISTS global_daily_source_check;
ALTER TABLE global_daily ADD CONSTRAINT global_daily_source_check CHECK (source IN ('yahoo', 'fred', 'ecos'));
