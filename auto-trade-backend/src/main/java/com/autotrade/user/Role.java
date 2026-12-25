package com.autotrade.user;

/**
 * 角色。未登入的訪客沒有角色。
 * MEMBER：一般會員（任何人用 Google 登入後就是）
 * ADMIN：管理員，只有 app.auth.admin-emails 名單內的帳號（目前只有站長一人），網頁上無法新增
 */
public enum Role {
    MEMBER,
    ADMIN
}
