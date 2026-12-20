package com.nhom6.motofix.websocket;

import com.nhom6.motofix.dto.respond.SyncEventPayload;
import com.nhom6.motofix.entity.Booking;
import com.nhom6.motofix.entity.ProviderProfile;
import com.nhom6.motofix.enums.BookingStatus;
import com.nhom6.motofix.enums.SyncEventType;
import com.nhom6.motofix.repository.BookingRepository;
import com.nhom6.motofix.repository.ProviderProfileRepository;
import com.nhom6.motofix.repository.UserPushTokenRepository;
import com.nhom6.motofix.service.ExpoPushClient.ExpoPushMessage;
import com.nhom6.motofix.service.PushNotificationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Slf4j
@Component
@RequiredArgsConstructor
public class PushNotificationEventListener {

    private static final String CHANNEL_OFFERS = "rescue_offers_v2";
    private static final String CHANNEL_CHAT = "chat_messages_v2";
    private static final String CHANNEL_UPDATES = "booking_updates_v2";
    private static final String CHANNEL_VOICE = "voice_calls_v1";

    private final BookingRepository bookingRepository;
    private final ProviderProfileRepository providerProfileRepository;
    private final UserPushTokenRepository userPushTokenRepository;
    private final PushNotificationService pushNotificationService;

    @Async("pushTaskExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onBookingSyncEvent(BookingSyncApplicationEvent event) {
        if (event == null || event.destination() == null || event.payload() == null || event.skipPush()) {
            return;
        }
        try {
            dispatchEvent(event.destination(), event.payload());
        } catch (RuntimeException ex) {
            log.warn("Push notification listener error for event {}: {}",
                    event.payload().eventType(), ex.getClass().getSimpleName());
        }
    }

    @Async("pushTaskExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onOfferBatchPushEvent(OfferBatchPushApplicationEvent event) {
        if (event == null || event.targets() == null || event.targets().isEmpty()
                || !pushNotificationService.isPushEnabled()) {
            return;
        }
        try {
            List<UUID> providerIds = event.targets().stream()
                    .map(OfferBatchPushApplicationEvent.OfferPushTarget::providerId)
                    .filter(id -> id != null)
                    .distinct()
                    .toList();
            if (providerIds.isEmpty()) {
                return;
            }
            List<Object[]> rows = userPushTokenRepository.findActiveProviderPushTokensByProviderIds(providerIds);
            if (rows.isEmpty()) {
                return;
            }
            Map<UUID, List<String>> tokensByProvider = new HashMap<>();
            for (Object[] row : rows) {
                UUID providerId = (UUID) row[0];
                String token = (String) row[1];
                if (providerId != null && token != null && !token.isBlank()) {
                    tokensByProvider.computeIfAbsent(providerId, ignored -> new ArrayList<>()).add(token);
                }
            }
            List<ExpoPushMessage> messages = new ArrayList<>();
            for (OfferBatchPushApplicationEvent.OfferPushTarget target : event.targets()) {
                List<String> tokens = tokensByProvider.get(target.providerId());
                if (tokens == null || tokens.isEmpty()) {
                    continue;
                }
                Map<String, Object> data = new HashMap<>();
                if (target.eventId() != null)
                    data.put("eventId", target.eventId().toString());
                data.put("eventType", SyncEventType.OFFER_NEW.name());
                if (event.bookingId() != null)
                    data.put("bookingId", event.bookingId().toString());
                if (target.offerId() != null)
                    data.put("offerId", target.offerId().toString());
                data.put("status", BookingStatus.SEARCHING.name());
                data.put("targetRole", "PROVIDER");
                data.put("openChat", false);
                for (String token : tokens) {
                    messages.add(new ExpoPushMessage(
                            token,
                            "Có yêu cầu cứu hộ mới",
                            "Khách hàng gần bạn đang cần hỗ trợ cứu hộ.",
                            CHANNEL_OFFERS,
                            "default",
                            "high",
                            data));
                }
            }
            if (!messages.isEmpty()) {
                pushNotificationService.sendBatchMessages(messages, "OFFER_NEW batch booking=" + event.bookingId());
            }
        } catch (RuntimeException ex) {
            log.warn("Push notification batch listener error for booking {}: {}",
                    event.bookingId(), ex.getClass().getSimpleName());
        }
    }

    void dispatchEvent(String destination, SyncEventPayload payload) {
        SyncEventType type = payload.eventType();
        if (type == null) {
            return;
        }

        // 1. Provider offer topic (/topic/providers/{providerId}/offers)
        if (destination.startsWith("/topic/providers/") && destination.endsWith("/offers")) {
            UUID providerId = extractProviderIdFromOfferTopic(destination);
            if (providerId == null)
                return;

            if (type == SyncEventType.OFFER_NEW) {
                ProviderProfile profile = providerProfileRepository.findById(providerId).orElse(null);
                if (profile == null || profile.getUser() == null)
                    return;
                pushNotificationService.sendToUserRole(
                        profile.getUser().getId(),
                        "PROVIDER",
                        "Có yêu cầu cứu hộ mới",
                        "Khách hàng gần bạn đang cần hỗ trợ cứu hộ.",
                        CHANNEL_OFFERS,
                        buildData(payload, "PROVIDER", false));
            } else if (type == SyncEventType.PROVIDER_SELECTED) {
                ProviderProfile profile = providerProfileRepository.findById(providerId).orElse(null);
                if (profile == null || profile.getUser() == null)
                    return;
                pushNotificationService.sendToUserRole(
                        profile.getUser().getId(),
                        "PROVIDER",
                        "Khách hàng đã chọn bạn",
                        "Mở ứng dụng để bắt đầu di chuyển đến vị trí khách hàng.",
                        CHANNEL_OFFERS,
                        buildData(payload, "PROVIDER", false));
            }
            return;
        }

        // 2. Chat topic (/topic/bookings/{bookingId}/chat)
        if (destination.startsWith("/topic/bookings/") && destination.endsWith("/chat")) {
            if (type != SyncEventType.CHAT_MESSAGE || payload.bookingId() == null)
                return;
            // Suppress duplicate chat push for voice call log entries
            if (payload.data() instanceof com.nhom6.motofix.dto.respond.ChatMessageResponse cmr
                    && "CALL".equalsIgnoreCase(cmr.messageType())) {
                return;
            }
            Booking booking = bookingRepository.findByIdWithCustomerAndProvider(payload.bookingId()).orElse(null);
            if (booking == null)
                return;
            sendToCounterparty(
                    booking,
                    payload.actorId(),
                    "Tin nhắn mới",
                    "Bạn có tin nhắn mới trong đơn cứu hộ.",
                    CHANNEL_CHAT,
                    payload,
                    true);
            return;
        }

        // 3. Booking lifecycle topic (/topic/bookings/{bookingId})
        if (!destination.startsWith("/topic/bookings/") || destination.endsWith("/location")) {
            return;
        }
        if (payload.bookingId() == null) {
            return;
        }

        Booking booking = bookingRepository.findByIdWithCustomerAndProvider(payload.bookingId()).orElse(null);
        if (booking == null) {
            return;
        }

        UUID customerUserId = booking.getCustomer() != null ? booking.getCustomer().getId() : null;
        UUID providerUserId = (booking.getProvider() != null && booking.getProvider().getUser() != null)
                ? booking.getProvider().getUser().getId()
                : null;

        switch (type) {
            case OFFER_ACCEPTED -> {
                if (customerUserId != null && !customerUserId.equals(payload.actorId())) {
                    pushNotificationService.sendToUserRole(
                            customerUserId,
                            "CUSTOMER",
                            "Có thợ đồng ý nhận yêu cầu",
                            "Một thợ sửa xe vừa gửi báo giá dự kiến cho bạn.",
                            CHANNEL_UPDATES,
                            buildData(payload, "CUSTOMER", false));
                }
            }
            case BOOKING_STATUS_CHANGED -> {
                StatusCopy copy = statusCopy(payload.status());
                if (copy != null && customerUserId != null && !customerUserId.equals(payload.actorId())) {
                    pushNotificationService.sendToUserRole(
                            customerUserId,
                            "CUSTOMER",
                            copy.title(),
                            copy.body(),
                            CHANNEL_UPDATES,
                            buildData(payload, "CUSTOMER", false));
                }
            }
            case QUOTE_NEW -> {
                if (customerUserId != null && !customerUserId.equals(payload.actorId())) {
                    pushNotificationService.sendToUserRole(
                            customerUserId,
                            "CUSTOMER",
                            "Có báo giá sửa chữa mới",
                            "Thợ đã gửi báo giá chi tiết. Chạm để xem và duyệt.",
                            CHANNEL_UPDATES,
                            buildData(payload, "CUSTOMER", false));
                }
            }
            case QUOTE_REVISED -> {
                if (customerUserId != null && !customerUserId.equals(payload.actorId())) {
                    pushNotificationService.sendToUserRole(
                            customerUserId,
                            "CUSTOMER",
                            "Báo giá sửa chữa đã thay đổi",
                            "Thợ vừa điều chỉnh báo giá cho đơn cứu hộ của bạn.",
                            CHANNEL_UPDATES,
                            buildData(payload, "CUSTOMER", false));
                }
            }
            case QUOTE_ROLLBACK -> {
                if (customerUserId != null && !customerUserId.equals(payload.actorId())) {
                    pushNotificationService.sendToUserRole(
                            customerUserId,
                            "CUSTOMER",
                            "Báo giá điều chỉnh đã được hủy",
                            "Đơn tiếp tục áp dụng báo giá đã duyệt trước đó.",
                            CHANNEL_UPDATES,
                            buildData(payload, "CUSTOMER", false));
                }
            }
            case QUOTE_ACCEPTED -> {
                if (providerUserId != null && !providerUserId.equals(payload.actorId())) {
                    pushNotificationService.sendToUserRole(
                            providerUserId,
                            "PROVIDER",
                            "Khách hàng đã duyệt báo giá",
                            "Bạn có thể bắt đầu sửa chữa cho đơn cứu hộ.",
                            CHANNEL_UPDATES,
                            buildData(payload, "PROVIDER", false));
                }
            }
            case BOOKING_COMPLETED_REPAIR -> {
                if (customerUserId != null && !customerUserId.equals(payload.actorId())) {
                    pushNotificationService.sendToUserRole(
                            customerUserId,
                            "CUSTOMER",
                            "Sửa chữa hoàn tất, chờ thanh toán",
                            "Thợ đã hoàn thành sửa chữa. Vui lòng kiểm tra và thanh toán.",
                            CHANNEL_UPDATES,
                            buildData(payload, "CUSTOMER", false));
                }
            }
            case PAYMENT_CONFIRMED -> sendToCounterparty(
                    booking,
                    payload.actorId(),
                    "Thanh toán đã được xác nhận",
                    "Đơn cứu hộ đã hoàn tất thanh toán.",
                    CHANNEL_UPDATES,
                    payload,
                    false);
            case BOOKING_CANCELLED -> sendToCounterparty(
                    booking,
                    payload.actorId(),
                    "Đơn cứu hộ đã bị hủy",
                    "Một đơn cứu hộ liên quan đến bạn vừa được hủy.",
                    CHANNEL_UPDATES,
                    payload,
                    false);
            case VOICE_CALL_RINGING -> {
                if (payload.data() instanceof com.nhom6.motofix.dto.respond.VoiceCallResponse call
                        && call.calleeId() != null) {
                    String calleeRole = "PROVIDER".equalsIgnoreCase(call.calleeRole()) ? "PROVIDER" : "CUSTOMER";
                    Map<String, Object> data = buildData(payload, calleeRole, false);
                    data.put("callId", call.id() != null ? call.id().toString() : null);
                    data.put("openCall", true);
                    String callerName = call.callerName() != null && !call.callerName().isBlank()
                            ? call.callerName() : "Đối phương";
                    pushNotificationService.sendToUserRole(
                            call.calleeId(),
                            calleeRole,
                            "Cuộc gọi thoại đến",
                            callerName + " đang gọi cho bạn trong đơn cứu hộ.",
                            CHANNEL_VOICE,
                            data);
                }
            }
            case VOICE_CALL_ENDED -> {
                if (payload.data() instanceof com.nhom6.motofix.dto.respond.VoiceCallResponse call
                        && call.status() == com.nhom6.motofix.enums.VoiceCallStatus.MISSED
                        && call.calleeId() != null) {
                    String calleeRole = "PROVIDER".equalsIgnoreCase(call.calleeRole()) ? "PROVIDER" : "CUSTOMER";
                    Map<String, Object> data = buildData(payload, calleeRole, true);
                    data.put("callId", call.id() != null ? call.id().toString() : null);
                    data.put("openCall", false);
                    String callerName = call.callerName() != null && !call.callerName().isBlank()
                            ? call.callerName() : "Đối phương";
                    pushNotificationService.sendToUserRole(
                            call.calleeId(),
                            calleeRole,
                            "Cuộc gọi nhỡ",
                            "Bạn có một cuộc gọi nhỡ từ " + callerName + ".",
                            CHANNEL_VOICE,
                            data);
                }
            }
            default -> {
                // Intentionally ignore high-frequency location/search/internal offer lifecycle
                // events
            }
        }
    }

    private void sendToCounterparty(
            Booking booking,
            UUID actorId,
            String title,
            String body,
            String channelId,
            SyncEventPayload payload,
            boolean openChat) {
        UUID customerUserId = booking.getCustomer() != null ? booking.getCustomer().getId() : null;
        UUID providerUserId = (booking.getProvider() != null && booking.getProvider().getUser() != null)
                ? booking.getProvider().getUser().getId()
                : null;

        if (customerUserId != null && !customerUserId.equals(actorId)) {
            pushNotificationService.sendToUserRole(
                    customerUserId,
                    "CUSTOMER",
                    title,
                    body,
                    channelId,
                    buildData(payload, "CUSTOMER", openChat));
        }
        if (providerUserId != null && !providerUserId.equals(actorId)) {
            pushNotificationService.sendToUserRole(
                    providerUserId,
                    "PROVIDER",
                    title,
                    body,
                    channelId,
                    buildData(payload, "PROVIDER", openChat));
        }
    }

    private static Map<String, Object> buildData(
            SyncEventPayload payload,
            String targetRole,
            boolean openChat) {
        Map<String, Object> data = new HashMap<>();
        if (payload.eventId() != null)
            data.put("eventId", payload.eventId().toString());
        if (payload.eventType() != null)
            data.put("eventType", payload.eventType().name());
        if (payload.bookingId() != null)
            data.put("bookingId", payload.bookingId().toString());
        if (payload.offerId() != null)
            data.put("offerId", payload.offerId().toString());
        if (payload.status() != null)
            data.put("status", payload.status().name());
        data.put("targetRole", targetRole);
        data.put("openChat", openChat);
        return data;
    }

    private static UUID extractProviderIdFromOfferTopic(String destination) {
        // Format: /topic/providers/{providerId}/offers
        String[] parts = destination.split("/");
        if (parts.length == 5 && "providers".equals(parts[2]) && "offers".equals(parts[4])) {
            try {
                return UUID.fromString(parts[3]);
            } catch (IllegalArgumentException ignored) {
                return null;
            }
        }
        return null;
    }

    private record StatusCopy(String title, String body) {
    }

    private static StatusCopy statusCopy(BookingStatus status) {
        if (status == null)
            return null;
        return switch (status) {
            case PROVIDER_EN_ROUTE -> new StatusCopy(
                    "Thợ đang trên đường đến",
                    "Thợ sửa xe đã xuất phát tới vị trí của bạn.");
            case INSPECTING -> new StatusCopy(
                    "Thợ đã đến nơi",
                    "Thợ đang kiểm tra tình trạng xe và sẽ sớm gửi báo giá.");
            case IN_PROGRESS -> new StatusCopy(
                    "Đang tiến hành sửa chữa",
                    "Thợ đang thực hiện sửa chữa theo báo giá đã duyệt.");
            case WAITING_PAYMENT -> new StatusCopy(
                    "Sửa chữa hoàn tất",
                    "Vui lòng kiểm tra xe và tiến hành thanh toán cho thợ.");
            default -> null;
        };
    }
}
