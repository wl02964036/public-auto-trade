# auto-trade-backend

[![Backend CI](https://github.com/wl02964036/public-auto-trade/actions/workflows/backend-ci.yml/badge.svg?branch=main)](https://github.com/wl02964036/public-auto-trade/actions/workflows/backend-ci.yml)

AI 自動投資系統的後端 API（Spring Boot 4.1 / Java 17 / Maven）。

## 需求

- JDK 17 以上
- Maven 3.9+（IntelliJ IDEA 內建的 Maven 也可以）

## 啟動

```bash
cd auto-trade-backend
mvn spring-boot:run
```

啟動後打開 <http://localhost:8080/api/health>，看到 `"status":"UP"` 就代表成功。

## 測試

```bash
mvn verify
```

## 目前的 API

| Method | Path | 說明 |
| --- | --- | --- |
| GET | `/api/health` | 後端健康檢查，前端用它確認連線 |
| GET | `/actuator/health` | Spring Actuator 健康檢查 |

## 專案結構

```
src/main/java/com/autotrade
├── AutoTradeBackendApplication.java   # 程式進入點
├── config/                            # 設定（CORS 等）
├── controller/                        # REST API
└── dto/                               # API 回傳物件
```

## CORS

允許的前端網址設定在 `application.yml` 的 `app.cors.allowed-origins`，
也可用環境變數 `APP_CORS_ALLOWED_ORIGINS` 覆寫（逗號分隔）。
