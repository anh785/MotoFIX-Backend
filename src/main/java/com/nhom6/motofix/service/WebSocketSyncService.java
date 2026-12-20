package com.nhom6.motofix.service;

import com.nhom6.motofix.dto.respond.BookingOfferSummaryResponse;
import com.nhom6.motofix.dto.respond.IncomingOfferResponse;
import com.nhom6.motofix.dto.respond.OfferExpiredData;
import com.nhom6.motofix.dto.respond.SearchRoundResponse;
import com.nhom6.motofix.dto.respond.SearchAvailabilityResponse;
import com.nhom6.motofix.dto.respond.SyncEventPayload;
import com.nhom6.motofix.entity.Booking;
import com.nhom6.motofix.entity.BookingOffer;
import com.nhom6.motofix.entity.ProviderProfile;
import com.nhom6.motofix.entity.User;
import com.nhom6.motofix.enums.SyncEventType;
import com.nhom6.motofix.websocket.BookingSyncApplicationEvent;
import com.nhom6.motofix.websocket.OfferBatchPushApplicationEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class WebSocketSyncService {

    private final ApplicationEventPublisher eventPublisher;
    private final BookingSearchPolicy searchPolicy;
    private final com.nhom6.motofix.repository.BookingRepository bookingRepository;

    public void notifyProviderAvailabilityChanged(UUID providerId) {
        eventPublisher.publishEvent(new BookingSyncApplicationEvent(
                "/topic/providers/" + providerId + "/offers",
                SyncEventPayload.of(SyncEventType.PROVIDER_AVAILABILITY_CHANGED,
                        null, null, null, null, null, null, "/api/providers/me")));
    }

    public void notifyOfferRefreshed(UUID providerId, IncomingOfferResponse offer) {
        if (providerId == null || offer == null) return;
        eventPublisher.publishEvent(new BookingSyncApplicationEvent(
                "/topic/providers/" + providerId + "/offers",
                SyncEventPayload.of(SyncEventType.OFFER_REFRESHED, offer.bookingId(), offer.offerId(),
                        com.nhom6.motofix.enums.BookingStatus.SEARCHING, null, null,
                        "Thời hạn phản hồi offer đã được cập nhật", offer, "/api/providers/incoming-offers")));
    }

    private void notifySearchAvailability(Booking booking, boolean canSearchAgain) {
        if (booking.getStatus() != com.nhom6.motofix.enums.BookingStatus.SEARCHING) return;
        int round = searchPolicy.round(booking);
        double radiusKm = searchPolicy.radiusKm(booking);
        SearchAvailabilityResponse data = new SearchAvailabilityResponse(
                round,
                radiusKm,
                round,
                radiusKm,
                booking.getLastSearchAt(),
                searchPolicy.nextSearchAvailableAt(booking),
                canSearchAgain,
                booking.getLastSearchCandidatesCount());
        eventPublisher.publishEvent(new BookingSyncApplicationEvent("/topic/bookings/" + booking.getId(),
                SyncEventPayload.of(SyncEventType.SEARCH_ROUND_UPDATED, booking.getId(), booking.getStatus(),
                        null, null, "Điều kiện tìm kiếm đã được cập nhật", data,
                        "/api/bookings/" + booking.getId())));
    }

    /**
     * Thông báo cho thợ khi có offer cứu hộ mới trong vùng quét.
     * Destination: /topic/providers/{providerId}/offers
     */
    public void notifyOfferNew(UUID providerId, IncomingOfferResponse offer) {
        if (providerId == null || offer == null) return;
        String dest = "/topic/providers/" + providerId + "/offers";
        SyncEventPayload payload = SyncEventPayload.of(
                SyncEventType.OFFER_NEW,
                offer.bookingId(),
                offer.offerId(),
                com.nhom6.motofix.enums.BookingStatus.SEARCHING,
                null,
                null,
                "Có yêu cầu cứu hộ mới gần bạn",
                offer,
                "/api/providers/incoming-offers"
        );
        eventPublisher.publishEvent(new BookingSyncApplicationEvent(dest, payload));
    }

    public void notifyOffersNewBatch(UUID bookingId, List<BookingOffer> savedOffers) {
        if (savedOffers == null || savedOffers.isEmpty()) return;
        List<OfferBatchPushApplicationEvent.OfferPushTarget> pushTargets = new ArrayList<>(savedOffers.size());
        for (BookingOffer o : savedOffers) {
            UUID providerId = o.getProvider() != null ? o.getProvider().getId() : null;
            if (providerId == null) continue;
            IncomingOfferResponse offer = IncomingOfferResponse.from(o);
            String dest = "/topic/providers/" + providerId + "/offers";
            SyncEventPayload payload = SyncEventPayload.of(
                    SyncEventType.OFFER_NEW,
                    offer.bookingId(),
                    offer.offerId(),
                    com.nhom6.motofix.enums.BookingStatus.SEARCHING,
                    null,
                    null,
                    "Có yêu cầu cứu hộ mới gần bạn",
                    offer,
                    "/api/providers/incoming-offers"
            );
            eventPublisher.publishEvent(new BookingSyncApplicationEvent(dest, payload, true));
            pushTargets.add(new OfferBatchPushApplicationEvent.OfferPushTarget(providerId, offer.offerId(), payload.eventId()));
        }
        if (!pushTargets.isEmpty()) {
            eventPublisher.publishEvent(new OfferBatchPushApplicationEvent(bookingId, pushTargets));
        }
    }

    /**
     * Thông báo cho khách hàng và đồng bộ 2 danh sách của thợ khi thợ đồng ý nhận offer:
     * - /topic/bookings/{bookingId}: gửi BookingOfferSummaryResponse cho khách hàng.
     * - /topic/providers/{providerId}/offers: gửi IncomingOfferResponse để thợ chuyển offer từ PENDING sang ACCEPTED.
     */
    public void notifyOfferAccepted(Booking booking, BookingOffer offer, ProviderProfile provider, User providerUser) {
        if (booking == null || offer == null) return;
        ProviderProfile resolvedProvider = provider != null ? provider : offer.getProvider();
        String bookingDest = "/topic/bookings/" + booking.getId();
        BookingOfferSummaryResponse summary = BookingOfferSummaryResponse.from(
                offer,
                resolvedProvider,
                providerUser
        );
        SyncEventPayload customerPayload = SyncEventPayload.of(
                SyncEventType.OFFER_ACCEPTED,
                booking.getId(),
                offer.getId(),
                booking.getStatus(),
                null,
                providerUser != null ? providerUser.getId() : null,
                "Thợ đã phản hồi đồng ý cứu hộ",
                summary,
                "/api/bookings/" + booking.getId() + "/offers"
        );
        eventPublisher.publishEvent(new BookingSyncApplicationEvent(bookingDest, customerPayload));

        if (resolvedProvider != null && resolvedProvider.getId() != null) {
            String providerDest = "/topic/providers/" + resolvedProvider.getId() + "/offers";
            SyncEventPayload providerPayload = SyncEventPayload.of(
                    SyncEventType.OFFER_ACCEPTED,
                    booking.getId(),
                    offer.getId(),
                    booking.getStatus(),
                    null,
                    providerUser != null ? providerUser.getId() : null,
                    "Đã chấp nhận yêu cầu cứu hộ, đang chờ khách chọn",
                    IncomingOfferResponse.from(offer),
                    "/api/providers/accepted-offers"
            );
            eventPublisher.publishEvent(new BookingSyncApplicationEvent(providerDest, providerPayload));
        }
        // The newly ACCEPTED offer blocks expansion. No count or location query
        // is needed, and availability updates must not overwrite dispatch totals.
        notifySearchAvailability(booking, false);
    }

    public void notifyOfferDeclined(Booking booking, BookingOffer offer, ProviderProfile provider, User providerUser) {
        if (booking == null || offer == null) return;
        String bookingDest = "/topic/bookings/" + booking.getId();
        SyncEventPayload bookingPayload = SyncEventPayload.of(
                SyncEventType.OFFER_DECLINED,
                booking.getId(),
                offer.getId(),
                booking.getStatus(),
                null,
                providerUser != null ? providerUser.getId() : null,
                "Thợ đã từ chối yêu cầu cứu hộ",
                offer.getId(),
                "/api/bookings/" + booking.getId()
        );
        eventPublisher.publishEvent(new BookingSyncApplicationEvent(bookingDest, bookingPayload));

        ProviderProfile resolvedProvider = provider != null ? provider : offer.getProvider();
        if (resolvedProvider != null && resolvedProvider.getId() != null) {
            String providerDest = "/topic/providers/" + resolvedProvider.getId() + "/offers";
            SyncEventPayload providerPayload = SyncEventPayload.of(
                    SyncEventType.OFFER_DECLINED,
                    booking.getId(),
                    offer.getId(),
                    booking.getStatus(),
                    null,
                    providerUser != null ? providerUser.getId() : null,
                    "Đã từ chối yêu cầu cứu hộ",
                    offer.getId(),
                    "/api/providers/incoming-offers"
            );
            eventPublisher.publishEvent(new BookingSyncApplicationEvent(providerDest, providerPayload));
        }
    }

    public void notifyOfferAccepted(Booking booking, BookingOffer offer, User providerUser) {
        notifyOfferAccepted(booking, offer, offer != null ? offer.getProvider() : null, providerUser);
    }

    /**
     * Thông báo cập nhật vòng tìm kiếm và tổng số thợ đã gửi yêu cầu (totalProviders) khi mở rộng bán kính.
     * Destination: /topic/bookings/{bookingId}
     */
    public void notifySearchRoundUpdated(Booking booking, SearchRoundResponse searchRound, User actor) {
        if (booking == null || searchRound == null) return;
        String dest = "/topic/bookings/" + booking.getId();
        SyncEventPayload payload = SyncEventPayload.of(
                SyncEventType.SEARCH_ROUND_UPDATED,
                booking.getId(),
                booking.getStatus(),
                null,
                actor != null ? actor.getId() : null,
                searchRound.message(),
                searchRound,
                "/api/bookings/" + booking.getId()
        );
        eventPublisher.publishEvent(new BookingSyncApplicationEvent(dest, payload));
    }

    /**
     * Thông báo cho thợ khi offer của mình hết hạn (hoặc thợ khác đã được chọn / thợ tắt online / logout).
     * Destination: /topic/providers/{providerId}/offers
     */
    public void notifyOfferExpired(UUID providerId, UUID offerId, UUID bookingId) {
        if (providerId == null) return;
        String dest = "/topic/providers/" + providerId + "/offers";
        SyncEventPayload payload = SyncEventPayload.of(
                SyncEventType.OFFER_EXPIRED,
                bookingId,
                offerId,
                null,
                null,
                null,
                "Offer đã hết hiệu lực do khách đã chọn thợ khác, quá hạn hoặc thợ không còn online",
                offerId,
                "/api/providers/incoming-offers"
        );
        eventPublisher.publishEvent(new BookingSyncApplicationEvent(dest, payload));
    }

    /**
     * Thông báo cho khách hàng khi một offer hết hiệu lực hoặc thợ không còn online / logout / đã được chọn ở đơn khác.
     * Destination: /topic/bookings/{bookingId}
     */
    public void notifyOfferExpiredForBooking(UUID bookingId, UUID offerId, UUID providerId) {
        notifyPendingOfferExpiredForBooking(bookingId, offerId, providerId);
        if (bookingId != null && offerId != null) {
            bookingRepository.findById(bookingId).ifPresent(booking ->
                    notifySearchAvailability(booking, searchPolicy.canSearchAgain(booking)));
        }
    }

    public void notifyPendingOfferExpiredForBooking(UUID bookingId, UUID offerId, UUID providerId) {
        if (bookingId == null || offerId == null) return;
        String dest = "/topic/bookings/" + bookingId;
        SyncEventPayload payload = SyncEventPayload.of(
                SyncEventType.OFFER_EXPIRED,
                bookingId,
                offerId,
                com.nhom6.motofix.enums.BookingStatus.SEARCHING,
                null,
                null,
                "Một thợ không còn online hoặc offer đã hết hiệu lực",
                new OfferExpiredData(offerId, providerId, bookingId),
                "/api/bookings/" + bookingId + "/offers"
        );
        eventPublisher.publishEvent(new BookingSyncApplicationEvent(dest, payload));
    }

    public void notifyOfferExpiredForBooking(UUID bookingId, UUID offerId) {
        notifyOfferExpiredForBooking(bookingId, offerId, null);
    }

    /**
     * Thông báo khi khách hàng chọn thợ:
     * - Gửi tới /topic/bookings/{bookingId} (cho khách và thợ chính theo dõi)
     * - Gửi tới /topic/providers/{selectedProviderId}/offers (cho thợ được chọn biết kết quả qua kênh đã nghe trước khi được chọn)
     */
    public void notifyProviderSelected(Booking booking, UUID selectedProviderId, UUID selectedOfferId, User customer) {
        if (booking == null) return;
        String bookingDest = "/topic/bookings/" + booking.getId();
        SyncEventPayload payload = SyncEventPayload.of(
                SyncEventType.PROVIDER_SELECTED,
                booking.getId(),
                selectedOfferId,
                booking.getStatus(),
                null,
                customer != null ? customer.getId() : null,
                "Khách hàng đã chọn bạn làm thợ cứu hộ cho đơn này",
                selectedProviderId,
                "/api/bookings/" + booking.getId()
        );
        eventPublisher.publishEvent(new BookingSyncApplicationEvent(bookingDest, payload));

        if (selectedProviderId != null) {
            String provDest = "/topic/providers/" + selectedProviderId + "/offers";
            eventPublisher.publishEvent(new BookingSyncApplicationEvent(provDest, payload));
        }
    }

    public void notifyProviderSelected(Booking booking, UUID selectedProviderId, User customer) {
        notifyProviderSelected(booking, selectedProviderId, null, customer);
    }

    /**
     * Thông báo thay đổi trạng thái tiến trình di chuyển, hoàn thành, hủy đơn.
     * Destination: /topic/bookings/{bookingId}
     */
    public void notifyBookingStatusChanged(Booking booking, SyncEventType eventType, User actor, String message, Object data) {
        if (booking == null) return;
        String dest = "/topic/bookings/" + booking.getId();
        SyncEventPayload payload = SyncEventPayload.of(
                eventType,
                booking.getId(),
                booking.getStatus(),
                null,
                actor != null ? actor.getId() : null,
                message,
                data,
                "/api/bookings/" + booking.getId()
        );
        eventPublisher.publishEvent(new BookingSyncApplicationEvent(dest, payload));
    }

    /**
     * Thông báo các sự kiện báo giá: QUOTE_NEW, QUOTE_REVISED, QUOTE_ACCEPTED, QUOTE_ROLLBACK.
     * Destination: /topic/bookings/{bookingId}
     */
    public void notifyQuoteEvent(Booking booking, SyncEventType eventType, Integer quoteVersion, User actor, String message, Object quoteData) {
        if (booking == null) return;
        String dest = "/topic/bookings/" + booking.getId();
        SyncEventPayload payload = SyncEventPayload.of(
                eventType,
                booking.getId(),
                booking.getStatus(),
                quoteVersion,
                actor != null ? actor.getId() : null,
                message,
                quoteData,
                "/api/bookings/" + booking.getId() + "/quotes"
        );
        eventPublisher.publishEvent(new BookingSyncApplicationEvent(dest, payload));
    }

    /**
     * Thông báo tin nhắn chat mới theo booking.
     * Destination: /topic/bookings/{bookingId}/chat
     */
    public void notifyChatMessage(Booking booking, com.nhom6.motofix.dto.respond.ChatMessageResponse chatMessage) {
        if (booking == null || chatMessage == null) return;
        String dest = "/topic/bookings/" + booking.getId() + "/chat";
        String preview = (chatMessage.message() != null && !chatMessage.message().isBlank())
                ? chatMessage.message()
                : ("CALL".equals(chatMessage.messageType()) ? "Cuộc gọi thoại"
                : (chatMessage.mediaType() == com.nhom6.motofix.enums.MediaType.VIDEO ? "[Video]" : "[Hình ảnh]"));
        SyncEventPayload payload = SyncEventPayload.of(
                SyncEventType.CHAT_MESSAGE,
                booking.getId(),
                booking.getStatus(),
                null,
                chatMessage.senderId(),
                preview,
                chatMessage.withoutSignedUrl(),
                "/api/bookings/" + booking.getId() + "/messages"
        );
        eventPublisher.publishEvent(new BookingSyncApplicationEvent(dest, payload));
    }

    /**
     * Phát sự kiện cuộc gọi thoại Stream (VOICE_CALL_RINGING, VOICE_CALL_ACCEPTED, VOICE_CALL_ENDED).
     * Destination: /topic/bookings/{bookingId}
     */
    public void notifyVoiceCallEvent(
            Booking booking,
            SyncEventType eventType,
            com.nhom6.motofix.dto.respond.VoiceCallResponse call,
            UUID actorId
    ) {
        if (booking == null || call == null || eventType == null) return;
        String dest = "/topic/bookings/" + booking.getId();
        String message = switch (eventType) {
            case VOICE_CALL_RINGING -> "Cuộc gọi thoại đến";
            case VOICE_CALL_ACCEPTED -> "Cuộc gọi đã được kết nối";
            case VOICE_CALL_ENDED -> "Cuộc gọi đã kết thúc";
            default -> "Cập nhật cuộc gọi";
        };
        SyncEventPayload payload = SyncEventPayload.of(
                eventType,
                booking.getId(),
                booking.getStatus(),
                null,
                actorId,
                message,
                call,
                "/api/bookings/" + booking.getId() + "/voice-calls/active"
        );
        eventPublisher.publishEvent(new BookingSyncApplicationEvent(dest, payload));
    }

    /**
     * Phát vị trí GPS mới nhất của thợ được chọn khi đơn đang ở trạng thái PROVIDER_EN_ROUTE.
     * Destination: /topic/bookings/{bookingId}/location
     */
    public void notifyProviderLocationUpdated(
            Booking booking,
            com.nhom6.motofix.dto.respond.BookingProviderLocationResponse locationData,
            UUID providerUserId
    ) {
        if (booking == null || locationData == null) return;
        String dest = "/topic/bookings/" + booking.getId() + "/location";
        SyncEventPayload payload = SyncEventPayload.of(
                SyncEventType.PROVIDER_LOCATION_UPDATED,
                booking.getId(),
                booking.getStatus(),
                null,
                providerUserId,
                "Cập nhật vị trí thợ sửa xe",
                locationData,
                "/api/bookings/" + booking.getId() + "/provider-location"
        );
        eventPublisher.publishEvent(new BookingSyncApplicationEvent(dest, payload));
    }
}
