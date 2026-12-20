package com.nhom6.motofix.service;

import com.nhom6.motofix.dto.request.RegisterPushTokenRequest;
import com.nhom6.motofix.entity.User;
import com.nhom6.motofix.entity.UserPushToken;
import com.nhom6.motofix.exception.UnauthorizedException;
import com.nhom6.motofix.repository.UserPushTokenRepository;
import com.nhom6.motofix.repository.UserRepository;
import com.nhom6.motofix.service.ExpoPushClient.ExpoPushMessage;
import com.nhom6.motofix.service.ExpoPushClient.ExpoPushTicket;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class PushNotificationService {

    private final UserPushTokenRepository pushTokenRepository;
    private final UserRepository userRepository;
    private final ExpoPushClient expoPushClient;
    private final PlatformTransactionManager transactionManager;

    @Value("${push.expo.enabled:true}")
    private boolean pushEnabled;

    public boolean isPushEnabled() {
        return pushEnabled;
    }

    @Transactional
    public void registerToken(User currentUser, RegisterPushTokenRequest request) {
        if (currentUser == null) {
            throw new UnauthorizedException("User is not authenticated");
        }
        User user = userRepository.findById(currentUser.getId())
                .orElseThrow(() -> new UnauthorizedException("User not found"));

        String normalizedToken = request.expoPushToken().trim();
        String platform = request.platform().trim().toUpperCase();
        String deviceId = request.deviceId() != null && !request.deviceId().isBlank()
                ? request.deviceId().trim()
                : null;
        String activeRole = (user.getCurrentRole() != null && !user.getCurrentRole().isBlank())
                ? user.getCurrentRole().trim().toUpperCase()
                : "CUSTOMER";
        Instant now = Instant.now();

        UserPushToken entity = pushTokenRepository.findByExpoPushToken(normalizedToken)
                .orElseGet(UserPushToken::new);

        entity.setUser(user);
        entity.setExpoPushToken(normalizedToken);
        entity.setPlatform(platform);
        entity.setDeviceId(deviceId);
        entity.setActiveRole(activeRole);
        entity.setActive(true);
        entity.setLastSeenAt(now);

        pushTokenRepository.save(entity);
    }

    @Transactional
    public void unregisterToken(User currentUser, String expoPushToken) {
        if (currentUser == null) {
            throw new UnauthorizedException("User is not authenticated");
        }
        Instant now = Instant.now();
        if (expoPushToken != null && !expoPushToken.isBlank()) {
            pushTokenRepository.deactivateByExpoPushTokenAndUserId(
                    expoPushToken.trim(),
                    currentUser.getId(),
                    now);
        } else {
            pushTokenRepository.deactivateAllByUserId(currentUser.getId(), now);
        }
    }

    public void sendToUserRole(
            UUID userId,
            String targetRole,
            String title,
            String body,
            String channelId,
            Map<String, Object> data) {
        if (!pushEnabled || userId == null || targetRole == null || targetRole.isBlank()) {
            return;
        }

        List<UserPushToken> tokens = pushTokenRepository.findByUserIdAndActiveTrueAndActiveRole(
                userId,
                targetRole.trim().toUpperCase());
        if (tokens.isEmpty()) {
            return;
        }

        List<ExpoPushMessage> messages = tokens.stream()
                .map(t -> new ExpoPushMessage(
                        t.getExpoPushToken(),
                        title,
                        body,
                        channelId,
                        "default",
                        "high",
                        data))
                .toList();

        List<ExpoPushTicket> tickets = sendWithSingleRetry(messages);
        int okCount = 0;
        int errorCount = 0;
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        for (ExpoPushTicket ticket : tickets) {
            if ("ok".equalsIgnoreCase(ticket.status())) {
                okCount++;
                continue;
            }
            errorCount++;
            log.warn(
                    "Expo push ticket error for user {} role {} channel {}: errorCode={} message={}",
                    userId,
                    targetRole,
                    channelId,
                    ticket.errorCode(),
                    ticket.message()
            );
            if (ticket.isDeviceNotRegistered() && ticket.token() != null) {
                try {
                    tx.executeWithoutResult(
                            status -> pushTokenRepository.deactivateByExpoPushToken(ticket.token(), Instant.now()));
                } catch (RuntimeException ex) {
                    log.warn("Failed to deactivate unregistered push token: {}", ex.getClass().getSimpleName());
                }
            }
        }
        log.info(
                "Expo push dispatched for user {} role {} channel {}: tokens={} ok={} errors={}",
                userId,
                targetRole,
                channelId,
                messages.size(),
                okCount,
                errorCount
        );
    }

    public void sendBatchMessages(List<ExpoPushMessage> messages, String contextLabel) {
        if (!pushEnabled || messages == null || messages.isEmpty()) {
            return;
        }
        int okCount = 0;
        int errorCount = 0;
        int batchSize = 100;
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        for (int i = 0; i < messages.size(); i += batchSize) {
            List<ExpoPushMessage> chunk = messages.subList(i, Math.min(i + batchSize, messages.size()));
            List<ExpoPushTicket> tickets = sendWithSingleRetry(chunk);
            for (ExpoPushTicket ticket : tickets) {
                if ("ok".equalsIgnoreCase(ticket.status())) {
                    okCount++;
                    continue;
                }
                errorCount++;
                log.warn(
                        "Expo push batch ticket error ({}): errorCode={} message={}",
                        contextLabel,
                        ticket.errorCode(),
                        ticket.message()
                );
                if (ticket.isDeviceNotRegistered() && ticket.token() != null) {
                    try {
                        tx.executeWithoutResult(
                                status -> pushTokenRepository.deactivateByExpoPushToken(ticket.token(), Instant.now()));
                    } catch (RuntimeException ex) {
                        log.warn("Failed to deactivate unregistered push token: {}", ex.getClass().getSimpleName());
                    }
                }
            }
        }
        log.info(
                "Expo push batch dispatched ({}): tokens={} ok={} errors={}",
                contextLabel,
                messages.size(),
                okCount,
                errorCount
        );
    }

    private List<ExpoPushTicket> sendWithSingleRetry(List<ExpoPushMessage> messages) {
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                return expoPushClient.sendBatch(messages);
            } catch (RuntimeException ex) {
                if (attempt == 0) {
                    try {
                        Thread.sleep(500);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        return List.of();
                    }
                    continue;
                }
                log.warn("Expo push dispatch failed after retry: {}", ex.getClass().getSimpleName());
            }
        }
        return List.of();
    }
}
