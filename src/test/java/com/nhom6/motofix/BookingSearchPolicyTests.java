package com.nhom6.motofix;

import com.nhom6.motofix.entity.Booking;
import com.nhom6.motofix.enums.BookingStatus;
import com.nhom6.motofix.repository.BookingOfferRepository;
import com.nhom6.motofix.service.BookingSearchPolicy;
import com.nhom6.motofix.service.UserService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.*;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BookingSearchPolicyTests {
    @Test
    void exactFiveMinuteWaitBoundaryWhenFiveOrMoreProvidersAndBlockedByAccepted() {
        BookingOfferRepository repository = mock(BookingOfferRepository.class);
        BookingSearchPolicy policy = new BookingSearchPolicy(repository);
        ReflectionTestUtils.setField(policy, "searchWait", Duration.ofMinutes(5));
        ReflectionTestUtils.setField(policy, "instantExpandThreshold", 5);
        Instant start = Instant.parse("2026-12-01T00:00:00Z");
        Booking b = new Booking();
        b.setId(UUID.randomUUID());
        b.setLastSearchAt(start);
        b.setLastSearchCandidatesCount(5);

        policy.setClock(Clock.fixed(start.plusSeconds(299), ZoneOffset.UTC));
        assertFalse(policy.canSearchAgain(b));
        verifyNoInteractions(repository);

        policy.setClock(Clock.fixed(start.plusSeconds(300), ZoneOffset.UTC));
        assertTrue(policy.canSearchAgain(b));

        when(repository.hasSelectableAcceptedOffers(b.getId(), UserService.ACTIVE_PROVIDER_STATUSES,
                UserService.ACTIVE_CUSTOMER_STATUSES)).thenReturn(true);
        assertFalse(policy.canSearchAgain(b));

        b.setSearchRound(3);
        assertNull(policy.nextSearchAvailableAt(b));
        assertFalse(policy.canSearchAgain(b));

        b.setSearchRound(2);
        b.setStatus(BookingStatus.CANCELLED);
        assertFalse(policy.canSearchAgain(b));

        b.setStatus(BookingStatus.SEARCHING);
        b.setLastSearchAt(null);
        assertFalse(policy.canSearchAgain(b));

        assertEquals(3d, policy.radiusKm(1));
        assertEquals(6d, policy.radiusKm(2));
        assertEquals(10d, policy.radiusKm(3));
        assertThrows(IllegalArgumentException.class, () -> policy.radiusKm(4));
    }

    @Test
    void underFiveProvidersAllowsImmediateExpansionUnlessAcceptedOfferExists() {
        BookingOfferRepository repository = mock(BookingOfferRepository.class);
        BookingSearchPolicy policy = new BookingSearchPolicy(repository);
        ReflectionTestUtils.setField(policy, "searchWait", Duration.ofMinutes(5));
        ReflectionTestUtils.setField(policy, "instantExpandThreshold", 5);
        Instant start = Instant.parse("2026-12-01T00:00:00Z");
        policy.setClock(Clock.fixed(start, ZoneOffset.UTC));

        for (int count : new int[]{0, 1, 4}) {
            Booking b = new Booking();
            b.setId(UUID.randomUUID());
            b.setLastSearchAt(start);
            b.setLastSearchCandidatesCount(count);
            assertEquals(start, policy.nextSearchAvailableAt(b));
            assertTrue(policy.canSearchAgain(b));
        }

        Booking blocked = new Booking();
        blocked.setId(UUID.randomUUID());
        blocked.setLastSearchAt(start);
        blocked.setLastSearchCandidatesCount(2);
        when(repository.hasSelectableAcceptedOffers(blocked.getId(), UserService.ACTIVE_PROVIDER_STATUSES,
                UserService.ACTIVE_CUSTOMER_STATUSES)).thenReturn(true);
        assertFalse(policy.canSearchAgain(blocked));
    }

    @Test
    void waitDurationComesFromConfigurationAndNullCandidatesUsesWait() {
        BookingSearchPolicy policy = new BookingSearchPolicy(mock(BookingOfferRepository.class));
        ReflectionTestUtils.setField(policy, "searchWait", Duration.ofMinutes(7));
        Booking booking = new Booking();
        booking.setLastSearchAt(Instant.parse("2026-12-01T07:00:00Z"));
        assertEquals(booking.getLastSearchAt().plus(Duration.ofMinutes(7)), policy.nextSearchAvailableAt(booking));
    }
}
