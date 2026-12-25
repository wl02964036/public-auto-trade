-- 交易與股票股利計入持股時，記下持股「之前」與「之後」的樣子，刪除紀錄時才能把持股還原。
-- 只有持股還停在「之後」的樣子（後面沒有別的異動）才還原，避免平均成本越改越亂。舊紀錄沒有這些欄位。
ALTER TABLE user_trade
    ADD COLUMN lot_change_kind VARCHAR(10) CHECK (lot_change_kind IN ('NORMAL', 'DCA')),
    ADD COLUMN before_shares   BIGINT,
    ADD COLUMN before_cost     NUMERIC(16, 2),
    ADD COLUMN after_shares    BIGINT,
    ADD COLUMN after_cost      NUMERIC(16, 2);
ALTER TABLE user_dividend
    ADD COLUMN lot_change_kind VARCHAR(10) CHECK (lot_change_kind IN ('NORMAL', 'DCA')),
    ADD COLUMN before_shares   BIGINT,
    ADD COLUMN before_cost     NUMERIC(16, 2),
    ADD COLUMN after_shares    BIGINT,
    ADD COLUMN after_cost      NUMERIC(16, 2);
