package com.nhom6.motofix.job;

import com.nhom6.motofix.entity.BookingOffer;
import com.nhom6.motofix.enums.OfferStatus;
import com.nhom6.motofix.repository.BookingOfferRepository;
import com.nhom6.motofix.service.OfferExpirationService;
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
    private final OfferExpirationService expirationService;

    private java.time.Clock clock = java.time.Clock.systemDefaultZone();

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setClock(java.time.Clock clock) {
        this.clock = clock;
    }

    @Scheduled(fixedDelay = 60_000)
    public void expirePendingOffers() {
        LocalDateTime now = LocalDateTime.now(clock);
        List<BookingOffer> expired = bookingOfferRepository.findExpiredPendingOffers(OfferStatus.PENDING, now);
        if (expired.isEmpty()) {
            return;
        }
        int n = 0;
        for (BookingOffer o : expired) {
            if (o.getProvider() != null && o.getBooking() != null) {
                if (expirationService.expireIfDue(o.getId(), o.getProvider().getId())) n++;
            }
        }
        if (n > 0) log.info("Expired {} pending offers", n);
    }
}
