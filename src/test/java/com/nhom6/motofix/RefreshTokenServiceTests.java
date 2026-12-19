package com.nhom6.motofix;

import com.nhom6.motofix.dto.request.ForgotPasswordRequest;
import com.nhom6.motofix.dto.request.LoginRequest;
import com.nhom6.motofix.dto.request.ResetPasswordRequest;
import com.nhom6.motofix.dto.request.ResetPasswordWithTokenRequest;
import com.nhom6.motofix.dto.request.SwitchRoleRequest;
import com.nhom6.motofix.entity.Role;
import com.nhom6.motofix.entity.ProviderProfile;
import com.nhom6.motofix.entity.User;
import com.nhom6.motofix.exception.ConflictException;
import com.nhom6.motofix.exception.BadRequestException;
import com.nhom6.motofix.exception.UnauthorizedException;
import com.nhom6.motofix.mapper.UserMapper;
import com.nhom6.motofix.repository.AuthSessionRepository;
import com.nhom6.motofix.repository.AuthSessionRepository.RefreshToken;
import com.nhom6.motofix.repository.BookingOfferRepository;
import com.nhom6.motofix.repository.BookingRepository;
import com.nhom6.motofix.repository.ProviderProfileRepository;
import com.nhom6.motofix.repository.RoleRepository;
import com.nhom6.motofix.repository.UserPushTokenRepository;
import com.nhom6.motofix.repository.UserRepository;
import com.nhom6.motofix.service.GoogleIdTokenVerifier;
import com.nhom6.motofix.security.JwtService;
import com.nhom6.motofix.service.AuthService;
import com.nhom6.motofix.service.AuthSessionService;
import com.nhom6.motofix.service.EmailService;
import com.nhom6.motofix.service.PasswordRecoveryService;
import com.nhom6.motofix.service.UserService;
import com.nhom6.motofix.service.WebSocketSyncService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.MailSendException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

import static com.nhom6.motofix.service.AuthService.RefreshStatus.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class RefreshTokenServiceTests {
    private static final String RAW_TOKEN = "a".repeat(43);
    private final UUID sessionId = UUID.randomUUID();
    private final UUID refreshId = UUID.randomUUID();
    private final User user = new User();
    private final UserRepository users = mock(UserRepository.class);
    private final PasswordEncoder passwords = mock(PasswordEncoder.class);
    private final AuthSessionRepository repository = mock(AuthSessionRepository.class);
    private final AuthSessionService sessions = new AuthSessionService(repository, Duration.ofDays(30));
    private final JwtService jwt = new JwtService(Base64.getEncoder().encodeToString(new byte[32]),
            900_000, users, sessions);
    private final UserService bookingGuard = mock(UserService.class);
    private final ProviderProfileRepository providers = mock(ProviderProfileRepository.class);
    private final BookingOfferRepository offers = mock(BookingOfferRepository.class);
    private final WebSocketSyncService events = mock(WebSocketSyncService.class);
    private final UserPushTokenRepository pushTokens = mock(UserPushTokenRepository.class);
    private final EmailService mail = mock(EmailService.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final PasswordRecoveryService recovery = new PasswordRecoveryService(users, passwords, sessions, mail,
            Runnable::run, transactions, Base64.getEncoder().encodeToString(new byte[32]));
    private final AuthService auth = new AuthService(mock(UserMapper.class), users, mock(RoleRepository.class),
            passwords, jwt, bookingGuard, providers, offers, recovery, events, sessions,
            mock(GoogleIdTokenVerifier.class), pushTokens);

    @BeforeEach
    void setUp() {
        user.setId(UUID.randomUUID());
        user.setEmail("user@example.test");
        user.setCurrentRole("CUSTOMER");
        user.setPasswordHash("encoded");
        when(users.findByIdWithLock(user.getId())).thenReturn(Optional.of(user));
        when(users.findByEmailWithLock(user.getEmail())).thenReturn(Optional.of(user));
        when(passwords.matches("correct", "encoded")).thenReturn(true);
        when(transactions.getTransaction(any())).thenAnswer(invocation -> new SimpleTransactionStatus());
    }

    @Test
    void loginStoresOnlyTheHashAndCreatesIndependentSessions() throws Exception {
        var login = auth.login(new LoginRequest(user.getEmail(), "correct"));
        var second = auth.login(new LoginRequest(user.getEmail(), "correct"));
        var access = jwt.parseAccess(login.response().accessToken());
        assertEquals(login.refresh().sessionId(), access.sessionId());
        assertNotEquals(login.refresh().sessionId(), second.refresh().sessionId());
        assertEquals(32, Base64.getUrlDecoder().decode(login.refresh().value()).length);
        assertTrue(access.expiresAt().isBefore(Instant.now().plus(Duration.ofMinutes(15))));
        assertTrue(access.expiresAt().isAfter(Instant.now().plus(Duration.ofMinutes(14))));
        var created = ArgumentCaptor.forClass(Instant.class);
        var expires = ArgumentCaptor.forClass(Instant.class);
        verify(repository).insertSession(eq(access.sessionId()), eq(user.getId()), eq(0),
                created.capture(), expires.capture());
        assertEquals(Duration.ofDays(30), Duration.between(created.getValue(), expires.getValue()));
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(login.refresh().value().getBytes(StandardCharsets.US_ASCII)));
        verify(repository).insertToken(any(UUID.class), eq(access.sessionId()), eq(hash), any(), any());
    }

    @Test
    void failedLoginCreatesNoSession() {
        assertThrows(UnauthorizedException.class, () -> auth.login(new LoginRequest(user.getEmail(), "wrong")));
        verifyNoInteractions(repository);
    }

    @Test
    void refreshRotatesWithoutRequiringAnAccessTokenOrChangingRescueState() {
        RefreshToken previous = token(Instant.now().plusSeconds(60), null, null);
        when(repository.findToken(anyString())).thenReturn(Optional.of(previous));
        var result = auth.refresh(RAW_TOKEN);
        assertEquals(ROTATED, result.status());
        assertEquals(sessionId, jwt.parseAccess(result.tokens().response().accessToken()).sessionId());
        assertEquals(previous.sessionExpiresAt(), result.tokens().refresh().expiresAt());
        assertNotEquals(RAW_TOKEN, result.tokens().refresh().value());
        verify(repository).rotate(eq(previous), any(UUID.class), matches("[a-f0-9]{64}"), any());
        verify(repository, never()).insertSession(any(), any(), anyInt(), any(), any());
        verifyNoInteractions(bookingGuard, providers, offers, events);
    }

    @Test
    void unknownOrMalformedRefreshCannotAuthenticate() {
        assertEquals(INVALID, auth.refresh(RAW_TOKEN).status());
        assertEquals(INVALID, auth.refresh("tampered").status());
        assertEquals(INVALID, auth.refresh(null).status());
        verify(repository, times(1)).findToken(anyString());
        verify(repository, never()).rotate(any(), any(), any(), any());
    }

    @Test
    void expiredRefreshIsRejected() {
        when(repository.findToken(anyString()))
                .thenReturn(Optional.of(token(Instant.now().minusSeconds(5), null, null)));
        assertEquals(INVALID, auth.refresh(RAW_TOKEN).status());
        verify(repository, never()).rotate(any(), any(), any(), any());
    }

    @Test
    void versionMismatchAndLockedAccountAreRejected() {
        when(repository.findToken(anyString()))
                .thenReturn(Optional.of(token(Instant.now().plusSeconds(60), null, null)));
        user.setTokenVersion(1);
        assertEquals(INVALID, auth.refresh(RAW_TOKEN).status());
        user.setTokenVersion(0);
        user.setStatus("locked");
        assertEquals(INVALID, auth.refresh(RAW_TOKEN).status());
        verify(repository, never()).rotate(any(), any(), any(), any());
    }

    @Test
    void delayedReplayRevokesOnlyTheAffectedSession() {
        var replayed = token(Instant.now().plusSeconds(60), Instant.now().minusSeconds(5), UUID.randomUUID());
        when(repository.findToken(anyString())).thenReturn(Optional.of(replayed));
        assertEquals(INVALID, auth.refresh(RAW_TOKEN).status());
        verify(repository).revokeSession(eq(sessionId), any());
        verify(repository, never()).revokeAll(any(), any());
    }

    @Test
    void overlappingRefreshLosesWithoutRevokingTheWinner() {
        Instant expiry = Instant.now().plusSeconds(60);
        RefreshToken updated = token(expiry, Instant.now().minusSeconds(10), UUID.randomUUID());
        when(repository.findToken(anyString()))
                .thenReturn(Optional.of(token(expiry, null, null)), Optional.of(updated));
        assertEquals(CONCURRENT, auth.refresh(RAW_TOKEN).status());
        verify(repository, never()).revokeSession(any(), any());
        verify(repository, never()).rotate(any(), any(), any(), any());
    }

    @Test
    void arrivalJustAfterRotationDoesNotSetASecondCookieOrRevoke() {
        var rotated = token(Instant.now().plusSeconds(60), Instant.now(), UUID.randomUUID());
        when(repository.findToken(anyString())).thenReturn(Optional.of(rotated));
        var result = auth.refresh(RAW_TOKEN);
        assertEquals(CONCURRENT, result.status());
        assertNull(result.tokens());
        verify(repository, never()).revokeSession(any(), any());
    }

    @Test
    void logoutMakesProviderOfflineWhileOtherSessionsRemainValid() {
        when(repository.findToken(anyString()))
                .thenReturn(Optional.of(token(Instant.now().plusSeconds(60), null, null)));
        when(repository.hasActiveSession(user.getId(), 0)).thenReturn(true);
        var profile = new ProviderProfile();
        profile.setId(UUID.randomUUID());
        profile.setActive(true);
        when(providers.findByUserIdWithLock(user.getId())).thenReturn(Optional.of(profile));

        auth.logout(null, RAW_TOKEN, "fixture-device-token");

        verify(repository).revokeSession(eq(sessionId), any());
        assertEquals(0, user.getTokenVersion());
        verify(bookingGuard).checkNoActiveBookings(eq(user), anyString());
        assertFalse(profile.isActive());
        verify(providers).saveAndFlush(profile);
        verify(events).notifyProviderAvailabilityChanged(profile.getId());
        verify(pushTokens).deactivateByExpoPushTokenAndUserId(eq("fixture-device-token"), eq(user.getId()), any());
        verify(pushTokens, never()).deactivateAllByUserId(any(), any());
    }

    @Test
    void bookingConflictLeavesSessionIntact() {
        when(repository.findToken(anyString()))
                .thenReturn(Optional.of(token(Instant.now().plusSeconds(60), null, null)));
        var profile = new ProviderProfile();
        profile.setActive(true);
        when(providers.findByUserIdWithLock(user.getId())).thenReturn(Optional.of(profile));
        doThrow(new ConflictException("Active booking")).when(bookingGuard).checkNoActiveBookings(eq(user), anyString());
        assertThrows(ConflictException.class, () -> auth.logout(null, RAW_TOKEN, "fixture-device-token"));
        var order = inOrder(providers, bookingGuard);
        order.verify(providers).findByUserIdWithLock(user.getId());
        order.verify(bookingGuard).checkNoActiveBookings(eq(user), anyString());
        assertTrue(profile.isActive());
        verify(repository, never()).revokeSession(any(), any());
        verifyNoMoreInteractions(providers);
        verifyNoInteractions(offers, pushTokens, events);
    }

    @Test
    void alreadyIssuedAccessIsRejectedWhenItsSessionIsRevoked() {
        var access = jwt.parseAccess(jwt.generateToken(user, sessionId));
        when(repository.isActive(sessionId, user.getId(), 0)).thenReturn(true, false);
        assertTrue(jwt.isValid(access, user));
        assertFalse(jwt.isValid(access, user));
    }

    @Test
    void passwordChangeRevokesAllSessionsAndIncrementsVersion() {
        auth.resetPassword(user, new ResetPasswordRequest("correct", "newPass", "newPass"));
        assertEquals(1, user.getTokenVersion());
        verify(repository).revokeAll(eq(user.getId()), any());
    }

    @Test
    void passwordRecoveryOnlyRevokesOnSuccessfulReset() {
        String code = requestRecoveryCode();
        verifyNoInteractions(repository);
        assertEquals(0, user.getTokenVersion());
        assertNotEquals(code, user.getPasswordResetToken());
        resetWith(code);
        assertNull(user.getPasswordResetToken());
        assertNull(user.getPasswordResetTokenExpiry());
        assertThrows(BadRequestException.class, () -> resetWith(code));
        assertEquals(1, user.getTokenVersion());
        verify(repository).revokeAll(eq(user.getId()), any());
    }

    @Test
    void passwordRecoveryThrottlesResendsAndReplacesPreviousCode() {
        String first = requestRecoveryCode();
        auth.forgotPassword(new ForgotPasswordRequest(user.getEmail()));
        verify(mail, times(1)).sendPasswordResetEmail(anyString(), anyString());

        user.setPasswordResetTokenExpiry(Instant.now().plus(Duration.ofMinutes(13)));
        clearInvocations(mail);
        String second = requestRecoveryCode();
        assertNotEquals(first, second);
        assertThrows(BadRequestException.class, () -> resetWith(first));
        resetWith(second);
    }

    @Test
    void passwordRecoveryLimitsTotalSendsInOneHour() {
        var request = new ForgotPasswordRequest(user.getEmail());
        for (int send = 0; send < 6; send++) {
            auth.forgotPassword(request);
            user.setPasswordResetTokenExpiry(Instant.now().plus(Duration.ofMinutes(13)));
        }
        verify(mail, times(5)).sendPasswordResetEmail(anyString(), anyString());
    }

    @Test
    void passwordRecoveryRejectsExpiredCodesAndLocksAfterFiveWrongAttempts() {
        String code = requestRecoveryCode();
        user.setPasswordResetTokenExpiry(Instant.now().minusSeconds(1));
        assertEquals("Password reset token has expired",
                assertThrows(BadRequestException.class, () -> resetWith(code)).getMessage());

        clearInvocations(mail);
        String current = requestRecoveryCode();
        String wrong = current.equals("000000") ? "000001" : "000000";
        for (int attempt = 0; attempt < 5; attempt++) {
            assertThrows(BadRequestException.class, () -> resetWith(wrong));
        }
        assertThrows(BadRequestException.class, () -> resetWith(current));
        verifyNoInteractions(repository);
    }

    @Test
    void passwordRecoveryMasksAccountStateAndSmtpFailure() {
        var unknown = auth.forgotPassword(new ForgotPasswordRequest("unknown@example.test"));
        user.setStatus("locked");
        var locked = auth.forgotPassword(new ForgotPasswordRequest(user.getEmail()));
        assertEquals(unknown, locked);
        verifyNoInteractions(mail);

        user.setStatus("active");
        doThrow(new MailSendException("Test delivery failure")).when(mail).sendPasswordResetEmail(anyString(), anyString());
        var failed = auth.forgotPassword(new ForgotPasswordRequest(user.getEmail()));
        assertEquals(unknown, failed);
        var code = ArgumentCaptor.forClass(String.class);
        verify(mail).sendPasswordResetEmail(eq(user.getEmail()), code.capture());
        assertThrows(BadRequestException.class, () -> resetWith(code.getValue()));
        verifyNoInteractions(repository);
    }

    private String requestRecoveryCode() {
        auth.forgotPassword(new ForgotPasswordRequest(user.getEmail()));
        var code = ArgumentCaptor.forClass(String.class);
        verify(mail).sendPasswordResetEmail(eq(user.getEmail()), code.capture());
        assertTrue(code.getValue().matches("[0-9]{6}"));
        return code.getValue();
    }

    private void resetWith(String code) {
        auth.resetPasswordWithToken(new ResetPasswordWithTokenRequest(user.getEmail(), code, "newPass", "newPass"));
    }

    @Test
    void roleSwitchAndRefreshRetainTheSessionAndOldRoleAccessStopsWorking() {
        Role provider = new Role();
        provider.setName("PROVIDER");
        user.getRoles().add(provider);
        when(repository.isActive(sessionId, user.getId(), 0)).thenReturn(true);
        var original = jwt.parseAccess(jwt.generateToken(user, sessionId));
        var userService = new UserService(users, mock(BookingRepository.class), offers, providers, jwt, events,
                mock(UserPushTokenRepository.class));
        var switched = userService.switchRole(original, new SwitchRoleRequest("PROVIDER"));
        var switchedAccess = jwt.parseAccess(switched.token());
        assertEquals("PROVIDER", switchedAccess.role());
        assertEquals(sessionId, switchedAccess.sessionId());
        assertFalse(jwt.isValid(original, user));
        when(repository.findToken(anyString())).thenReturn(Optional.of(token(Instant.now().plusSeconds(60), null, null)));
        var refreshed = auth.refresh(RAW_TOKEN);
        assertEquals("PROVIDER", jwt.parseAccess(refreshed.tokens().response().accessToken()).role());
        verify(repository, never()).revokeAll(any(), any());
        verify(repository, never()).insertSession(any(), any(), anyInt(), any(), any());
    }

    @Test
    void lifetimeCannotExceedThirtyDays() {
        assertThrows(IllegalArgumentException.class,
                () -> new AuthSessionService(repository, Duration.ofDays(30).plusSeconds(1)));
    }

    private RefreshToken token(Instant expires, Instant revoked, UUID replacement) {
        return new RefreshToken(refreshId, sessionId, user.getId(), 0, expires, revoked, replacement,
                expires, null, Instant.now());
    }
}
