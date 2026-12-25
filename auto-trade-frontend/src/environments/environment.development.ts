// 開發環境設定（ng serve 使用）
// apiBaseUrl 留空：請求會打到 /api/...，再由 proxy.conf.json 轉發到 http://localhost:8080
export const environment = {
  production: false,
  apiBaseUrl: '',
  // Google OAuth 用戶端 ID（公開資訊，不是秘密）
  googleClientId: '218372562989-jqnnqkg91or6c81mmrv8iqfvp3p6nlgb.apps.googleusercontent.com',
};
