-- 季報（綜合損益表）：FinMind TaiwanStockFinancialStatements，一列一個科目
-- period 是季底日（03-31 / 06-30 / 09-30 / 12-31）；第 4 季可能是全年累計，資料包計算時會判斷並換成單季
-- 只新增不覆蓋（財報公布後不會變；重編另行處理）
CREATE TABLE stock_financial (
    stock_id    VARCHAR(10)    NOT NULL,
    period      DATE           NOT NULL,
    item        VARCHAR(100)   NOT NULL,   -- FinMind type，例如 EPS、Revenue、GrossProfit、OperatingIncome
    value       NUMERIC(22, 4) NOT NULL,
    created_at  TIMESTAMPTZ    NOT NULL DEFAULT now(),
    PRIMARY KEY (stock_id, period, item)
);
