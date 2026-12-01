package com.nhom6.motofix;

import com.nhom6.motofix.dto.request.AcceptOfferRequest;
import com.nhom6.motofix.dto.respond.OfferResultResponse;
import com.nhom6.motofix.entity.Booking;
import com.nhom6.motofix.entity.BookingOffer;
import com.nhom6.motofix.entity.ProviderProfile;
import com.nhom6.motofix.entity.User;
import com.nhom6.motofix.enums.ApprovalStatus;
import com.nhom6.motofix.enums.BookingStatus;
import com.nhom6.motofix.enums.OfferStatus;
import com.nhom6.motofix.mapper.OfferMapper;
import com.nhom6.motofix.repository.BookingOfferRepository;
import com.nhom6.motofix.repository.BookingRepository;
import com.nhom6.motofix.repository.ProviderProfileRepository;
import com.nhom6.motofix.service.OfferService;
import com.nhom6.motofix.service.UserService;
import com.nhom6.motofix.service.WebSocketSyncService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OfferServiceUnitTests {

    @Mock
    private BookingOfferRepository offerRepository;

    @Mock
    private ProviderProfileRepository providerProfileRepository;

    @Mock
    private BookingRepository bookingRepository;

    @Mock
    private OfferMapper offerMapper;

    @Mock
    private WebSocketSyncService webSocketSyncService;

    @InjectMocks
    private OfferService offerService;

    @Test
    @DisplayName("OfferService.accept không quét lại vị trí, không đếm hay lấy lại toàn bộ danh sách offer")
    void accept_doesNotRescanOrQueryOfferList() {
        UUID userId = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();
        UUID offerId = UUID.randomUUID();

        User providerUser = new User();
        providerUser.setId(userId);
        providerUser.setCurrentRole("PROVIDER");
        providerUser.setFullName("Thợ Test");
        providerUser.setPhone("0901234567");

        ProviderProfile provider = new ProviderProfile();
        provider.setId(providerId);
        provider.setUser(providerUser);
        provider.setBusinessName("Tiệm Test");
        provider.setApprovalStatus(ApprovalStatus.APPROVED);
        provider.setActive(true);

        Booking booking = new Booking();
        booking.setId(bookingId);
        booking.setStatus(BookingStatus.SEARCHING);

        BookingOffer offer = new BookingOffer();
        offer.setId(offerId);
        offer.setBooking(booking);
        offer.setProvider(provider);
        offer.setStatus(OfferStatus.PENDING);
        offer.setExpiresAt(LocalDateTime.now().plusMinutes(5));

        when(providerProfileRepository.findIdByUserId(userId)).thenReturn(Optional.of(providerId));
        when(offerRepository.findBookingIdForProviderOffer(offerId, providerId)).thenReturn(Optional.of(bookingId));
        when(bookingRepository.findByIdWithLock(bookingId)).thenReturn(Optional.of(booking));
        when(providerProfileRepository.findByIdWithLock(providerId)).thenReturn(Optional.of(provider));
        when(bookingRepository.hasActiveBookings(providerId, UserService.ACTIVE_PROVIDER_STATUSES)).thenReturn(false);
        when(offerRepository.findByIdAndProvider_IdWithLock(offerId, providerId)).thenReturn(Optional.of(offer));
        when(offerRepository.save(offer)).thenReturn(offer);
        when(offerMapper.toOfferResultResponse(offer)).thenReturn(
                new OfferResultResponse(offerId, bookingId, OfferStatus.ACCEPTED, BigDecimal.valueOf(100000), BigDecimal.valueOf(150000), 10, "OK")
        );

        AcceptOfferRequest req = new AcceptOfferRequest(
                BigDecimal.valueOf(100000), BigDecimal.valueOf(150000), 10, "OK"
        );
        OfferResultResponse res = offerService.accept(offerId, req, providerUser);

        assertEquals(OfferStatus.ACCEPTED, res.status());
        verify(webSocketSyncService).notifyOfferAccepted(booking, offer, provider, providerUser);

        // Xác nhận không chạy lại hàm quét vị trí, không đếm và không truy vấn lại toàn bộ danh sách offer
        verify(providerProfileRepository, never()).findNearbyEligibleProviders(
                anyDouble(), anyDouble(), anyDouble(), any(), any(), anyInt(), any());
        verify(offerRepository, never()).countDistinctProvidersByBookingId(any());
        verify(offerRepository, never()).findByBookingIdAndStatusWithProvider(any(), any());
        verify(offerRepository, never()).findByBookingId(any());
    }
}
