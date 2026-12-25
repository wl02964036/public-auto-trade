package com.autotrade.auth;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.autotrade.auth.AuthController.LoginResponse;
import com.autotrade.user.AppUser;
import com.autotrade.user.UserService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 登入方式管理（已登入的本人）：建立／變更帳號密碼、綁定／解除 Google。
 * 每次變更都回傳新的登入憑證，因為角色可能改變（例如解除 Google 後就不再是管理員）。
 */
@RestController
@RequestMapping("/api/me")
public class AccountController {

    private final UserService userService;
    private final JwtTokenService tokenService;
    private final GoogleIdTokenVerifier googleVerifier;
    private final LoginThrottle throttle;

    public AccountController(UserService userService, JwtTokenService tokenService,
            GoogleIdTokenVerifier googleVerifier, LoginThrottle throttle) {
        this.userService = userService;
        this.tokenService = tokenService;
        this.googleVerifier = googleVerifier;
        this.throttle = throttle;
    }

    /** 建立或變更帳號密碼 */
    @PutMapping("/password")
    public LoginResponse setPassword(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody SetPasswordRequest request) {
        boolean viaGoogle = "google".equals(jwt.getClaimAsString(JwtTokenService.METHOD_CLAIM));
        AppUser user = userService.setPassword(userId(jwt), request.username(), request.currentPassword(),
                request.newPassword(), viaGoogle);
        return respond(user, jwt);
    }

    @DeleteMapping("/password")
    public LoginResponse removePassword(@AuthenticationPrincipal Jwt jwt) {
        return respond(userService.removePassword(userId(jwt)), jwt);
    }

    /** 綁定 Google：前端用 Google 按鈕取得 credential 後送過來 */
    @PostMapping("/google")
    public LoginResponse linkGoogle(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody LinkGoogleRequest request) {
        GoogleUser google = googleVerifier.verify(request.credential());
        AppUser user = userService.linkGoogle(userId(jwt), google, Boolean.TRUE.equals(request.merge()));
        // 合併後可能變成另一個帳號（Google 那個），用 Google 剛驗證過的身分發新憑證
        JwtTokenService.IssuedToken issued = tokenService.issue(user, "google");
        return new LoginResponse(issued.token(), issued.expiresAt(), userService.toResponse(user));
    }

    /** 把另一個只有帳號密碼的帳號併入目前帳號（輸入那個帳號的帳號密碼） */
    @PostMapping("/merge")
    public LoginResponse mergePasswordAccount(@AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody MergeRequest request, jakarta.servlet.http.HttpServletRequest http) {
        // 跟登入一樣限制同一個 IP 的失敗次數（不然可以拿合併來猜密碼）
        String ip = ClientIp.of(http);
        if (throttle.tooManyFailures(ip)) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.TOO_MANY_REQUESTS, "嘗試次數過多，請 15 分鐘後再試");
        }
        UserService.MergeResult result = userService.mergePasswordAccount(userId(jwt), request.username(),
                request.password());
        if (result.user() == null) {
            throttle.recordFailure(ip);
            // 400 而不是 401：401 會讓前端以為登入過期而登出
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.BAD_REQUEST, result.message());
        }
        return respond(result.user(), jwt);
    }

    @DeleteMapping("/google")
    public LoginResponse unlinkGoogle(@AuthenticationPrincipal Jwt jwt) {
        return respond(userService.unlinkGoogle(userId(jwt)), jwt);
    }

    /** 綁定時 Google 憑證無效：回 400（不能回 401，前端收到 401 會當成登入過期而登出） */
    @org.springframework.web.bind.annotation.ExceptionHandler(InvalidGoogleTokenException.class)
    @org.springframework.web.bind.annotation.ResponseStatus(org.springframework.http.HttpStatus.BAD_REQUEST)
    public AuthController.ErrorResponse handleInvalidGoogle(InvalidGoogleTokenException e) {
        return new AuthController.ErrorResponse(e.getMessage());
    }

    private static Long userId(Jwt jwt) {
        return Long.valueOf(jwt.getSubject());
    }

    private LoginResponse respond(AppUser user, Jwt jwt) {
        String method = jwt.getClaimAsString(JwtTokenService.METHOD_CLAIM);
        JwtTokenService.IssuedToken issued = tokenService.issue(user, method == null ? "google" : method);
        return new LoginResponse(issued.token(), issued.expiresAt(), userService.toResponse(user));
    }

    public record SetPasswordRequest(@Size(max = 64) String username, @Size(max = 200) String currentPassword,
            @NotBlank @Size(max = 200) String newPassword) {
    }

    public record LinkGoogleRequest(@NotBlank String credential, Boolean merge) {
    }

    public record MergeRequest(@NotBlank @Size(max = 64) String username, @NotBlank @Size(max = 200) String password) {
    }
}
