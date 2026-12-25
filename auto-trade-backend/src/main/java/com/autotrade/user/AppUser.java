package com.autotrade.user;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** 對應資料表 app_user（由 Flyway V2 建立） */
@Entity
@Table(name = "app_user")
public class AppUser {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Google 帳號的唯一 ID；沒綁 Google 為 null */
    @Column(name = "google_sub", unique = true)
    private String googleSub;

    /** Google 驗證過的 email（管理員身分只看它）；沒綁 Google 為 null */
    @Column
    private String email;

    /** 一般帳號名稱（小寫）；沒設定帳號密碼為 null */
    @Column
    private String username;

    @Column(name = "password_hash")
    private String passwordHash;

    @Column(name = "password_updated_at")
    private Instant passwordUpdatedAt;

    @Column(name = "failed_logins", nullable = false)
    private int failedLogins;

    @Column(name = "locked_until")
    private Instant lockedUntil;

    @Column(name = "display_name")
    private String displayName;

    @Column(name = "picture_url")
    private String pictureUrl;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Role role = Role.MEMBER;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "last_login_at")
    private Instant lastLoginAt;

    /** AI 帳戶（模擬帳戶）的擁有者；一般使用者是 null。AI 帳戶由 SimService 建立，不能登入 */
    @Column(name = "ai_owner_id", insertable = false, updatable = false)
    private Long aiOwnerId;

    protected AppUser() {
    }

    public AppUser(String googleSub, String email) {
        this.googleSub = googleSub;
        this.email = email;
    }

    /** 以帳號密碼註冊 */
    public static AppUser withPassword(String username, String passwordHash) {
        AppUser user = new AppUser(null, null);
        user.setPassword(username, passwordHash);
        return user;
    }

    public void setPassword(String username, String passwordHash) {
        this.username = username;
        this.passwordHash = passwordHash;
        this.passwordUpdatedAt = Instant.now();
        this.failedLogins = 0;
        this.lockedUntil = null;
    }

    public void clearPassword() {
        this.username = null;
        this.passwordHash = null;
        this.passwordUpdatedAt = Instant.now();
    }

    public void linkGoogle(String googleSub, String email) {
        this.googleSub = googleSub;
        this.email = email;
    }

    public void unlinkGoogle() {
        this.googleSub = null;
        this.email = null;
        this.pictureUrl = null;
    }

    public boolean hasPassword() {
        return passwordHash != null && username != null;
    }

    public boolean hasGoogle() {
        return googleSub != null;
    }

    public String getUsername() {
        return username;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public Instant getPasswordUpdatedAt() {
        return passwordUpdatedAt;
    }

    public int getFailedLogins() {
        return failedLogins;
    }

    public void setFailedLogins(int failedLogins) {
        this.failedLogins = failedLogins;
    }

    public Instant getLockedUntil() {
        return lockedUntil;
    }

    public void setLockedUntil(Instant lockedUntil) {
        this.lockedUntil = lockedUntil;
    }

    public boolean isAiAccount() {
        return aiOwnerId != null;
    }

    public Long getId() {
        return id;
    }

    public String getGoogleSub() {
        return googleSub;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    public String getPictureUrl() {
        return pictureUrl;
    }

    public void setPictureUrl(String pictureUrl) {
        this.pictureUrl = pictureUrl;
    }

    public Role getRole() {
        return role;
    }

    public void setRole(Role role) {
        this.role = role;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getLastLoginAt() {
        return lastLoginAt;
    }

    public void setLastLoginAt(Instant lastLoginAt) {
        this.lastLoginAt = lastLoginAt;
    }
}
