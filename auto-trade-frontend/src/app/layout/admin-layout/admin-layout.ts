import { Component, ElementRef, computed, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { NavigationEnd, Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { filter, map } from 'rxjs';

import { ROLE_LABELS, loginIdOf, nameOf } from '../../core/auth/auth.model';
import { AuthService } from '../../core/auth/auth.service';
import { PwaService } from '../../core/pwa/pwa.service';
import { NAV_SECTIONS, NavSection } from '../../core/navigation/nav.config';
import { Icon } from '../../shared/icon/icon';
import { ChatDock } from '../../shared/chat-dock/chat-dock';
import { UserAvatar } from '../../shared/user-avatar/user-avatar';

const COLLAPSED_KEY = 'auto-trade.sidebar-collapsed';

/** 不屬於任何主分類的頁面標題 */
const STANDALONE_TITLES: Record<string, string> = {
  login: '登入',
  guide: '使用說明',
};

/**
 * 管理後台外框
 * - 電腦版 (>= 768px)：左側主分類選單，可收合成只剩圖示
 * - 手機版 (< 768px)：底部導覽列放主分類，子分類以頁籤顯示在上方
 * - 選單會依登入者的角色隱藏沒有權限的項目
 */
@Component({
  selector: 'app-admin-layout',
  imports: [RouterOutlet, RouterLink, RouterLinkActive, Icon, UserAvatar, ChatDock],
  templateUrl: './admin-layout.html',
  styleUrl: './admin-layout.scss',
  host: {
    '(document:click)': 'onDocumentClick($event)',
    '(document:keydown.escape)': 'menuOpen.set(false)',
  },
})
export class AdminLayout {
  private readonly router = inject(Router);
  private readonly host = inject(ElementRef<HTMLElement>);
  protected readonly auth = inject(AuthService);
  protected readonly pwa = inject(PwaService);
  protected readonly roleLabels = ROLE_LABELS;
  protected readonly nameOf = nameOf;
  protected readonly loginIdOf = loginIdOf;

  protected readonly collapsed = signal(readCollapsed());
  protected readonly menuOpen = signal(false);

  private readonly url = toSignal(
    this.router.events.pipe(
      filter((e): e is NavigationEnd => e instanceof NavigationEnd),
      map((e) => e.urlAfterRedirects),
    ),
    { initialValue: this.router.url },
  );

  /** 目前角色看得到的所有分類（子分類也一併過濾） */
  private readonly visible = computed<NavSection[]>(() => {
    const role = this.auth.role(); // 角色改變時重新計算
    return NAV_SECTIONS.filter(
      (s) => this.auth.hasRole(s.minRole) && !(role && s.hideFor?.includes(role)),
    ).map((s) => ({
      ...s,
      children: s.children.filter((c) => this.auth.hasRole(c.minRole)),
    }));
  });

  /** 主選單（左側／底部） */
  protected readonly sections = computed(() =>
    this.visible().filter((s) => (s.placement ?? 'main') === 'main'),
  );

  /** 收在頭像選單裡的分類（設定、管理） */
  protected readonly accountSections = computed(() =>
    this.visible().filter((s) => s.placement === 'account'),
  );

  private readonly firstSegment = computed(() => this.url().split(/[/?#]/)[1] ?? '');

  /** 目前所在的主分類（依網址第一段判斷） */
  protected readonly activeSection = computed(() =>
    this.visible().find((s) => s.key === this.firstSegment()),
  );

  protected readonly onLoginPage = computed(() => this.firstSegment() === 'login');

  /** AI 對話浮動圖標：管理員才有，在對話頁本身不顯示 */
  protected readonly showChatDock = computed(
    () => this.auth.isAdmin() && !this.url().startsWith('/analyst/chat'),
  );

  protected readonly pageTitle = computed(
    () => this.activeSection()?.label ?? STANDALONE_TITLES[this.firstSegment()] ?? '',
  );

  /** 子分類只有一個時不顯示頁籤 */
  protected readonly tabs = computed(() => {
    const children = this.activeSection()?.children ?? [];
    return children.length > 1 ? children : [];
  });

  toggleCollapsed(): void {
    this.collapsed.update((v) => !v);
    try {
      localStorage.setItem(COLLAPSED_KEY, String(this.collapsed()));
    } catch {
      // 無痕模式等情況下 localStorage 可能無法使用，忽略即可
    }
  }

  logout(): void {
    this.menuOpen.set(false);
    this.auth.logout();
  }

  /** 點選單以外的地方時關閉使用者選單 */
  onDocumentClick(event: MouseEvent): void {
    const menu = (this.host.nativeElement as HTMLElement).querySelector('.user-menu');
    if (this.menuOpen() && menu && !menu.contains(event.target as Node)) {
      this.menuOpen.set(false);
    }
  }
}

function readCollapsed(): boolean {
  try {
    return localStorage.getItem(COLLAPSED_KEY) === 'true';
  } catch {
    return false;
  }
}
