package com.autotrade.auth;

import java.time.Instant;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import com.autotrade.user.AppUser;
import com.autotrade.user.UserResponse;
import com.autotrade.user.UserService;

import jakarta.validation.Valid;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@RestController
@RequestMapping("/api")
public class AuthController {

    private final GoogleIdTokenVerifier googleVerifier;
    private final UserService userService;
    private final JwtTokenService tokenService;
    private final LoginThrottle throttle;

    public AuthController(GoogleIdTokenVerifier googleVerifier, UserService userService, JwtTokenService tokenService,
            LoginThrottle throttle) {
        this.googleVerifier = googleVerifier;
        this.userService = userService;
        this.tokenService = tokenService;
        this.throttle = throttle;
    }

    /**
     * 前端把 Google 給的 credential 傳過來，驗證成功後回傳我們自己的登入憑證。
     */
    @PostMapping("/auth/google")
    public LoginResponse loginWithGoogle(@Valid @RequestBody GoogleLoginRequest request) {
        GoogleUser googleUser = googleVerifier.verify(request.credential());
        AppUser user = userService.loginWithGoogle(googleUser);
        return respond(user, "google");
    }

    /** 帳號密碼登入 */
    @PostMapping("/auth/login")
    public LoginResponse loginWithPassword(@Valid @RequestBody PasswordLoginRequest request,
            HttpServletRequest http) {
        String ip = ClientIp.of(http);
        if (throttle.tooManyFailures(ip)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "嘗試次數過多，請 15 分鐘後再試");
        }
        UserService.PasswordLogin result = userService.loginWithPassword(request.username(), request.password());
        if (result.user() == null) {
            throttle.recordFailure(ip);
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, result.message());
        }
        return respond(result.user(), "password");
    }

    /** 註冊一般帳號（帳號名稱 + 密碼），成功後直接登入 */
    @PostMapping("/auth/register")
    @ResponseStatus(HttpStatus.CREATED)
    public LoginResponse register(@Valid @RequestBody RegisterRequest request, HttpServletRequest http) {
        String ip = ClientIp.of(http);
        if (throttle.tooManyRegistrations(ip)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "註冊次數過多，請稍後再試");
        }
        AppUser user = userService.register(request.username(), request.password(), request.displayName());
        throttle.recordRegistration(ip);
        return respond(user, "password");
    }

    private LoginResponse respond(AppUser user, String method) {
        JwtTokenService.IssuedToken issued = tokenService.issue(user, method);
        return new LoginResponse(issued.token(), issued.expiresAt(), userService.toResponse(user));
    }

    /** 目前登入的使用者 */
    @GetMapping("/me")
    public UserResponse me(@AuthenticationPrincipal Jwt jwt) {
        return userService.toResponse(userService.getById(Long.valueOf(jwt.getSubject())));
    }

    @ExceptionHandler(InvalidGoogleTokenException.class)
    @ResponseStatus(HttpStatus.UNAUTHORIZED)
    public ErrorResponse handleInvalidToken(InvalidGoogleTokenException e) {
        return new ErrorResponse(e.getMessage());
    }

    public record GoogleLoginRequest(@NotBlank String credential) {
    }

    public record PasswordLoginRequest(@NotBlank @Size(max = 64) String username,
            @NotBlank @Size(max = 200) String password) {
    }

    public record RegisterRequest(@NotBlank @Size(max = 64) String username, @NotBlank @Size(max = 200) String password,
            @Size(max = 50) String displayName) {
    }

    public record LoginResponse(String token, Instant expiresAt, UserResponse user) {
    }

    public record ErrorResponse(String message) {
    }
}
