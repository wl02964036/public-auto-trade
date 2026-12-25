// 正式環境設定（ng build 預設使用）
// 部署到 GitHub Pages 後，前端與後端不同網域，需填入後端的完整網址，例如 https://your-backend.example.com
export const environment = {
  production: true,
  apiBaseUrl: 'https://auto-trade-backend-38ho.onrender.com',
  // Google OAuth 用戶端 ID（公開資訊，不是秘密）
  googleClientId: '218372562989-jqnnqkg91or6c81mmrv8iqfvp3p6nlgb.apps.googleusercontent.com',
};
