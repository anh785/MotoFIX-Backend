package com.nhom6.motofix.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class AuthSessionRepository {
    private final JdbcTemplate jdbc;

    public record RefreshToken(UUID id, UUID sessionId, UUID userId, int tokenVersion,
                               Instant expiresAt, Instant revokedAt, UUID replacedBy,
                               Instant sessionExpiresAt, Instant sessionRevokedAt, Instant observedAt) {}

    public void insertSession(UUID id, UUID userId, int version, Instant created, Instant expires) {
        jdbc.update("""
                INSERT INTO public.auth_sessions (id, user_id, token_version, created_at, expires_at)
                VALUES (?, ?, ?, ?, ?)
                """, id, userId, version, utc(created), utc(expires));
    }

    public void insertToken(UUID id, UUID sessionId, String hash, Instant created, Instant expires) {
        jdbc.update("""
                INSERT INTO public.auth_refresh_tokens (id, session_id, token_hash, created_at, expires_at)
                VALUES (?, ?, ?, ?, ?)
                """, id, sessionId, hash, utc(created), utc(expires));
    }

    public Optional<RefreshToken> findToken(String hash) {
        return jdbc.query("""
                SELECT t.id, t.session_id, s.user_id, s.token_version, t.expires_at, t.revoked_at,
                       t.replaced_by, s.expires_at AS session_expiry, s.revoked_at AS session_revocation,
                       statement_timestamp() AS observed_at
                FROM public.auth_refresh_tokens t
                JOIN public.auth_sessions s ON s.id = t.session_id
                WHERE t.token_hash = ?
                """, (rs, row) -> new RefreshToken(rs.getObject("id", UUID.class),
                rs.getObject("session_id", UUID.class), rs.getObject("user_id", UUID.class),
                rs.getInt("token_version"), instant(rs, "expires_at"), instant(rs, "revoked_at"),
                rs.getObject("replaced_by", UUID.class), instant(rs, "session_expiry"),
                instant(rs, "session_revocation"), instant(rs, "observed_at")), hash).stream().findFirst();
    }

    public boolean isActive(UUID sessionId, UUID userId, int version) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM public.auth_sessions
                WHERE id = ? AND user_id = ? AND token_version = ?
                  AND revoked_at IS NULL AND expires_at > statement_timestamp())
                """, Boolean.class, sessionId, userId, version));
    }

    public boolean hasActiveSession(UUID userId, int version) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM public.auth_sessions
                WHERE user_id = ? AND token_version = ?
                  AND revoked_at IS NULL AND expires_at > statement_timestamp())
                """, Boolean.class, userId, version));
    }

    public void rotate(RefreshToken previous, UUID nextId, String nextHash, Instant now) {
        jdbc.update("UPDATE public.auth_refresh_tokens SET revoked_at = ? WHERE id = ?",
                utc(now), previous.id());
        insertToken(nextId, previous.sessionId(), nextHash, now, previous.sessionExpiresAt());
        jdbc.update("UPDATE public.auth_refresh_tokens SET replaced_by = ? WHERE id = ?",
                nextId, previous.id());
    }

    public void revokeSession(UUID sessionId, Instant now) {
        jdbc.update("UPDATE public.auth_sessions SET revoked_at = ? WHERE id = ? AND revoked_at IS NULL",
                utc(now), sessionId);
        jdbc.update("UPDATE public.auth_refresh_tokens SET revoked_at = ? WHERE session_id = ? AND revoked_at IS NULL",
                utc(now), sessionId);
    }

    public void revokeAll(UUID userId, Instant now) {
        jdbc.update("UPDATE public.auth_sessions SET revoked_at = ? WHERE user_id = ? AND revoked_at IS NULL",
                utc(now), userId);
        jdbc.update("""
                UPDATE public.auth_refresh_tokens t SET revoked_at = ?
                FROM public.auth_sessions s
                WHERE s.user_id = ? AND t.session_id = s.id AND t.revoked_at IS NULL
                """, utc(now), userId);
    }

    public void deleteExpiredHistory() {
        jdbc.update("DELETE FROM public.auth_sessions WHERE expires_at < statement_timestamp() - interval '7 days'");
    }

    private static OffsetDateTime utc(Instant value) {
        return value.atOffset(ZoneOffset.UTC);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
