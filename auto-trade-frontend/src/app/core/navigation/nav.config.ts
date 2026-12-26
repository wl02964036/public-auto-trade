import { IconName } from '../../shared/icon/icon';
import { Role } from '../auth/auth.model';

/** 子分類：電腦版與手機版都顯示在頁面上方的頁籤 */
export interface NavChild {
  label: string;
  path: string;
  /** 需要的最低角色；沒寫代表訪客也能看 */
  minRole?: Role;
}

/** 主分類：電腦版顯示在左側選單，手機版顯示在底部導覽列 */
export interface NavSection {
  key: string;
  label: string;
  /** 手機底部導覽列空間小，可給較短的名稱 */
  shortLabel?: string;
  icon: IconName;
  path: string;
  /** 需要的最低角色；沒寫代表訪客也能看 */
  minRole?: Role;
  /** 這些角色不顯示（例如管理員有「今天」，就不顯示給一般人的「總覽」） */
  hideFor?: Role[];
  /** main = 主選單（左側／底部）；account = 收在右上角頭像選單裡（設定、管理） */
  placement?: 'main' | 'account';
  children: NavChild[];
}

/**
 * 整個後台的選單結構都在這裡維護。
 * 新增頁面時：1. 在這裡加 child  2. 在 app.routes.ts 加對應路由（需要權限的頁面記得加 canActivate）
 *
 * 權限：訪客（未登入，只看總覽介紹）< MEMBER（一般會員）< ADMIN（管理員，只有站長一人）
 * minRole 只控制選單顯示與畫面導向，真正的權限檢查在後端
 *
 * 主選單依「要做的事」分四類：今天（打開就知道要做什麼）、我的、研究、AI；
 * 設定與管理（排程、資料）平常用不到，收在頭像選單。
 */
export const NAV_SECTIONS: NavSection[] = [
  {
    key: 'today',
    label: '今天',
    icon: 'today',
    path: '/today',
    minRole: 'ADMIN',
    children: [{ label: '今天', path: '/today' }],
  },
  {
    key: 'dashboard',
    label: '總覽',
    icon: 'dashboard',
    path: '/dashboard',
    hideFor: ['ADMIN'],
    children: [{ label: '總覽', path: '/dashboard' }],
  },
  {
    key: 'portfolio',
    label: '我的',
    icon: 'portfolio',
    path: '/portfolio',
    minRole: 'MEMBER',
    children: [{ label: '自選股', path: '/portfolio' }],
  },
  {
    key: 'market',
    label: '研究',
    icon: 'market',
    path: '/market',
    minRole: 'MEMBER',
    children: [
      { label: '大盤', path: '/market/index' },
      { label: '個股', path: '/market/stock' },
      { label: '選股清單', path: '/market/screen', minRole: 'ADMIN' },
      { label: '行事曆', path: '/market/calendar', minRole: 'ADMIN' },
      { label: '警示', path: '/market/alerts' },
    ],
  },
  {
    key: 'analyst',
    label: 'AI',
    icon: 'analyst',
    path: '/analyst',
    // 要看資料庫裡管理員 token 收集的資料，目前只開放管理員
    minRole: 'ADMIN',
    children: [
      { label: '研究報告', path: '/analyst/reports' },
      { label: '成績單', path: '/analyst/scorecard' },
      { label: 'AI 帳戶', path: '/analyst/sim' },
      { label: '多空辯論', path: '/analyst/debate' },
      { label: '對話', path: '/analyst/chat' },
    ],
  },
  {
    key: 'schedules',
    label: '管理',
    icon: 'schedule',
    path: '/schedules',
    minRole: 'ADMIN',
    placement: 'account',
    children: [
      { label: '排程列表', path: '/schedules/list' },
      { label: '執行紀錄', path: '/schedules/history' },
      { label: '追蹤清單', path: '/schedules/watchlist' },
      { label: '資料檢視', path: '/schedules/finmind-data' },
      { label: '資料包', path: '/schedules/pack' },
    ],
  },
  {
    key: 'settings',
    label: '設定',
    icon: 'settings',
    path: '/settings',
    minRole: 'MEMBER',
    placement: 'account',
    children: [
      { label: '帳號', path: '/settings/account', minRole: 'MEMBER' },
      { label: '通知', path: '/settings/notifications', minRole: 'MEMBER' },
      { label: 'FinMind Token', path: '/settings/finmind', minRole: 'MEMBER' },
      { label: '使用者清單', path: '/settings/users', minRole: 'ADMIN' },
      { label: '系統', path: '/settings/system', minRole: 'ADMIN' },
    ],
  },
];
