package com.nhom6.motofix.service;

import com.nhom6.motofix.entity.User;
import com.nhom6.motofix.repository.AuthSessionRepository;
import com.nhom6.motofix.repository.AuthSessionRepository.RefreshToken;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
public class AuthSessionService {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Pattern TOKEN_FORMAT = Pattern.compile("[A-Za-z0-9_-]{43}");
    private final AuthSessionRepository repository;
    private final Duration lifetime;

    public AuthSessionService(AuthSessionRepository repository,
                              @Value("${auth.refresh.lifetime}") Duration lifetime) {
        if (lifetime.compareTo(Duration.ofSeconds(1)) < 0 || lifetime.compareTo(Duration.ofDays(30)) > 0) {
            throw new IllegalArgumentException("auth.refresh.lifetime must be between 1 second and 30 days");
        }
        this.repository = repository;
        this.lifetime = lifetime;
    }

    public record IssuedToken(UUID sessionId, String value, Instant expiresAt) {
        @Override
        public String toString() {
            return "IssuedToken[sessionId=" + sessionId + ", expiresAt=" + expiresAt + "]";
        }
    }

    @Transactional
    public IssuedToken start(User user) {
        Instant now = Instant.now();
        Instant expires = now.plus(lifetime);
        UUID sessionId = UUID.randomUUID();
        String value = randomToken();
        repository.insertSession(sessionId, user.getId(), version(user), now, expires);
        repository.insertToken(UUID.randomUUID(), sessionId, hash(value), now, expires);
        return new IssuedToken(sessionId, value, expires);
    }

    public Optional<RefreshToken> find(String value) {
        if (value == null || !TOKEN_FORMAT.matcher(value).matches()) {
            return Optional.empty();
        }
        return repository.findToken(hash(value));
    }

    // Rotation and revocation callers hold the user row lock until commit.
    public IssuedToken rotate(RefreshToken previous, Instant now) {
        String value = randomToken();
        repository.rotate(previous, UUID.randomUUID(), hash(value), now);
        return new IssuedToken(previous.sessionId(), value, previous.sessionExpiresAt());
    }

    public boolean isActive(UUID sessionId, User user) {
        return sessionId != null && accountActive(user)
                && repository.isActive(sessionId, user.getId(), version(user));
    }

    public boolean hasActiveSession(User user) {
        return repository.hasActiveSession(user.getId(), version(user));
    }

    public void revoke(UUID sessionId, Instant now) {
        repository.revokeSession(sessionId, now);
    }

    public void invalidateAll(User user) {
        user.setTokenVersion(version(user) + 1);
        repository.revokeAll(user.getId(), Instant.now());
    }

    @Scheduled(cron = "${auth.refresh.cleanup-cron:0 17 3 * * *}", zone = "UTC")
    public void cleanUp() {
        repository.deleteExpiredHistory();
    }

    public static boolean accountActive(User user) {
        return "active".equalsIgnoreCase(user.getStatus());
    }

    public static int version(User user) {
        return user.getTokenVersion() == null ? 0 : user.getTokenVersion();
    }

    private static String randomToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String hash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
