package com.nhom6.motofix.config;

import com.nhom6.motofix.websocket.StompAuthChannelInterceptor;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageHandler;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.messaging.support.ExecutorChannelInterceptor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketTransportRegistration;

@Configuration
@EnableWebSocketMessageBroker
@RequiredArgsConstructor
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    private final StompAuthChannelInterceptor stompAuthChannelInterceptor;
    private final CorsConfiguration authCorsConfiguration;

    @Value("${websocket.heartbeat.send-ms:10000}")
    private long heartbeatSendMs;

    @Value("${websocket.heartbeat.receive-ms:10000}")
    private long heartbeatReceiveMs;

    @Bean(name = "wsHeartbeatTaskScheduler")
    public ThreadPoolTaskScheduler wsHeartbeatTaskScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(2);
        scheduler.setThreadNamePrefix("ws-heartbeat-");
        scheduler.setRemoveOnCancelPolicy(true);
        scheduler.initialize();
        return scheduler;
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        String[] origins = authCorsConfiguration.getAllowedOrigins().toArray(String[]::new);
        // Endpoint WebSocket thuần
        registry.addEndpoint("/ws")
                .setAllowedOrigins(origins);

        // Endpoint hỗ trợ SockJS fallback khi client không hỗ trợ native WebSocket
        registry.addEndpoint("/ws")
                .setAllowedOrigins(origins)
                .withSockJS();
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        // Tiền tố cho các kênh phân phối sự kiện đồng bộ, bật STOMP heartbeat hai chiều
        registry.enableSimpleBroker("/topic", "/queue")
                .setHeartbeatValue(new long[]{heartbeatSendMs, heartbeatReceiveMs})
                .setTaskScheduler(wsHeartbeatTaskScheduler());

        // Tiền tố cho các message gửi từ client lên ứng dụng (nếu có)
        registry.setApplicationDestinationPrefixes("/app");

        // Tiền tố cho tin nhắn hướng người dùng cá nhân
        registry.setUserDestinationPrefix("/user");
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        // Đăng ký interceptor xác thực JWT và kiểm tra phân quyền đăng ký kênh (subscribe)
        registration.interceptors(stompAuthChannelInterceptor);
    }

    @Override
    public void configureClientOutboundChannel(ChannelRegistration registration) {
        registration.interceptors(new ExecutorChannelInterceptor() {
            @Override
            public Message<?> beforeHandle(Message<?> message, MessageChannel channel, MessageHandler handler) {
                return stompAuthChannelInterceptor.guardDelivery(message);
            }
        });
    }

    @Override
    public void configureWebSocketTransport(WebSocketTransportRegistration registration) {
        registration.addDecoratorFactory(stompAuthChannelInterceptor::track);
    }
}
