package com.nhom6.motofix.service;

import com.nhom6.motofix.repository.BookingOfferRepository;
import com.nhom6.motofix.repository.BookingRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class OfferExpirationService {
    private final BookingOfferRepository offerRepository;
    private final BookingRepository bookingRepository;
    private final WebSocketSyncService webSocketSyncService;
    private Clock clock = Clock.systemDefaultZone();

    @Autowired(required = false)
    public void setClock(Clock clock) {
        this.clock = clock;
    }

    // One booking per transaction, so the scheduler never holds locks on several bookings.
    @Transactional
    public boolean expireIfDue(UUID offerId, UUID providerId) {
        var bookingId = offerRepository.findBookingIdForOffer(offerId).orElse(null);
        if (bookingId == null || bookingRepository.findByIdWithLock(bookingId).isEmpty()) return false;
        if (offerRepository.expirePendingIfDue(offerId, LocalDateTime.now(clock)) == 0) return false;
        webSocketSyncService.notifyOfferExpired(providerId, offerId, bookingId);
        webSocketSyncService.notifyPendingOfferExpiredForBooking(bookingId, offerId, providerId);
        return true;
    }
}
