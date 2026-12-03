package com.nhom6.motofix;

import com.nhom6.motofix.config.WebSocketConfig;
import com.nhom6.motofix.entity.User;
import com.nhom6.motofix.repository.AuthSessionRepository;
import com.nhom6.motofix.repository.BookingRepository;
import com.nhom6.motofix.repository.ProviderProfileRepository;
import com.nhom6.motofix.repository.UserRepository;
import com.nhom6.motofix.security.JwtService;
import com.nhom6.motofix.service.AuthSessionService;
import com.nhom6.motofix.websocket.StompAuthChannelInterceptor;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.tomcat.autoconfigure.servlet.TomcatServletWebServerAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.DispatcherServletAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.messaging.converter.StringMessageConverter;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

import java.lang.reflect.Type;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

@SpringBootTest(classes = RefreshTokenStompTransportTests.TestServer.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class RefreshTokenStompTransportTests {
    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration({TomcatServletWebServerAutoConfiguration.class, DispatcherServletAutoConfiguration.class})
    @Import({WebSocketConfig.class, StompAuthChannelInterceptor.class})
    static class TestServer {
        @Bean
        JwtService jwtService(UserRepository users, AuthSessionRepository sessions) {
            return new JwtService(Base64.getEncoder().encodeToString(new byte[32]), 900_000, users,
                    new AuthSessionService(sessions, Duration.ofDays(30)));
        }

        @Bean
        CorsConfiguration authCorsConfiguration() {
            CorsConfiguration config = new CorsConfiguration();
            config.setAllowedOrigins(List.of());
            return config;
        }
    }

    @LocalServerPort int port;
    @Autowired JwtService jwt;
    @Autowired StompAuthChannelInterceptor interceptor;
    @Autowired SimpMessagingTemplate broker;
    @MockitoBean UserRepository users;
    @MockitoBean AuthSessionRepository sessions;
    @MockitoBean BookingRepository bookings;
    @MockitoBean ProviderProfileRepository providers;

    @Test
    void realTransportDeliversToAnActiveSubscriptionAndClosesAfterRevocation() throws Exception {
        User user = new User();
        user.setId(UUID.randomUUID());
        user.setCurrentRole("CUSTOMER");
        UUID sessionId = UUID.randomUUID();
        when(users.findById(user.getId())).thenReturn(Optional.of(user));
        when(sessions.isActive(sessionId, user.getId(), 0)).thenReturn(true);

        var client = new WebSocketStompClient(new StandardWebSocketClient());
        client.setMessageConverter(new StringMessageConverter());
        var headers = new StompHeaders();
        headers.set("Authorization", "Bearer " + jwt.generateToken(user, sessionId));
        var received = new CompletableFuture<String>();
        var closed = new CompletableFuture<Void>();
        try {
            var connection = client.connectAsync("ws://localhost:" + port + "/ws",
                    new WebSocketHttpHeaders(), headers, new StompSessionHandlerAdapter() {
                        @Override
                        public void handleTransportError(org.springframework.messaging.simp.stomp.StompSession session,
                                                         Throwable exception) {
                            closed.complete(null);
                        }
                    }).get(5, TimeUnit.SECONDS);
            String destination = "/topic/customers/" + user.getId();
            connection.subscribe(destination, new StompFrameHandler() {
                @Override
                public Type getPayloadType(StompHeaders headers) {
                    return String.class;
                }

                @Override
                public void handleFrame(StompHeaders headers, Object payload) {
                    received.complete((String) payload);
                }
            });
            assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
                while (!received.isDone()) {
                    broker.convertAndSend(destination, "booking-updated");
                    Thread.sleep(50);
                }
            });
            assertEquals("booking-updated", received.getNow(null));

            when(sessions.isActive(sessionId, user.getId(), 0)).thenReturn(false);
            interceptor.closeInvalidConnections();
            closed.get(5, TimeUnit.SECONDS);
            assertFalse(connection.isConnected());
        } finally {
            client.stop();
        }
    }
}
