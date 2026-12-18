package com.nhom6.motofix.controller;

import com.nhom6.motofix.dto.request.ForgotPasswordRequest;
import com.nhom6.motofix.dto.request.GoogleAuthRequest;
import com.nhom6.motofix.dto.request.GoogleCompleteRegistrationRequest;
import com.nhom6.motofix.dto.request.GoogleLinkAccountRequest;
import com.nhom6.motofix.dto.request.LoginRequest;
import com.nhom6.motofix.dto.request.RegisterRequest;
import com.nhom6.motofix.dto.request.ResetPasswordRequest;
import com.nhom6.motofix.dto.request.ResetPasswordWithTokenRequest;
import com.nhom6.motofix.dto.respond.GoogleAuthResponse;
import com.nhom6.motofix.dto.respond.LoginResponse;
import com.nhom6.motofix.dto.respond.MessageResponse;
import com.nhom6.motofix.dto.respond.RegisterResponse;
import com.nhom6.motofix.entity.User;
import com.nhom6.motofix.exception.ConflictException;
import com.nhom6.motofix.exception.UnauthorizedException;
import com.nhom6.motofix.security.JwtService;
import com.nhom6.motofix.service.AuthService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.time.Instant;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {
    private static final String REFRESH_COOKIE = "motofix_refresh";
    private final AuthService authService;

    @Value("${auth.refresh.cookie.secure}")
    private boolean secureCookie;

    @Value("${auth.refresh.cookie.same-site}")
    private String sameSite;

    @jakarta.annotation.PostConstruct
    void validateCookieConfiguration() {
        if (!"Lax".equals(sameSite) && !"Strict".equals(sameSite) && !"None".equals(sameSite)) {
            throw new IllegalArgumentException("auth.refresh.cookie.same-site must be Lax, Strict or None");
        }
        if (!secureCookie && "None".equals(sameSite)) {
            throw new IllegalArgumentException("SameSite=None requires a Secure refresh cookie");
        }
    }

    @PostMapping("/register")
    public ResponseEntity<RegisterResponse> register(
            @Valid @RequestBody RegisterRequest request
    ) {
        RegisterResponse response = authService.register(request);
        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(response);
    }

    @PostMapping("/login")
    public ResponseEntity<LoginResponse<LoginResponse.UserInfo>> login(
            @Valid @RequestBody LoginRequest request
    ) {
        return tokenResponse(authService.login(request));
    }

    @PostMapping("/google")
    public ResponseEntity<GoogleAuthResponse> googleAuth(
            @Valid @RequestBody GoogleAuthRequest request
    ) {
        return googleOutcomeResponse(authService.authenticateWithGoogle(request.idToken()));
    }

    @PostMapping("/google/complete")
    public ResponseEntity<LoginResponse<LoginResponse.UserInfo>> completeGoogleRegistration(
            @Valid @RequestBody GoogleCompleteRegistrationRequest request
    ) {
        return tokenResponse(authService.completeGoogleRegistration(request));
    }

    @PostMapping("/google/link")
    public ResponseEntity<LoginResponse<LoginResponse.UserInfo>> linkGoogleAccount(
            @Valid @RequestBody GoogleLinkAccountRequest request
    ) {
        return tokenResponse(authService.linkGoogleAccount(request));
    }

    private ResponseEntity<GoogleAuthResponse> googleOutcomeResponse(AuthService.GoogleAuthOutcome outcome) {
        if (outcome.status() == AuthService.GoogleAuthStatus.AUTHENTICATED && outcome.tokens() != null) {
            AuthService.Tokens tokens = outcome.tokens();
            Duration remaining = Duration.between(Instant.now(), tokens.refresh().expiresAt());
            ResponseCookie cookie = refreshCookie(tokens.refresh().value(),
                    remaining.isNegative() ? Duration.ZERO : remaining);
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                    .header(HttpHeaders.SET_COOKIE, cookie.toString())
                    .body(new GoogleAuthResponse(
                            outcome.status().name(),
                            tokens.response().accessToken(),
                            tokens.response().tokenType(),
                            tokens.response().user(),
                            null,
                            null
                    ));
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new GoogleAuthResponse(
                        outcome.status().name(),
                        null,
                        null,
                        null,
                        outcome.googleProfile(),
                        outcome.message()
                ));
    }

    @PostMapping("/refresh")
    public ResponseEntity<LoginResponse<LoginResponse.UserInfo>> refresh(
            @CookieValue(name = REFRESH_COOKIE, required = false) String refreshToken
    ) {
        AuthService.RefreshResult result = authService.refresh(refreshToken);
        return switch (result.status()) {
            case ROTATED -> tokenResponse(result.tokens());
            case INVALID -> throw new UnauthorizedException("Invalid or expired refresh token");
            case CONCURRENT -> throw new ConflictException("Refresh already rotated by another request");
        };
    }

    private ResponseEntity<LoginResponse<LoginResponse.UserInfo>> tokenResponse(AuthService.Tokens tokens) {
        Duration remaining = Duration.between(Instant.now(), tokens.refresh().expiresAt());
        ResponseCookie cookie = refreshCookie(tokens.refresh().value(),
                remaining.isNegative() ? Duration.ZERO : remaining);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.SET_COOKIE, cookie.toString())
                .body(tokens.response());
    }

    private ResponseCookie refreshCookie(String value, Duration maxAge) {
        return ResponseCookie.from(REFRESH_COOKIE, value).httpOnly(true).secure(secureCookie)
                .sameSite(sameSite).path("/api/auth").maxAge(maxAge).build();
    }

    /**
     * API 1: Đăng xuất.
     * POST /api/auth/logout
     */
    @PostMapping("/logout")
    public ResponseEntity<MessageResponse> logout(
            Authentication authentication,
            @CookieValue(name = REFRESH_COOKIE, required = false) String refreshToken
    ) {
        JwtService.Access access = authentication != null && authentication.getDetails() instanceof JwtService.Access jwt
                ? jwt : null;
        MessageResponse result = authService.logout(access, refreshToken);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.SET_COOKIE, refreshCookie("", Duration.ZERO).toString()).body(result);
    }

    /**
     * API: Quên mật khẩu qua email từ trang login.
     * POST /api/auth/forgot-password
     */
    @PostMapping("/forgot-password")
    public ResponseEntity<MessageResponse> forgotPassword(
            @Valid @RequestBody ForgotPasswordRequest request
    ) {
        return ResponseEntity.ok(authService.forgotPassword(request));
    }

    /**
     * API: Đặt lại mật khẩu bằng reset token nhận từ email.
     * POST /api/auth/reset-password-with-token
     */
    @PostMapping("/reset-password-with-token")
    public ResponseEntity<MessageResponse> resetPasswordWithToken(
            @Valid @RequestBody ResetPasswordWithTokenRequest request
    ) {
        return ResponseEntity.ok(authService.resetPasswordWithToken(request));
    }

    /**
     * API 2: Đổi mật khẩu trong phiên (đã đăng nhập).
     * POST /api/auth/reset-password
     */
    @PostMapping("/reset-password")
    public ResponseEntity<MessageResponse> resetPassword(
            @AuthenticationPrincipal User user,
            @Valid @RequestBody ResetPasswordRequest request
    ) {
        return ResponseEntity.ok(authService.resetPassword(user, request));
    }
}
