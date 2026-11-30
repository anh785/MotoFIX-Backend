package com.nhom6.motofix.job;

import com.nhom6.motofix.entity.BookingOffer;
import com.nhom6.motofix.enums.OfferStatus;
import com.nhom6.motofix.repository.BookingOfferRepository;
import com.nhom6.motofix.service.WebSocketSyncService;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
public class OfferExpirationJob {
    private final BookingOfferRepository bookingOfferRepository;
    private final WebSocketSyncService webSocketSyncService;

    @Scheduled(fixedDelay = 60_000)
    @Transactional
    public void expirePendingOffers() {
        LocalDateTime now = LocalDateTime.now();
        List<BookingOffer> expired = bookingOfferRepository.findExpiredPendingOffers(OfferStatus.PENDING, now);
        if (expired.isEmpty()) {
            return;
        }
        int n = bookingOfferRepository.expireOffers(OfferStatus.PENDING, OfferStatus.EXPIRED, now);
        for (BookingOffer o : expired) {
            if (o.getProvider() != null && o.getBooking() != null) {
                webSocketSyncService.notifyOfferExpired(o.getProvider().getId(), o.getId(), o.getBooking().getId());
            }
        }
        if (n > 0) log.info("Expired {} pending offers", n);
    }
}
