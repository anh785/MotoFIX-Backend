package com.nhom6.motofix.controller;

import com.nhom6.motofix.dto.request.GoogleAuthRequest;
import com.nhom6.motofix.dto.request.GoogleCompleteRegistrationRequest;
import com.nhom6.motofix.dto.request.GoogleLinkAccountRequest;
import com.nhom6.motofix.dto.request.LoginRequest;
import com.nhom6.motofix.dto.request.MobileLogoutRequest;
import com.nhom6.motofix.dto.request.MobileRefreshRequest;
import com.nhom6.motofix.dto.respond.MessageResponse;
import com.nhom6.motofix.dto.respond.MobileGoogleAuthResponse;
import com.nhom6.motofix.dto.respond.MobileLoginResponse;
import com.nhom6.motofix.exception.ConflictException;
import com.nhom6.motofix.exception.UnauthorizedException;
import com.nhom6.motofix.security.JwtService;
import com.nhom6.motofix.service.AuthService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Additive authentication adapter for native Mobile clients storing refresh tokens
 * in hardware-backed SecureStore (Keystore / Keychain) instead of browser cookies.
 *
 * Delegates 100% of authentication, rotation, overlap 409, replay revocation, and
 * active-booking logout checks to AuthService without altering Web /api/auth/* contracts.
 */
@RestController
@RequestMapping("/api/mobile/auth")
@RequiredArgsConstructor
public class MobileAuthController {
    private final AuthService authService;

    @PostMapping("/login")
    public ResponseEntity<MobileLoginResponse> login(@Valid @RequestBody LoginRequest request) {
        return toMobileResponse(authService.login(request));
    }

    @PostMapping("/google")
    public ResponseEntity<MobileGoogleAuthResponse> googleAuth(@Valid @RequestBody GoogleAuthRequest request) {
        AuthService.GoogleAuthOutcome outcome = authService.authenticateWithGoogle(request.idToken());
        if (outcome.status() == AuthService.GoogleAuthStatus.AUTHENTICATED && outcome.tokens() != null) {
            AuthService.Tokens tokens = outcome.tokens();
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .body(new MobileGoogleAuthResponse(
                            outcome.status().name(),
                            tokens.response().accessToken(),
                            tokens.response().tokenType(),
                            tokens.refresh().value(),
                            tokens.refresh().expiresAt(),
                            tokens.response().user(),
                            null,
                            null
                    ));
        }
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new MobileGoogleAuthResponse(
                        outcome.status().name(),
                        null,
                        null,
                        null,
                        null,
                        null,
                        outcome.googleProfile(),
                        outcome.message()
                ));
    }

    @PostMapping("/google/complete")
    public ResponseEntity<MobileLoginResponse> completeGoogleRegistration(
            @Valid @RequestBody GoogleCompleteRegistrationRequest request
    ) {
        return toMobileResponse(authService.completeGoogleRegistration(request));
    }

    @PostMapping("/google/link")
    public ResponseEntity<MobileLoginResponse> linkGoogleAccount(
            @Valid @RequestBody GoogleLinkAccountRequest request
    ) {
        return toMobileResponse(authService.linkGoogleAccount(request));
    }

    @PostMapping("/refresh")
    public ResponseEntity<MobileLoginResponse> refresh(@Valid @RequestBody MobileRefreshRequest request) {
        AuthService.RefreshResult result = authService.refresh(request.refreshToken());
        return switch (result.status()) {
            case ROTATED -> toMobileResponse(result.tokens());
            case INVALID -> throw new UnauthorizedException("Invalid or expired refresh token");
            case CONCURRENT -> throw new ConflictException("Refresh already rotated by another request");
        };
    }

    @PostMapping("/logout")
    public ResponseEntity<MessageResponse> logout(
            Authentication authentication,
            @RequestBody(required = false) MobileLogoutRequest request
    ) {
        JwtService.Access access = authentication != null && authentication.getDetails() instanceof JwtService.Access jwt
                ? jwt : null;
        String refreshToken = request != null ? request.refreshToken() : null;
        String expoPushToken = request != null ? request.expoPushToken() : null;
        MessageResponse result = (expoPushToken != null && !expoPushToken.isBlank())
                ? authService.logout(access, refreshToken, expoPushToken)
                : authService.logout(access, refreshToken);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(result);
    }

    private ResponseEntity<MobileLoginResponse> toMobileResponse(AuthService.Tokens tokens) {
        MobileLoginResponse body = new MobileLoginResponse(
                tokens.response().accessToken(),
                tokens.response().tokenType(),
                tokens.refresh().value(),
                tokens.refresh().expiresAt(),
                tokens.response().user()
        );
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(body);
    }
}
