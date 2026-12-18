package com.nhom6.motofix.service;

import com.nhom6.motofix.exception.BadRequestException;
import com.nhom6.motofix.exception.UnauthorizedException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.stereotype.Service;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Slf4j
@Service
public class NimbusGoogleIdTokenVerifier implements GoogleIdTokenVerifier {

    private static final String GOOGLE_JWK_SET_URI = "https://www.googleapis.com/oauth2/v3/certs";
    private static final Set<String> VALID_ISSUERS = Set.of(
            "https://accounts.google.com",
            "accounts.google.com"
    );

    private final Set<String> allowedClientIds;
    private volatile JwtDecoder decoder;

    public NimbusGoogleIdTokenVerifier(
            @Value("${google.oauth.client-ids:}") String configuredClientIds
    ) {
        this.allowedClientIds = Arrays.stream(configuredClientIds.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }

    @Override
    public VerifiedGoogleClaims verify(String idToken) {
        if (allowedClientIds.isEmpty()) {
            throw new BadRequestException("Đăng nhập bằng Google chưa được cấu hình trên máy chủ");
        }
        if (idToken == null || idToken.isBlank()) {
            throw new UnauthorizedException("Google ID token is required");
        }

        Jwt jwt;
        try {
            jwt = getOrCreateDecoder().decode(idToken.trim());
        } catch (JwtException ex) {
            log.warn("Google ID token verification failed: {}", ex.getClass().getSimpleName());
            throw new UnauthorizedException("Google ID token không hợp lệ hoặc đã hết hạn");
        }

        String issuer = jwt.getIssuer() != null ? jwt.getIssuer().toString() : jwt.getClaimAsString("iss");
        if (issuer == null || !VALID_ISSUERS.contains(issuer)) {
            throw new UnauthorizedException("Google ID token issuer không hợp lệ");
        }

        List<String> audiences = jwt.getAudience();
        boolean audienceAllowed = audiences != null && audiences.stream().anyMatch(allowedClientIds::contains);
        if (!audienceAllowed) {
            throw new UnauthorizedException("Google ID token không thuộc ứng dụng MotoFix");
        }

        Boolean emailVerified = jwt.getClaimAsBoolean("email_verified");
        if (!Boolean.TRUE.equals(emailVerified)) {
            throw new UnauthorizedException("Email Google chưa được xác minh");
        }

        String sub = jwt.getSubject();
        String email = jwt.getClaimAsString("email");
        if (sub == null || sub.isBlank() || email == null || email.isBlank()) {
            throw new UnauthorizedException("Google ID token thiếu thông tin định danh");
        }

        String fullName = jwt.getClaimAsString("name");
        String picture = jwt.getClaimAsString("picture");

        return new VerifiedGoogleClaims(
                sub.trim(),
                email.trim().toLowerCase(),
                true,
                fullName != null ? fullName.trim() : null,
                picture != null && !picture.isBlank() ? picture.trim() : null
        );
    }

    private JwtDecoder getOrCreateDecoder() {
        JwtDecoder current = this.decoder;
        if (current == null) {
            synchronized (this) {
                if (this.decoder == null) {
                    this.decoder = NimbusJwtDecoder.withJwkSetUri(GOOGLE_JWK_SET_URI).build();
                }
                current = this.decoder;
            }
        }
        return current;
    }
}
