package com.nhom6.motofix;

import com.nhom6.motofix.dto.request.LoginRequest;
import com.nhom6.motofix.dto.request.ResetPasswordRequest;
import com.nhom6.motofix.entity.Booking;
import com.nhom6.motofix.entity.ProviderProfile;
import com.nhom6.motofix.entity.User;
import com.nhom6.motofix.enums.ApprovalStatus;
import com.nhom6.motofix.enums.BookingStatus;
import com.nhom6.motofix.exception.ConflictException;
import com.nhom6.motofix.job.OfferExpirationJob;
import com.nhom6.motofix.repository.BookingRepository;
import com.nhom6.motofix.repository.ProviderProfileRepository;
import com.nhom6.motofix.repository.UserRepository;
import com.nhom6.motofix.security.JwtService;
import com.nhom6.motofix.service.AuthService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Instant;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static com.nhom6.motofix.service.AuthService.RefreshStatus.*;
import static org.junit.jupiter.api.Assertions.*;

// Requires an explicitly selected Supabase datasource with the migrations already applied.
@EnabledIfEnvironmentVariable(named = "AUTH_TEST_DB_URL", matches = "jdbc:postgresql://.+")
@SpringBootTest(properties = {"spring.jpa.hibernate.ddl-auto=validate",
        "auth.refresh.cleanup-cron=-", "spring.jpa.show-sql=false"})
class RefreshTokenPostgresTests {
    private static final String PASSWORD = "Password123@";

    @DynamicPropertySource
    static void testDatabase(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", () -> System.getenv("AUTH_TEST_DB_URL"));
        properties.add("spring.datasource.username", () -> System.getenv("AUTH_TEST_DB_USERNAME"));
        properties.add("spring.datasource.password", () -> System.getenv("AUTH_TEST_DB_PASSWORD"));
    }

    @Autowired AuthService auth;
    @Autowired JwtService jwt;
    @Autowired UserRepository users;
    @Autowired PasswordEncoder passwords;
    @Autowired JdbcTemplate jdbc;
    @Autowired BookingRepository bookings;
    @Autowired ProviderProfileRepository providers;
    // This background job scans offers beyond the fixtures owned by this test.
    @MockitoBean OfferExpirationJob offerExpirationJob;
    private User user;
    private UUID bookingId;
    private UUID customerId;

    @BeforeEach
    void createFixture() {
        user = createUser();
    }

    @AfterEach
    void deleteFixtures() {
        if (bookingId != null) {
            bookings.deleteById(bookingId);
        }
        if (customerId != null) {
            jdbc.update("DELETE FROM public.users WHERE id = ?", customerId);
        }
        if (user != null) {
            users.deleteById(user.getId());
        }
    }

    @Test
    void concurrentRotationHasOneWinnerAndDelayedReuseCommitsRevocation() throws Exception {
        var initial = login();
        var otherDevice = login();
        String original = initial.refresh().value();
        var executor = Executors.newFixedThreadPool(2);
        var start = new CountDownLatch(1);
        AuthService.RefreshResult one;
        AuthService.RefreshResult two;
        try {
            var first = executor.submit(() -> { start.await(); return auth.refresh(original); });
            var second = executor.submit(() -> { start.await(); return auth.refresh(original); });
            start.countDown();
            one = first.get(15, TimeUnit.SECONDS);
            two = second.get(15, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
        }
        assertEquals(Set.of(ROTATED, CONCURRENT), Set.of(one.status(), two.status()));
        var winner = one.status() == ROTATED ? one.tokens() : two.tokens();
        assertEquals(initial.refresh().sessionId(), winner.refresh().sessionId());
        assertTrue(isValid(winner));

        jdbc.update("""
                UPDATE public.auth_refresh_tokens SET revoked_at = statement_timestamp() - interval '5 seconds'
                WHERE session_id = ? AND replaced_by IS NOT NULL
                """, winner.refresh().sessionId());
        assertEquals(INVALID, auth.refresh(original).status());
        assertFalse(isValid(winner));
        assertEquals(INVALID, auth.refresh(winner.refresh().value()).status());
        assertTrue(isValid(otherDevice));
    }

    @Test
    void logoutWithoutAccessRevokesOnlyCurrentDevice() {
        var device = login();
        var otherDevice = login();
        auth.logout(null, device.refresh().value());
        assertFalse(isValid(device));
        assertEquals(INVALID, auth.refresh(device.refresh().value()).status());
        assertTrue(isValid(otherDevice));
        assertEquals(ROTATED, auth.refresh(otherDevice.refresh().value()).status());
    }

    @Test
    void databaseLockAndUnlockNeverRestoreOldCredentials() {
        var device = login();
        jdbc.update("UPDATE public.users SET status = 'locked' WHERE id = ?", user.getId());
        assertFalse(isValid(device));
        jdbc.update("UPDATE public.users SET status = 'active' WHERE id = ?", user.getId());
        assertFalse(isValid(device));
        assertEquals(INVALID, auth.refresh(device.refresh().value()).status());
        assertEquals(1, reload().getTokenVersion());
        assertTrue(isValid(login()));
    }

    @Test
    void passwordChangeRevokesEverySession() {
        var first = login();
        var second = login();
        auth.resetPassword(user, new ResetPasswordRequest(PASSWORD, "NewPassword123@", "NewPassword123@"));
        assertFalse(isValid(first));
        assertFalse(isValid(second));
        assertEquals(INVALID, auth.refresh(first.refresh().value()).status());
        assertEquals(INVALID, auth.refresh(second.refresh().value()).status());
    }

    @Test
    void rotationKeepsAbsoluteSessionExpiration() {
        var first = login();
        var second = auth.refresh(first.refresh().value()).tokens();
        var third = auth.refresh(second.refresh().value()).tokens();
        assertEquals(first.refresh().sessionId(), third.refresh().sessionId());
        // PostgreSQL stores microsecond timestamps.
        assertEquals(first.refresh().expiresAt().toEpochMilli(), third.refresh().expiresAt().toEpochMilli(), 1);
        assertTrue(third.refresh().expiresAt().isBefore(Instant.now().plusSeconds(30L * 86400)));
    }

    @Test
    void canRefreshDuringAssignedRescueButCannotLogout() {
        var device = login();
        User customer = createUser();
        customerId = customer.getId();
        ProviderProfile profile = new ProviderProfile();
        profile.setUser(user);
        profile.setApprovalStatus(ApprovalStatus.APPROVED);
        profile.setActive(true);
        profile.setBaseLat(10.78f);
        profile.setBaseLng(106.70f);
        profile.setServiceRadiusKm(5f);
        profile = providers.saveAndFlush(profile);
        Booking booking = new Booking();
        booking.setCustomer(customer);
        booking.setProvider(profile);
        booking.setStatus(BookingStatus.IN_PROGRESS);
        booking.setProblemDescription("Test rescue");
        booking.setLatitude(10.78);
        booking.setLongitude(106.70);
        bookingId = bookings.saveAndFlush(booking).getId();

        var refreshed = auth.refresh(device.refresh().value());
        assertEquals(ROTATED, refreshed.status());
        assertThrows(ConflictException.class, () -> auth.logout(null, refreshed.tokens().refresh().value()));
        assertTrue(isValid(refreshed.tokens()));
        assertTrue(providers.findById(profile.getId()).orElseThrow().isActive());
        assertEquals(BookingStatus.IN_PROGRESS, bookings.findById(bookingId).orElseThrow().getStatus());
    }

    private AuthService.Tokens login() {
        return auth.login(new LoginRequest(user.getEmail(), PASSWORD));
    }

    private boolean isValid(AuthService.Tokens tokens) {
        return jwt.isTokenValid(tokens.response().accessToken(), reload());
    }

    private User reload() {
        return users.findById(user.getId()).orElseThrow();
    }

    private User createUser() {
        User fixture = new User();
        fixture.setFullName("Refresh integration test");
        fixture.setEmail("refresh-" + UUID.randomUUID() + "@example.test");
        fixture.setPhone(String.format(Locale.ROOT, "09%08d",
                Math.floorMod(UUID.randomUUID().getLeastSignificantBits(), 100_000_000)));
        fixture.setPasswordHash(passwords.encode(PASSWORD));
        fixture.setCurrentRole("CUSTOMER");
        return users.saveAndFlush(fixture);
    }
}
