package com.nhom6.motofix;

import com.nhom6.motofix.entity.User;
import com.nhom6.motofix.repository.AuthSessionRepository;
import com.nhom6.motofix.repository.BookingRepository;
import com.nhom6.motofix.repository.ProviderProfileRepository;
import com.nhom6.motofix.repository.UserRepository;
import com.nhom6.motofix.security.JwtService;
import com.nhom6.motofix.service.AuthSessionService;
import com.nhom6.motofix.websocket.StompAuthChannelInterceptor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;

import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class RefreshTokenStompTests {
    private final UUID session = UUID.randomUUID();
    private final User user = new User();
    private final UserRepository users = mock(UserRepository.class);
    private final AuthSessionRepository repository = mock(AuthSessionRepository.class);
    private final JwtService jwt = new JwtService(Base64.getEncoder().encodeToString(new byte[32]),
            900_000, users, new AuthSessionService(repository, Duration.ofDays(30)));
    private final MessageChannel channel = mock(MessageChannel.class);
    private final WebSocketSession socket = mock(WebSocketSession.class);
    private final StompAuthChannelInterceptor stomp = new StompAuthChannelInterceptor(jwt,
            mock(BookingRepository.class), mock(ProviderProfileRepository.class));
    private final WebSocketHandler handler = stomp.track(mock(WebSocketHandler.class));

    @BeforeEach
    void connectTransport() throws Exception {
        user.setId(UUID.randomUUID());
        user.setCurrentRole("CUSTOMER");
        when(users.findById(user.getId())).thenReturn(Optional.of(user));
        when(repository.isActive(session, user.getId(), 0)).thenReturn(true);
        when(socket.getId()).thenReturn("socket");
        handler.afterConnectionEstablished(socket);
    }

    @Test
    void revokedSessionBlocksInboundAndOutboundEvenWithSubscribedSocket() throws Exception {
        StompHeaderAccessor connect = connect(jwt.generateToken(user, session));
        StompHeaderAccessor subscription = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        subscription.setUser(connect.getUser());
        subscription.setDestination("/topic/customers/" + user.getId());
        assertNotNull(stomp.preSend(frame(subscription), channel));
        Message<byte[]> event = outbound();
        assertNotNull(stomp.guardDelivery(event));

        when(repository.isActive(session, user.getId(), 0)).thenReturn(false);
        var send = StompHeaderAccessor.create(StompCommand.SEND);
        send.setUser(connect.getUser());
        send.setDestination("/app/bookings/" + UUID.randomUUID() + "/chat");
        assertThrows(AccessDeniedException.class, () -> stomp.preSend(frame(send), channel));
        assertNull(stomp.guardDelivery(event));
        verify(socket).close(any(CloseStatus.class));
    }

    @Test
    void expiredConnectionIsClosedByThePeriodicCheck() throws Exception {
        var access = new JwtService.Access(user.getId(), session, 0, "CUSTOMER", Instant.now().minusSeconds(1));
        var jwtStub = mock(JwtService.class);
        when(jwtStub.parseAccess("signed")).thenReturn(access);
        var authentication = jwt.authenticate(jwt.parseAccess(jwt.generateToken(user, session)));
        when(jwtStub.authenticate(access)).thenReturn(authentication);
        when(jwtStub.requireUser(access)).thenThrow(new BadCredentialsException("Expired"));
        var expiredStomp = new StompAuthChannelInterceptor(jwtStub,
                mock(BookingRepository.class), mock(ProviderProfileRepository.class));
        expiredStomp.track(mock(WebSocketHandler.class)).afterConnectionEstablished(socket);
        var connect = StompHeaderAccessor.create(StompCommand.CONNECT);
        connect.setSessionId(socket.getId());
        connect.setNativeHeader("Authorization", "Bearer signed");
        expiredStomp.preSend(frame(connect), channel);
        expiredStomp.closeInvalidConnections();
        verify(socket).close(any(CloseStatus.class));
    }

    @Test
    void brokerDestinationsCannotBeUsedToPublishClientMessages() {
        var send = StompHeaderAccessor.create(StompCommand.SEND);
        send.setUser(connect(jwt.generateToken(user, session)).getUser());
        send.setDestination("/topic/customers/" + user.getId());
        assertThrows(AccessDeniedException.class, () -> stomp.preSend(frame(send), channel));
    }

    @Test
    void opaqueRefreshTokenCannotAuthenticateStomp() {
        assertThrows(BadCredentialsException.class, () -> connect("a".repeat(43)));
    }

    private StompHeaderAccessor connect(String token) {
        var connect = StompHeaderAccessor.create(StompCommand.CONNECT);
        connect.setSessionId(socket.getId());
        connect.setNativeHeader("Authorization", "Bearer " + token);
        assertNotNull(stomp.preSend(frame(connect), channel));
        return connect;
    }

    private static Message<byte[]> frame(StompHeaderAccessor accessor) {
        accessor.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    private Message<byte[]> outbound() {
        var accessor = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
        accessor.setSessionId(socket.getId());
        accessor.setDestination("/topic/customers/" + user.getId());
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }
}
