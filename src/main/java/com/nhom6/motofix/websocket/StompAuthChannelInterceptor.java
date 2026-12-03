package com.nhom6.motofix.websocket;

import com.nhom6.motofix.entity.Booking;
import com.nhom6.motofix.entity.ProviderProfile;
import com.nhom6.motofix.entity.User;
import com.nhom6.motofix.repository.BookingRepository;
import com.nhom6.motofix.repository.ProviderProfileRepository;
import com.nhom6.motofix.security.JwtService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.Authentication;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.WebSocketHandlerDecorator;

import java.io.IOException;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Slf4j
@Component
@RequiredArgsConstructor
public class StompAuthChannelInterceptor implements ChannelInterceptor {

    private final JwtService jwtService;
    private final BookingRepository bookingRepository;
    private final ProviderProfileRepository providerProfileRepository;

    private static final Pattern BOOKING_TOPIC_PATTERN = Pattern.compile("^/topic/bookings/([a-fA-F0-9\\-]+)(/.*)?$");
    private static final Pattern CUSTOMER_TOPIC_PATTERN = Pattern.compile("^/topic/customers/([a-fA-F0-9\\-]+)(/.*)?$");
    private static final Pattern PROVIDER_TOPIC_PATTERN = Pattern.compile("^/topic/providers/([a-fA-F0-9\\-]+)(/.*)?$");

    private final Map<String, Connection> connections = new ConcurrentHashMap<>();

    private static final class Connection {
        private final WebSocketSession socket;
        private volatile JwtService.Access access;

        private Connection(WebSocketSession socket) {
            this.socket = socket;
        }
    }

    public WebSocketHandler track(WebSocketHandler handler) {
        return new WebSocketHandlerDecorator(handler) {
            @Override
            public void afterConnectionEstablished(WebSocketSession session) throws Exception {
                connections.put(session.getId(), new Connection(session));
                try {
                    super.afterConnectionEstablished(session);
                } catch (Exception e) {
                    connections.remove(session.getId());
                    throw e;
                }
            }

            @Override
            public void afterConnectionClosed(WebSocketSession session, CloseStatus status) throws Exception {
                connections.remove(session.getId());
                super.afterConnectionClosed(session, status);
            }
        };
    }

    @Override
    @Transactional(readOnly = true)
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null || accessor.getCommand() == null) {
            return message;
        }
        if (accessor.isMutable()) {
            handleFrame(accessor);
            return message;
        }
        StompHeaderAccessor mutable = StompHeaderAccessor.wrap(message);
        mutable.setLeaveMutable(true);
        handleFrame(mutable);
        return MessageBuilder.createMessage(message.getPayload(), mutable.getMessageHeaders());
    }

    private void handleFrame(StompHeaderAccessor accessor) {
        switch (accessor.getCommand()) {
            case CONNECT, STOMP -> handleConnect(accessor);
            case SUBSCRIBE -> handleSubscribe(accessor, requireUser(accessor));
            case SEND -> {
                requireUser(accessor);
                String destination = accessor.getDestination();
                if (destination == null || !destination.startsWith("/app/")) {
                    throw new AccessDeniedException("Clients may only send to application destinations");
                }
            }
            default -> { }
        }
    }

    private void handleConnect(StompHeaderAccessor accessor) {
        String header = accessor.getFirstNativeHeader("Authorization");
        if (header == null || header.isBlank()) {
            header = accessor.getFirstNativeHeader("token");
        }
        if (header == null || header.isBlank()) {
            header = accessor.getPasscode();
        }
        accessor.removeNativeHeader("Authorization");
        accessor.removeNativeHeader("token");
        accessor.removeNativeHeader("passcode");
        if (header == null || header.isBlank()) {
            throw new BadCredentialsException("Missing access token");
        }

        JwtService.Access access = jwtService.parseAccess(header.startsWith("Bearer ") ? header.substring(7) : header);
        Authentication authentication = jwtService.authenticate(access);
        String connectionId = accessor.getSessionId();
        Connection connection = connectionId == null ? null : connections.get(connectionId);
        if (connection != null) {
            if (connection.access != null) {
                throw new AccessDeniedException("STOMP session is already authenticated");
            }
            connection.access = access;
        }
        accessor.setUser(authentication);
    }

    private User requireUser(StompHeaderAccessor accessor) {
        if (!(accessor.getUser() instanceof Authentication authentication)
                || !(authentication.getDetails() instanceof JwtService.Access access)) {
            throw new AccessDeniedException("Unauthenticated STOMP frame");
        }
        try {
            return jwtService.requireUser(access);
        } catch (BadCredentialsException e) {
            throw new AccessDeniedException("Invalid or expired STOMP session");
        }
    }

    public Message<?> guardDelivery(Message<?> message) {
        if (SimpMessageHeaderAccessor.getMessageType(message.getHeaders()) != SimpMessageType.MESSAGE) {
            return message;
        }
        String id = SimpMessageHeaderAccessor.getSessionId(message.getHeaders());
        Connection connection = id == null ? null : connections.get(id);
        return connection != null && connection.access != null && isValid(connection) ? message : null;
    }

    @Scheduled(fixedDelay = 5000)
    public void closeInvalidConnections() {
        connections.values().stream().filter(connection -> connection.access != null).forEach(this::isValid);
    }

    private boolean isValid(Connection connection) {
        try {
            jwtService.requireUser(connection.access);
            return true;
        } catch (BadCredentialsException e) {
            try {
                connection.socket.close(CloseStatus.POLICY_VIOLATION.withReason("Invalid or expired access token"));
            } catch (IOException e2) {
                log.debug("Could not close WebSocket {}", connection.socket.getId());
            }
            return false;
        }
    }

    private void handleSubscribe(StompHeaderAccessor accessor, User user) {

        String destination = accessor.getDestination();
        if (destination == null || destination.isBlank()) {
            throw new AccessDeniedException("Missing subscription destination");
        }

        // 1. Kiểm tra quyền truy cập /topic/bookings/{bookingId} và /topic/bookings/{bookingId}/** (ví dụ /chat)
        Matcher bookingMatcher = BOOKING_TOPIC_PATTERN.matcher(destination);
        if (bookingMatcher.matches()) {
            UUID bookingId = UUID.fromString(bookingMatcher.group(1));
            String subPath = bookingMatcher.group(2);
            Booking booking = bookingRepository.findByIdWithCustomerAndProvider(bookingId).orElse(null);

            if (booking != null) {
                boolean isCustomer = booking.getCustomer() != null && booking.getCustomer().getId().equals(user.getId());
                boolean isAssignedProvider = booking.getProvider() != null
                        && booking.getProvider().getUser() != null
                        && booking.getProvider().getUser().getId().equals(user.getId());

                if (!isCustomer && !isAssignedProvider) {
                    log.warn("Access denied for user {} subscribing to booking topic {} (admin is restricted from personal booking topics)", user.getId(), destination);
                    throw new AccessDeniedException("You are not authorized to subscribe to booking " + bookingId);
                }

                // Nếu đăng ký kênh chat (/topic/bookings/{id}/chat): Chưa chọn thợ (SEARCHING) thì không mở chat
                if ("/chat".equalsIgnoreCase(subPath) && booking.getStatus() == com.nhom6.motofix.enums.BookingStatus.SEARCHING) {
                    log.warn("Access denied for user {} subscribing to chat on SEARCHING booking {}", user.getId(), bookingId);
                    throw new AccessDeniedException("Chat is not available while booking is in SEARCHING status");
                }

                // Nếu đăng ký kênh theo dõi vị trí (/topic/bookings/{id}/location): Chỉ mở khi thợ đang di chuyển (PROVIDER_EN_ROUTE)
                if ("/location".equalsIgnoreCase(subPath) && booking.getStatus() != com.nhom6.motofix.enums.BookingStatus.PROVIDER_EN_ROUTE) {
                    log.warn("Access denied for user {} subscribing to location on booking {} in status {}", user.getId(), bookingId, booking.getStatus());
                    throw new AccessDeniedException("Location tracking is only available when provider is en-route");
                }
            } else {
                log.warn("Booking not found for user {} subscribing to topic {}", user.getId(), destination);
                throw new AccessDeniedException("Booking not found for topic " + destination);
            }
            return;
        }

        // 2. Kiểm tra quyền truy cập /topic/customers/{userId}/**
        Matcher customerMatcher = CUSTOMER_TOPIC_PATTERN.matcher(destination);
        if (customerMatcher.matches()) {
            UUID targetUserId = UUID.fromString(customerMatcher.group(1));
            if (!user.getId().equals(targetUserId)) {
                log.warn("Access denied for user {} subscribing to customer topic {}", user.getId(), destination);
                throw new AccessDeniedException("You are not authorized to subscribe to customer topic " + destination);
            }
            return;
        }

        // 3. Kiểm tra quyền truy cập /topic/providers/{providerId}/**
        Matcher providerMatcher = PROVIDER_TOPIC_PATTERN.matcher(destination);
        if (providerMatcher.matches()) {
            UUID providerId = UUID.fromString(providerMatcher.group(1));
            ProviderProfile profile = providerProfileRepository.findByIdWithUser(providerId).orElse(null);

            if (profile != null) {
                boolean isOwner = profile.getUser() != null && profile.getUser().getId().equals(user.getId());
                if (!isOwner) {
                    log.warn("Access denied for user {} subscribing to provider topic {}", user.getId(), destination);
                    throw new AccessDeniedException("You are not authorized to subscribe to provider topic " + destination);
                }
            } else {
                throw new AccessDeniedException("Provider profile not found for topic " + destination);
            }
            return;
        }
        throw new AccessDeniedException("Unsupported subscription destination");
    }
}
