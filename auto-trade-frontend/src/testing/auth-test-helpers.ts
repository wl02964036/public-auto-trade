import { AppUser, AuthSession, Role } from '../app/core/auth/auth.model';

/** 測試用：在 AuthService 建立前先把登入狀態寫進 localStorage */
export function seedSession(role: Role | null): AppUser | null {
  localStorage.clear();
  if (!role) return null;
  const user: AppUser = {
    id: role === 'ADMIN' ? 1 : 2,
    email: role === 'ADMIN' ? 'admin@example.com' : 'member@example.com',
    username: null,
    hasPassword: false,
    googleLinked: true,
    displayName: role === 'ADMIN' ? 'Admin' : 'Member',
    pictureUrl: null,
    role,
    createdAt: '2026-01-01T00:00:00Z',
    lastLoginAt: '2026-01-01T00:00:00Z',
  };
  const session: AuthSession = {
    token: `token-${role}`,
    expiresAt: new Date(Date.now() + 60 * 60 * 1000).toISOString(),
    user,
  };
  localStorage.setItem('auto-trade.session', JSON.stringify(session));
  return user;
}
