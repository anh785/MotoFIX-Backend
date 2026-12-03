package com.nhom6.motofix.security;

import com.nhom6.motofix.entity.Role;
import com.nhom6.motofix.entity.User;
import com.nhom6.motofix.repository.UserRepository;
import com.nhom6.motofix.service.AuthSessionService;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.util.Date;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

@Service
public class JwtService {
    private final String secret;
    private final long expiration;
    private final UserRepository users;
    private final AuthSessionService sessions;

    public JwtService(
            @Value("${jwt.secret}") String secret,
            @Value("${jwt.expiration}") long expiration,
            UserRepository users, AuthSessionService sessions
    ) {
        this.secret = secret;
        this.expiration = expiration;
        this.users = users;
        this.sessions = sessions;
        if (expiration < 1000) {
            throw new IllegalArgumentException("jwt.expiration must be at least 1000 milliseconds");
        }
    }

    private SecretKey getSigningKey() {
        byte[] keyBytes = Decoders.BASE64.decode(secret);
        return Keys.hmacShaKeyFor(keyBytes);
    }

    /**
     * Tạo JWT Token từ thông tin User (Lưu User ID vào Subject, Roles, currentRole, tokenVersion vào Claims)
     */
    // Existing callers issuing a standalone access token still need a persisted session.
    public String generateToken(User user) {
        users.flush();
        return generateToken(user, sessions.start(user).sessionId());
    }

    public String generateToken(User user, UUID sessionId) {
        Map<String, Object> claims = new HashMap<>();

        claims.put(
                "roles",
                user.getRoles()
                        .stream()
                        .map(Role::getName)
                        .toList()
        );
        claims.put("currentRole", currentRole(user));
        claims.put("tokenVersion", AuthSessionService.version(user));
        claims.put("session_id", Objects.requireNonNull(sessionId).toString());
        Instant now = Instant.now();

        return Jwts.builder()
                .claims(claims)
                .subject(user.getId().toString())
                .id(UUID.randomUUID().toString())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusMillis(expiration)))
                .signWith(getSigningKey())
                .compact();
    }

    public String extractUserId(Jwt jwt) {
        return jwt.getSubject();
    }

    public String extractUserId(String token) {
        return extractClaim(token, Claims::getSubject);
    }

    @SuppressWarnings("unchecked")
    public List<String> extractRoles(String token) {
        return extractClaim(token, claims -> claims.get("roles", List.class));
    }

    public String extractCurrentRole(String token) {
        return extractClaim(token, claims -> claims.get("currentRole", String.class));
    }

    public Integer extractTokenVersion(String token) {
        return extractClaim(token, claims -> claims.get("tokenVersion", Integer.class));
    }

    public <T> T extractClaim(String token, Function<Claims, T> claimsResolver) {
        final Claims claims = extractAllClaims(token);
        return claimsResolver.apply(claims);
    }

    public boolean isTokenValid(String token, User user) {
        try {
            return isValid(parseAccess(token), user);
        } catch (BadCredentialsException e) {
            return false;
        }
    }

    public record Access(UUID userId, UUID sessionId, int tokenVersion, String role, Instant expiresAt) {}

    public Access parseAccess(String token) {
        try {
            Claims claims = extractAllClaims(token);
            return new Access(UUID.fromString(claims.getSubject()),
                    UUID.fromString(claims.get("session_id", String.class)),
                    claims.get("tokenVersion", Integer.class),
                    claims.get("currentRole", String.class), claims.getExpiration().toInstant());
        } catch (JwtException | IllegalArgumentException | NullPointerException e) {
            throw new BadCredentialsException("Invalid or expired access token");
        }
    }

    public boolean isValid(Access access, User user) {
        return access.expiresAt().isAfter(Instant.now())
                && access.userId().equals(user.getId())
                && access.tokenVersion() == AuthSessionService.version(user)
                && Objects.equals(access.role(), currentRole(user))
                && sessions.isActive(access.sessionId(), user);
    }

    public User requireUser(Access access) {
        if (access.expiresAt().isAfter(Instant.now())) {
            User user = users.findById(access.userId()).orElse(null);
            if (user != null && isValid(access, user)) {
                return user;
            }
        }
        throw new BadCredentialsException("Invalid or expired access token");
    }

    public UsernamePasswordAuthenticationToken authenticate(Access access) {
        User user = requireUser(access);
        Set<String> authorities = new LinkedHashSet<>();
        switch (currentRole(user)) {
            case "CUSTOMER" -> authorities.addAll(List.of("ROLE_CUSTOMER", "ROLE_USER"));
            case "PROVIDER" -> authorities.add("ROLE_PROVIDER");
            default -> user.getRoles().forEach(role -> {
                String name = role.getName();
                authorities.add("ROLE_" + name);
                if ("USER".equalsIgnoreCase(name)) authorities.add("ROLE_CUSTOMER");
                if ("CUSTOMER".equalsIgnoreCase(name)) authorities.add("ROLE_USER");
            });
        }
        if (user.getRoles().stream().anyMatch(role -> "ADMIN".equalsIgnoreCase(role.getName()))) {
            authorities.add("ROLE_ADMIN");
        }
        var authentication = new UsernamePasswordAuthenticationToken(user, null,
                authorities.stream().map(SimpleGrantedAuthority::new).toList());
        authentication.setDetails(access);
        return authentication;
    }

    private static String currentRole(User user) {
        String role = user.getCurrentRole();
        return role == null ? "" : role.toUpperCase(Locale.ROOT);
    }

    private Claims extractAllClaims(String token) {
        return Jwts.parser()
                .verifyWith(getSigningKey())
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }
}
