# auto-trade

台股研究與 AI 分析師的個人專案：每天收集行情、籌碼、財報與新聞，由 AI 寫盤前、盤後報告，並用模擬帳戶驗證判斷。

- `auto-trade-backend/`：Spring Boot 4（Java 17）後端與排程程式，資料庫是 PostgreSQL
- `auto-trade-frontend/`：Angular 21 管理後台
- `auto-trade-backend/analyst/`：AI 分析師的規則
- `.github/workflows/collect.yml`：資料收集與 AI 報告（由後端定時觸發）

內容僅供個人研究與學習，不是投資建議。
