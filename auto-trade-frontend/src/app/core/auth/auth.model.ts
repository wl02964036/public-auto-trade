/** 角色：未登入的訪客沒有角色 */
export type Role = 'MEMBER' | 'ADMIN';

export const ROLE_LABELS: Record<Role, string> = {
  MEMBER: '一般會員',
  ADMIN: '管理員',
};

/** 對應後端 UserResponse */
export interface AppUser {
  id: number;
  /** Google 驗證過的 email；沒綁 Google 為 null */
  email: string | null;
  /** 一般帳號名稱；沒設定帳號密碼為 null */
  username: string | null;
  displayName: string | null;
  pictureUrl: string | null;
  role: Role;
  /** 可以用帳號密碼登入 */
  hasPassword: boolean;
  /** 可以用 Google 登入 */
  googleLinked: boolean;
  createdAt: string;
  lastLoginAt: string | null;
}

/** 顯示用名稱：暱稱 → email → 帳號 */
export function nameOf(u: Pick<AppUser, 'displayName' | 'email' | 'username'>): string {
  return u.displayName || u.email || u.username || '使用者';
}

/** 顯示用的登入識別：email 或 @帳號 */
export function loginIdOf(u: Pick<AppUser, 'email' | 'username'>): string {
  return u.email ?? (u.username ? `@${u.username}` : '');
}

/** 對應後端登入相關 API 的回傳 */
export interface LoginResponse {
  token: string;
  expiresAt: string;
  user: AppUser;
}

/** 存在瀏覽器裡的登入狀態 */
export interface AuthSession {
  token: string;
  expiresAt: string;
  user: AppUser;
}

/** 角色高低：ADMIN 可以使用 MEMBER 的所有功能 */
export function roleSatisfies(role: Role | null | undefined, required: Role | undefined): boolean {
  if (!required) return true;
  if (!role) return false;
  return required === 'MEMBER' || role === 'ADMIN';
}
