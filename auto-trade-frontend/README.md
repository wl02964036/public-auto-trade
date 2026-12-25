# auto-trade-frontend

[![Frontend CI](https://github.com/wl02964036/public-auto-trade/actions/workflows/frontend-ci.yml/badge.svg?branch=main)](https://github.com/wl02964036/public-auto-trade/actions/workflows/frontend-ci.yml)

AI 自動投資系統的管理後台（Angular 21）。

## 需求

- Node.js 22.12+ 或 24+
- npm

## 啟動

```bash
cd auto-trade-frontend
npm install
npm start
```

打開 <http://localhost:4200>。`npm start` 會帶上 `proxy.conf.json`，
把 `/api/*` 轉發到 `http://localhost:8080`（後端），所以要先把 auto-trade-backend 跑起來，
儀表板的「後端連線狀態」才會顯示「已連線」。

### Windows PowerShell 注意事項

- 如果出現「因為這個系統上已停用指令碼執行，所以無法載入 npm.ps1」，執行一次以下指令即可（只影響目前使用者）：

  ```powershell
  Set-ExecutionPolicy -Scope CurrentUser -ExecutionPolicy RemoteSigned
  ```

  或改用 `npm.cmd install`、`npm.cmd start`，或在「命令提示字元 (cmd)」裡執行。
- Windows PowerShell 5.1 不支援 `&&`，指令請分行輸入。

## 測試與建置

```bash
npm test          # 單元測試（Vitest）
npm run build     # 正式版建置，輸出到 dist/
```

## 專案結構

```
src/app
├── core/
│   ├── models/        # 與後端對應的資料型別
│   ├── navigation/    # 選單結構（主分類 / 子分類）都在 nav.config.ts
│   └── services/      # 呼叫後端 API 的 service
├── layout/
│   └── admin-layout/  # 管理後台外框
├── shared/
│   └── icon/          # SVG 圖示元件
└── pages/
    ├── dashboard/     # 總覽
    └── coming-soon/   # 尚未實作頁面的佔位
```

## 版面與 RWD

- 暗色主題，色彩變數集中在 `src/styles.scss` 的 `:root`
- 電腦版（≥ 768px）：左側主分類選單，可用左上角按鈕收合成圖示列（會記住狀態）
- 手機版（< 768px）：主分類在底部導覽列（圖示＋文字），子分類以頁籤顯示在頁面上方，可左右滑動
- 新增頁面：在 `core/navigation/nav.config.ts` 加選單項目，並在 `app.routes.ts` 加路由

## 環境設定

- `src/environments/environment.development.ts`：`ng serve` 使用，`apiBaseUrl` 留空走 proxy
- `src/environments/environment.ts`：`ng build` 使用，部署後填入後端網址
