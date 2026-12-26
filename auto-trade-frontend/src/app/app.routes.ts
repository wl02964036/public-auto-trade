import { inject } from '@angular/core';
import { Routes } from '@angular/router';

import { AuthService } from './core/auth/auth.service';

import { requireRole } from './core/auth/auth.guards';
import { AdminLayout } from './layout/admin-layout/admin-layout';

const comingSoon = () => import('./pages/coming-soon/coming-soon').then((m) => m.ComingSoon);

/**
 * 建立「尚未實作」的子頁路由
 * @param planned 預計放在這頁的功能（會列在佔位頁上，方便對照規劃）
 */
function placeholder(path: string, title: string, planned: string[] = []) {
  return {
    path,
    title: `${title} | Auto Trade`,
    data: { title, planned },
    loadComponent: comingSoon,
  };
}

export const routes: Routes = [
  {
    path: '',
    component: AdminLayout,
    children: [
      // 首頁：管理員看「今天」，其他人看總覽介紹
      {
        path: '',
        pathMatch: 'full',
        redirectTo: () => (inject(AuthService).isAdmin() ? '/today' : '/dashboard'),
      },
      {
        path: 'today',
        title: '今天 | Auto Trade',
        canActivate: [requireRole('ADMIN')],
        loadComponent: () => import('./pages/today/today').then((m) => m.Today),
      },
      {
        path: 'dashboard',
        title: '總覽 | Auto Trade',
        loadComponent: () => import('./pages/dashboard/dashboard').then((m) => m.Dashboard),
      },
      {
        path: 'login',
        title: '登入 | Auto Trade',
        loadComponent: () => import('./pages/login/login').then((m) => m.Login),
      },
      {
        path: 'guide/finmind',
        title: '如何取得 FinMind Token | Auto Trade',
        loadComponent: () => import('./pages/guide/finmind-guide').then((m) => m.FinmindGuide),
      },
      // 舊網址：今日推薦併進「今天」（推播的連結也是這個）
      { path: 'picks', redirectTo: '/today' },
      {
        path: 'portfolio',
        title: '自選股 | Auto Trade',
        canActivate: [requireRole('MEMBER')],
        loadComponent: () => import('./pages/market/market-watchlist').then((m) => m.MarketWatchlist),
      },
      {
        path: 'market',
        canActivate: [requireRole('MEMBER')],
        children: [
          { path: '', pathMatch: 'full', redirectTo: 'index' },
          {
            path: 'index',
            title: '大盤 | Auto Trade',
            loadComponent: () => import('./pages/market/market-index').then((m) => m.MarketIndex),
          },
          // 個股：總覽、技術、籌碼、基本面同一個家，頁面上方用頁籤切換（股票代號跟著 ?stock= 走）
          {
            path: 'stock',
            children: [
              { path: '', pathMatch: 'full', redirectTo: 'overview' },
              {
                path: 'overview',
                title: '個股總覽 | Auto Trade',
                loadComponent: () => import('./pages/market/market-stock').then((m) => m.MarketStock),
              },
              {
                path: 'technical',
                title: '技術分析 | Auto Trade',
                loadComponent: () =>
                  import('./pages/market/market-technical').then((m) => m.MarketTechnical),
              },
              {
                path: 'chips',
                title: '籌碼 | Auto Trade',
                loadComponent: () => import('./pages/market/market-chips').then((m) => m.MarketChips),
              },
              {
                path: 'fundamental',
                title: '基本面 | Auto Trade',
                loadComponent: () =>
                  import('./pages/market/market-fundamental').then((m) => m.MarketFundamental),
              },
              {
                path: 'dca',
                title: '定期定額回測 | Auto Trade',
                loadComponent: () => import('./pages/market/market-dca').then((m) => m.MarketDca),
              },
            ],
          },
          // 舊網址
          { path: 'overview', redirectTo: 'stock/overview' },
          { path: 'technical', redirectTo: 'stock/technical' },
          { path: 'chips', redirectTo: 'stock/chips' },
          { path: 'fundamental', redirectTo: 'stock/fundamental' },
          {
            path: 'screen',
            title: '選股清單 | Auto Trade',
            canActivate: [requireRole('ADMIN')],
            loadComponent: () => import('./pages/market/market-screen').then((m) => m.MarketScreen),
          },
          {
            path: 'calendar',
            title: '行事曆 | Auto Trade',
            canActivate: [requireRole('ADMIN')],
            loadComponent: () =>
              import('./pages/market-calendar/market-calendar').then((m) => m.MarketCalendar),
          },
          {
            path: 'alerts',
            title: '警示 | Auto Trade',
            loadComponent: () => import('./pages/market/market-alerts').then((m) => m.MarketAlerts),
          },
          { path: 'watchlist', redirectTo: '/portfolio' },
        ],
      },
      {
        path: 'schedules',
        canActivate: [requireRole('ADMIN')],
        children: [
          { path: '', pathMatch: 'full', redirectTo: 'list' },
          {
            path: 'list',
            title: '排程列表 | Auto Trade',
            loadComponent: () => import('./pages/admin-jobs/admin-jobs').then((m) => m.AdminJobs),
          },
          {
            path: 'history',
            title: '執行紀錄 | Auto Trade',
            loadComponent: () =>
              import('./pages/admin-job-runs/admin-job-runs').then((m) => m.AdminJobRuns),
          },
          {
            path: 'watchlist',
            title: '追蹤清單 | Auto Trade',
            loadComponent: () =>
              import('./pages/admin-watchlist/admin-watchlist').then((m) => m.AdminWatchlist),
          },
          {
            path: 'finmind-data',
            title: 'FinMind 資料檢視 | Auto Trade',
            loadComponent: () =>
              import('./pages/admin-finmind-data/admin-finmind-data').then(
                (m) => m.AdminFinmindData,
              ),
          },
          {
            path: 'pack',
            title: '資料包 | Auto Trade',
            loadComponent: () =>
              import('./pages/analyst-pack/analyst-pack').then((m) => m.AnalystPack),
          },
        ],
      },
      {
        path: 'analyst',
        canActivate: [requireRole('ADMIN')],
        children: [
          { path: '', pathMatch: 'full', redirectTo: 'reports' },
          // 舊網址（今日推薦併進今天、選股清單搬到研究、資料包搬到管理）
          { path: 'picks', redirectTo: '/today' },
          { path: 'screen', redirectTo: '/market/screen' },
          { path: 'pack', redirectTo: '/schedules/pack' },
          {
            path: 'reports',
            title: '研究報告 | Auto Trade',
            canActivate: [requireRole('ADMIN')],
            loadComponent: () =>
              import('./pages/analyst-reports/analyst-reports').then((m) => m.AnalystReports),
          },
          {
            path: 'scorecard',
            title: 'AI 成績單 | Auto Trade',
            loadComponent: () =>
              import('./pages/analyst-scorecard/analyst-scorecard').then((m) => m.AnalystScorecard),
          },
          {
            path: 'sim',
            title: 'AI 帳戶 | Auto Trade',
            loadComponent: () =>
              import('./pages/analyst-sim/analyst-sim').then((m) => m.AnalystSim),
          },
          {
            path: 'debate',
            title: '多空辯論 | Auto Trade',
            loadComponent: () =>
              import('./pages/analyst-debate/analyst-debate').then((m) => m.AnalystDebate),
          },
          {
            path: 'chat',
            title: '對話 | Auto Trade',
            loadComponent: () =>
              import('./pages/analyst-chat/analyst-chat').then((m) => m.AnalystChat),
          },
        ],
      },
      {
        path: 'settings',
        canActivate: [requireRole('MEMBER')],
        children: [
          { path: '', pathMatch: 'full', redirectTo: 'account' },
          {
            path: 'account',
            title: '帳號 | Auto Trade',
            loadComponent: () => import('./pages/account/account').then((m) => m.Account),
          },
          {
            path: 'finmind',
            title: 'FinMind Token | Auto Trade',
            loadComponent: () =>
              import('./pages/finmind-settings/finmind-settings').then((m) => m.FinmindSettings),
          },
          {
            path: 'notifications',
            title: '通知 | Auto Trade',
            loadComponent: () =>
              import('./pages/notifications/notifications').then((m) => m.Notifications),
          },
          {
            path: 'users',
            title: '使用者清單 | Auto Trade',
            canActivate: [requireRole('ADMIN')],
            loadComponent: () =>
              import('./pages/admin-users/admin-users').then((m) => m.AdminUsers),
          },
          { ...placeholder('system', '系統'), canActivate: [requireRole('ADMIN')] },
        ],
      },
    ],
  },
  { path: '**', redirectTo: '' },
];
