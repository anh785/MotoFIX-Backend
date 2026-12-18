package com.nhom6.motofix.service;

import com.nhom6.motofix.entity.Booking;
import com.nhom6.motofix.enums.BookingStatus;
import com.nhom6.motofix.repository.BookingOfferRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

@Component
@RequiredArgsConstructor
public class BookingSearchPolicy {
    private final BookingOfferRepository offerRepository;

    @Value("${booking.search-wait:5m}")
    private Duration searchWait = Duration.ofMinutes(5);

    @Value("${booking.search-instant-threshold:5}")
    private int instantExpandThreshold = 5;

    private Clock clock = Clock.systemDefaultZone();

    @Autowired(required = false)
    public void setClock(Clock clock) {
        this.clock = clock;
    }

    public Duration getSearchWait() {
        return searchWait;
    }

    public int getInstantExpandThreshold() {
        return instantExpandThreshold;
    }

    public int round(Booking booking) {
        return booking.getSearchRound() == null ? 1 : booking.getSearchRound();
    }

    public double radiusKm(Booking booking) {
        return radiusKm(round(booking));
    }

    public double radiusKm(int round) {
        return switch (round) {
            case 1 -> 3.0;
            case 2 -> 6.0;
            case 3 -> 10.0;
            default -> throw new IllegalArgumentException("Invalid search round: " + round);
        };
    }

    public boolean isInstantExpandEligible(Booking booking) {
        return booking != null
                && booking.getLastSearchCandidatesCount() != null
                && booking.getLastSearchCandidatesCount() < instantExpandThreshold;
    }

    public Instant nextSearchAvailableAt(Booking booking) {
        if (round(booking) >= 3 || booking.getLastSearchAt() == null) {
            return null;
        }
        if (isInstantExpandEligible(booking)) {
            return booking.getLastSearchAt();
        }
        return booking.getLastSearchAt().plus(searchWait);
    }

    public boolean canSearchAgain(Booking booking) {
        Instant next = nextSearchAvailableAt(booking);
        return booking.getStatus() == BookingStatus.SEARCHING
                && next != null && !Instant.now(clock).isBefore(next)
                && !hasSelectableAccepted(booking);
    }

    public boolean hasSelectableAccepted(Booking booking) {
        return offerRepository.hasSelectableAcceptedOffers(booking.getId(),
                UserService.ACTIVE_PROVIDER_STATUSES, UserService.ACTIVE_CUSTOMER_STATUSES);
    }
}
