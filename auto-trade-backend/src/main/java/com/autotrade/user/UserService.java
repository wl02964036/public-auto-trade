package com.autotrade.user;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.server.ResponseStatusException;

import com.autotrade.auth.AuthProperties;
import com.autotrade.auth.PasswordPolicy;
import com.autotrade.auth.GoogleUser;

@Service
public class UserService {

    static final int MAX_FAILED_LOGINS = 5;
    static final Duration LOCK_DURATION = Duration.ofMinutes(15);

    private final AppUserRepository repository;
    private final AuthProperties authProperties;
    private final PasswordEncoder passwordEncoder;
    private final com.autotrade.mystock.MyStockRepository userStocks;
    /** 帳號不存在時也跑一次 bcrypt，讓回應時間一樣，不讓人從快慢猜出帳號是否存在 */
    private final String dummyHash;

    public UserService(AppUserRepository repository, AuthProperties authProperties, PasswordEncoder passwordEncoder,
            com.autotrade.mystock.MyStockRepository userStocks) {
        this.repository = repository;
        this.userStocks = userStocks;
        this.authProperties = authProperties;
        this.passwordEncoder = passwordEncoder;
        this.dummyHash = passwordEncoder.encode("dummy-password-for-timing");
    }

    /**
     * 角色只由 app.auth.admin-emails 名單決定，而且只認 Google 驗證過的 email：
     * 純帳號密碼的使用者一律是一般會員，避免有人用管理員的 email 註冊冒充。
     */
    private void refreshRole(AppUser user) {
        boolean admin = user.hasGoogle() && authProperties.isAdminEmail(user.getEmail());
        user.setRole(admin ? Role.ADMIN : Role.MEMBER);
    }

    /**
     * Google 登入：第一次登入自動建立帳號，之後更新名稱、頭像與最後登入時間。
     * 角色只由 app.auth.admin-emails 名單決定：名單內 = ADMIN，其餘一律 MEMBER。
     * 每次登入都重新判斷，所以就算有人直接改資料庫，下次登入也會被改回來。
     */
    @Transactional
    public AppUser loginWithGoogle(GoogleUser googleUser) {
        // 只用 Google 帳號 ID 找人，不會因為 email 相同就併到別的帳號（防止帳號被搶）
        AppUser user = repository.findByGoogleSub(googleUser.subject())
                .orElseGet(() -> new AppUser(googleUser.subject(), googleUser.email()));
        user.setEmail(googleUser.email());
        if (user.getDisplayName() == null || user.getDisplayName().isBlank()) {
            user.setDisplayName(googleUser.name());
        }
        user.setPictureUrl(googleUser.pictureUrl());
        user.setLastLoginAt(Instant.now());
        refreshRole(user);
        return repository.save(user);
    }

    // ---------------------------------------------------------------- 帳號密碼

    /** 註冊一般帳號（一律是一般會員） */
    @Transactional
    public AppUser register(String rawUsername, String password, String displayName) {
        String username = check(() -> PasswordPolicy.normalizeUsername(rawUsername));
        check(() -> {
            PasswordPolicy.checkPassword(password, username);
            return null;
        });
        if (repository.existsByUsername(username)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "這個帳號名稱已經有人使用");
        }
        AppUser user = AppUser.withPassword(username, passwordEncoder.encode(password));
        user.setDisplayName(displayName == null || displayName.isBlank() ? username : displayName.trim());
        user.setLastLoginAt(Instant.now());
        refreshRole(user);
        return repository.save(user);
    }

    static final int ADMIN_PASSWORD_LENGTH = 12;

    /** 不存在的帳號名稱的失敗紀錄（只放記憶體，最多 10,000 個名稱） */
    private final java.util.Map<String, java.util.Deque<Instant>> unknownFailures =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** 記一次失敗；回傳 15 分鐘內是否已達 5 次（跟真的帳號一樣鎖住） */
    private boolean unknownUserFailure(String username) {
        if (unknownFailures.size() > 10_000) {
            unknownFailures.clear();
        }
        Instant now = Instant.now();
        java.util.Deque<Instant> times = unknownFailures.computeIfAbsent(username,
                k -> new java.util.concurrent.ConcurrentLinkedDeque<>());
        while (!times.isEmpty() && times.peekFirst().isBefore(now.minus(LOCK_DURATION))) {
            times.pollFirst();
        }
        times.addLast(now);
        return times.size() > MAX_FAILED_LOGINS;
    }

    /** 帳號密碼登入的結果：user 不為 null 代表成功；否則 message 是給使用者看的原因 */
    public record PasswordLogin(AppUser user, String message) {
    }

    /**
     * 帳號密碼登入。連續錯 5 次鎖 15 分鐘。
     * 帳號不存在與密碼錯誤回同一句話，不讓人試出哪些帳號存在。
     * 不用例外表示失敗，因為失敗次數要寫回資料庫（丟例外會讓交易回滾）。
     */
    @Transactional
    public PasswordLogin loginWithPassword(String rawUsername, String password) {
        String username = rawUsername == null ? "" : rawUsername.trim().toLowerCase(java.util.Locale.ROOT);
        String pw = password == null ? "" : password;
        AppUser user = repository.findByUsername(username).filter(AppUser::hasPassword).orElse(null);
        if (user == null) {
            passwordEncoder.matches(pw, dummyHash);
            // 不存在的帳號也要像存在的帳號一樣「錯 5 次就鎖」，回應才不會洩漏哪些帳號存在
            return new PasswordLogin(null, unknownUserFailure(username) ? "嘗試次數過多，請 15 分鐘後再試" : "帳號或密碼錯誤");
        }
        Instant now = Instant.now();
        if (user.getLockedUntil() != null && user.getLockedUntil().isAfter(now)) {
            return new PasswordLogin(null, "嘗試次數過多，請 15 分鐘後再試");
        }
        if (!passwordEncoder.matches(pw, user.getPasswordHash())) {
            int failed = user.getFailedLogins() + 1;
            if (failed >= MAX_FAILED_LOGINS) {
                user.setFailedLogins(0);
                user.setLockedUntil(now.plus(LOCK_DURATION));
                repository.save(user);
                return new PasswordLogin(null, "嘗試次數過多，請 15 分鐘後再試");
            }
            user.setFailedLogins(failed);
            repository.save(user);
            return new PasswordLogin(null, "帳號或密碼錯誤");
        }
        user.setFailedLogins(0);
        user.setLockedUntil(null);
        user.setLastLoginAt(now);
        refreshRole(user);
        return new PasswordLogin(repository.save(user), null);
    }

    /**
     * 建立或變更帳號密碼。
     * 已經有密碼的人要輸入目前密碼；用 Google 登入的這次可以不用（Google 已經確認過身分，這也是「忘記密碼」的方法）。
     */
    @Transactional
    public AppUser setPassword(Long userId, String rawUsername, String currentPassword, String newPassword,
            boolean signedInWithGoogle) {
        AppUser user = getById(userId);
        String username = rawUsername == null || rawUsername.isBlank()
                ? user.getUsername()
                : check(() -> PasswordPolicy.normalizeUsername(rawUsername));
        if (username == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "請設定帳號名稱");
        }
        if (!username.equals(user.getUsername()) && repository.existsByUsername(username)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "這個帳號名稱已經有人使用");
        }
        if (user.hasPassword() && !signedInWithGoogle
                && (currentPassword == null || !passwordEncoder.matches(currentPassword, user.getPasswordHash()))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "目前密碼不正確");
        }
        check(() -> {
            PasswordPolicy.checkPassword(newPassword, username);
            return null;
        });
        // 管理員用帳號密碼登入也有管理權限（公司擋 Google 時要用），所以密碼要更長
        if (user.getRole() == Role.ADMIN && newPassword.length() < ADMIN_PASSWORD_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "管理員密碼至少 " + ADMIN_PASSWORD_LENGTH + " 個字元");
        }
        user.setPassword(username, passwordEncoder.encode(newPassword));
        return repository.save(user);
    }

    /** 移除帳號密碼登入（必須還有 Google 可以登入） */
    @Transactional
    public AppUser removePassword(Long userId) {
        AppUser user = getById(userId);
        if (!user.hasGoogle()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "至少要保留一種登入方式，請先綁定 Google");
        }
        user.clearPassword();
        return repository.save(user);
    }

    // ---------------------------------------------------------------- Google 綁定

    /**
     * 已登入的使用者綁定 Google（綁定一定要在登入狀態下由本人操作，不會依 email 自動合併）。
     * 如果這個 Google 已經是另一個帳號（例如先註冊了帳號密碼、又用 Google 登入過），
     * 本人同時證明了兩邊（目前登入 + Google 憑證），可以選擇合併：把目前的帳號密碼併入 Google 那個帳號，刪除目前帳號。
     *
     * @param merge 使用者確認要合併
     */
    @Transactional
    public AppUser linkGoogle(Long userId, GoogleUser googleUser, boolean merge) {
        AppUser user = getById(userId);
        AppUser other = repository.findByGoogleSub(googleUser.subject()).orElse(null);
        if (other != null && !other.getId().equals(userId)) {
            boolean mergeable = user.hasPassword() && !user.hasGoogle() && !other.hasPassword();
            if (!mergeable) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "這個 Google 帳號已經綁定其他帳號");
            }
            if (!merge) {
                ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                        "這個 Google 帳號已經有另一個帳號（用 Google 登入時建立的），可以把目前的帳號密碼併入那個帳號");
                pd.setProperty("code", "MERGE_AVAILABLE");
                throw new ErrorResponseException(HttpStatus.CONFLICT, pd, null);
            }
            other.setEmail(googleUser.email());
            other.setPictureUrl(googleUser.pictureUrl());
            return mergePasswordInto(other, user);
        }
        if (user.hasGoogle() && !user.getGoogleSub().equals(googleUser.subject())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "已經綁定另一個 Google 帳號，請先解除綁定");
        }
        user.linkGoogle(googleUser.subject(), googleUser.email());
        user.setPictureUrl(googleUser.pictureUrl());
        refreshRole(user);
        return repository.save(user);
    }

    /** 合併結果：user 不為 null 代表成功；否則 message 是原因（失敗次數要寫回資料庫，所以不用例外） */
    public record MergeResult(AppUser user, String message) {
    }

    /**
     * 把另一個「只有帳號密碼」的帳號併入目前帳號：輸入那個帳號的帳號密碼證明是本人。
     * 合併後那個帳號會刪除，之後用那組帳號密碼登入的就是目前帳號。
     */
    @Transactional
    public MergeResult mergePasswordAccount(Long userId, String username, String password) {
        AppUser target = getById(userId);
        if (target.hasPassword()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "目前帳號已經有帳號密碼，不能再併入另一組");
        }
        PasswordLogin login = loginWithPassword(username, password);
        if (login.user() == null) {
            return new MergeResult(null, login.message());
        }
        AppUser source = login.user();
        if (source.getId().equals(userId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "這就是目前的帳號");
        }
        if (source.hasGoogle()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "那個帳號已經綁定其他 Google 帳號，無法合併");
        }
        return new MergeResult(mergePasswordInto(target, source), null);
    }

    private AppUser mergePasswordInto(AppUser target, AppUser source) {
        String username = source.getUsername();
        String hash = source.getPasswordHash();
        if (target.getDisplayName() == null || target.getDisplayName().isBlank()) {
            target.setDisplayName(source.getDisplayName());
        }
        // 自選股搬到目標帳號（刪除帳號會連帶刪除自選股）
        userStocks.moveAll(source.getId(), target.getId());
        // 先刪掉來源帳號，帳號名稱才能搬過去（帳號名稱不能重複）
        repository.delete(source);
        repository.flush();
        target.setPassword(username, hash);
        target.setLastLoginAt(Instant.now());
        refreshRole(target);
        return repository.save(target);
    }

    /** 解除 Google 綁定（必須還有帳號密碼可以登入；管理員身分會跟著取消） */
    @Transactional
    public AppUser unlinkGoogle(Long userId) {
        AppUser user = getById(userId);
        if (!user.hasPassword()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "至少要保留一種登入方式，請先建立帳號密碼");
        }
        user.unlinkGoogle();
        refreshRole(user);
        return repository.save(user);
    }

    private static <T> T check(java.util.function.Supplier<T> rule) {
        try {
            return rule.get();
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    /** 轉成回傳給前端的格式 */
    public UserResponse toResponse(AppUser user) {
        return UserResponse.from(user);
    }

    @Transactional(readOnly = true)
    public AppUser getById(Long id) {
        return repository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "使用者不存在"));
    }

    @Transactional(readOnly = true)
    public List<AppUser> listAll() {
        // AI 帳戶不是真的使用者，不列在使用者清單
        return repository.findAllByOrderByCreatedAtAsc().stream().filter(u -> !u.isAiAccount()).toList();
    }
}
