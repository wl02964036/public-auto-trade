-- 2026-10 選股資料發現一批普通股在 10/14 附近缺日 K（被記成已知缺口），之後的季線、2M 指標全部算不出來。
-- 程式改成最近 7 天查不到的不記缺口；這裡把 9/25 之後記過的日 K 缺口與跳空紀錄清掉，讓下次「選股資料」重查一次。
DELETE FROM known_gap
WHERE dataset IN ('STOCK_DAILY', 'PRICE_JUMP')
  AND gap_date >= DATE '2026-09-25';
