package com.nhom6.motofix.service;

import com.nhom6.motofix.dto.respond.ChatMessageResponse;
import com.nhom6.motofix.dto.respond.VoiceCallResponse;
import com.nhom6.motofix.dto.respond.VoiceConfigResponse;
import com.nhom6.motofix.dto.respond.VoiceTokenResponse;
import com.nhom6.motofix.entity.Booking;
import com.nhom6.motofix.entity.ChatMessage;
import com.nhom6.motofix.entity.User;
import com.nhom6.motofix.entity.VoiceCall;
import com.nhom6.motofix.enums.BookingStatus;
import com.nhom6.motofix.enums.SyncEventType;
import com.nhom6.motofix.enums.VoiceCallStatus;
import com.nhom6.motofix.exception.ConflictException;
import com.nhom6.motofix.exception.ResourceNotFoundException;
import com.nhom6.motofix.exception.UnauthorizedException;
import com.nhom6.motofix.repository.BookingRepository;
import com.nhom6.motofix.repository.ChatMessageRepository;
import com.nhom6.motofix.repository.VoiceCallRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class VoiceCallService {

    private static final EnumSet<VoiceCallStatus> ACTIVE_STATUSES =
            EnumSet.of(VoiceCallStatus.RINGING, VoiceCallStatus.ACTIVE);

    private final VoiceCallRepository voiceCallRepository;
    private final BookingRepository bookingRepository;
    private final ChatMessageRepository chatMessageRepository;
    private final StreamVideoGateway streamVideoGateway;
    private final WebSocketSyncService webSocketSyncService;

    public VoiceConfigResponse getConfig() {
        boolean configured = streamVideoGateway.isConfigured();
        return new VoiceConfigResponse(
                configured,
                configured ? streamVideoGateway.getApiKey() : null,
                streamVideoGateway.getCallType(),
                streamVideoGateway.getRingTimeoutSeconds()
        );
    }

    public VoiceTokenResponse issueUserToken(User user) {
        if (user == null || user.getId() == null) {
            throw new UnauthorizedException("Vui lòng đăng nhập để sử dụng gọi thoại");
        }
        if (!"active".equalsIgnoreCase(user.getStatus())) {
            throw new AccessDeniedException("Tài khoản không ở trạng thái hoạt động");
        }
        String activeRole = user.getCurrentRole() != null ? user.getCurrentRole().toUpperCase() : "";
        boolean hasCustomerOrProvider = "CUSTOMER".equals(activeRole) || "PROVIDER".equals(activeRole)
                || (user.getRoles() != null && user.getRoles().stream()
                .anyMatch(r -> "CUSTOMER".equalsIgnoreCase(r.getName()) || "PROVIDER".equalsIgnoreCase(r.getName())));
        if (!hasCustomerOrProvider) {
            throw new AccessDeniedException("Chức năng gọi thoại chỉ dành cho Khách hàng và Thợ cứu hộ");
        }
        if (!streamVideoGateway.isConfigured()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Dịch vụ gọi thoại chưa được cấu hình");
        }
        StreamVideoGateway.StreamUserToken token = streamVideoGateway.generateUserToken(user);
        return new VoiceTokenResponse(
                streamVideoGateway.getApiKey(),
                token.token(),
                user.getId().toString(),
                user.getFullName() != null ? user.getFullName() : "Người dùng MotoFix",
                user.getAvatarUrl(),
                streamVideoGateway.getCallType(),
                token.expiresAt()
        );
    }

    @Transactional
    public VoiceCallResponse startCall(UUID bookingId, User caller) {
        if (caller == null || caller.getId() == null) {
            throw new UnauthorizedException("Vui lòng đăng nhập để thực hiện cuộc gọi");
        }
        if (!streamVideoGateway.isConfigured()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Dịch vụ gọi thoại chưa được cấu hình");
        }

        Booking booking = bookingRepository.findByIdWithLock(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy đơn cứu hộ"));
        Booking loaded = bookingRepository.findByIdWithCustomerAndProvider(booking.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy đơn cứu hộ"));

        User callee = resolveCounterpartyForActiveBooking(loaded, caller);

        // Expire any stale ringing calls on this booking first
        expireStaleRingingForBookingInternal(bookingId);

        List<VoiceCall> activeOnBooking = voiceCallRepository.findByBookingIdAndStatusInWithLock(bookingId, ACTIVE_STATUSES);
        if (!activeOnBooking.isEmpty()) {
            throw new ConflictException("Đang có một cuộc gọi khác trên đơn cứu hộ này.");
        }
        if (voiceCallRepository.existsByUserAndStatusIn(caller.getId(), ACTIVE_STATUSES)) {
            throw new ConflictException("Bạn đang ở trong một cuộc gọi khác.");
        }
        if (voiceCallRepository.existsByUserAndStatusIn(callee.getId(), ACTIVE_STATUSES)) {
            throw new ConflictException("Đối phương đang bận trong một cuộc gọi khác.");
        }

        UUID callId = UUID.randomUUID();
        String callType = streamVideoGateway.getCallType();
        String streamCallId = "booking-" + bookingId.toString().replace("-", "").substring(0, 12)
                + "-" + callId.toString().replace("-", "").substring(0, 12);

        streamVideoGateway.upsertUsers(List.of(caller, callee));
        streamVideoGateway.createAudioCall(callType, streamCallId, caller, callee, bookingId);

        VoiceCall vc = new VoiceCall();
        vc.setId(callId);
        vc.setBooking(loaded);
        vc.setStreamCallType(callType);
        vc.setStreamCallId(streamCallId);
        vc.setCaller(caller);
        vc.setCallee(callee);
        vc.setStatus(VoiceCallStatus.RINGING);
        vc.setStartedAt(Instant.now());
        VoiceCall saved = voiceCallRepository.save(vc);

        VoiceCallResponse response = toResponse(saved, loaded);
        webSocketSyncService.notifyVoiceCallEvent(loaded, SyncEventType.VOICE_CALL_RINGING, response, caller.getId());
        log.info("VoiceCall {} started on booking {} by user {}", saved.getId(), bookingId, caller.getId());
        return response;
    }

    @Transactional
    public Optional<VoiceCallResponse> getActiveCall(UUID bookingId, User user) {
        if (user == null || user.getId() == null) {
            throw new UnauthorizedException("Vui lòng đăng nhập");
        }
        Booking booking = bookingRepository.findByIdWithCustomerAndProvider(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy đơn cứu hộ"));
        assertParticipant(booking, user);

        expireStaleRingingForBookingInternal(bookingId);

        return voiceCallRepository.findByBookingIdAndStatusIn(bookingId, ACTIVE_STATUSES)
                .stream()
                .findFirst()
                .map(vc -> toResponse(vc, booking));
    }

    @Transactional
    public VoiceCallResponse acceptCall(UUID bookingId, UUID callId, User user) {
        if (user == null || user.getId() == null) {
            throw new UnauthorizedException("Vui lòng đăng nhập");
        }
        VoiceCall vc = voiceCallRepository.findByIdAndBookingIdWithLock(callId, bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy cuộc gọi"));
        if (!vc.getCallee().getId().equals(user.getId())) {
            throw new AccessDeniedException("Chỉ người nhận mới có thể chấp nhận cuộc gọi");
        }
        Booking booking = bookingRepository.findByIdWithCustomerAndProvider(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy đơn cứu hộ"));
        assertCallableBookingStatus(booking);

        if (vc.getStatus() == VoiceCallStatus.ACTIVE) {
            return toResponse(vc, booking);
        }
        if (vc.getStatus() != VoiceCallStatus.RINGING) {
            throw new ConflictException("Cuộc gọi đã kết thúc (" + vc.getStatus() + ").");
        }
        vc.setStatus(VoiceCallStatus.ACTIVE);
        vc.setAnsweredAt(Instant.now());
        VoiceCall saved = voiceCallRepository.save(vc);

        VoiceCallResponse response = toResponse(saved, booking);
        webSocketSyncService.notifyVoiceCallEvent(booking, SyncEventType.VOICE_CALL_ACCEPTED, response, user.getId());
        return response;
    }

    @Transactional
    public VoiceCallResponse rejectCall(UUID bookingId, UUID callId, User user) {
        if (user == null || user.getId() == null) {
            throw new UnauthorizedException("Vui lòng đăng nhập");
        }
        VoiceCall vc = voiceCallRepository.findByIdAndBookingIdWithLock(callId, bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy cuộc gọi"));
        if (!vc.getCallee().getId().equals(user.getId())) {
            throw new AccessDeniedException("Chỉ người nhận mới có thể từ chối cuộc gọi");
        }
        Booking booking = bookingRepository.findByIdWithCustomerAndProvider(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy đơn cứu hộ"));
        if (vc.getStatus().isTerminal()) {
            return toResponse(vc, booking);
        }
        return finalizeCall(vc, booking, VoiceCallStatus.REJECTED, user, "REJECTED", true);
    }

    @Transactional
    public VoiceCallResponse endCall(UUID bookingId, UUID callId, User user, String reason) {
        if (user == null || user.getId() == null) {
            throw new UnauthorizedException("Vui lòng đăng nhập");
        }
        VoiceCall vc = voiceCallRepository.findByIdAndBookingIdWithLock(callId, bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy cuộc gọi"));
        boolean isCaller = vc.getCaller().getId().equals(user.getId());
        boolean isCallee = vc.getCallee().getId().equals(user.getId());
        if (!isCaller && !isCallee) {
            throw new AccessDeniedException("Bạn không có quyền kết thúc cuộc gọi này");
        }
        Booking booking = bookingRepository.findByIdWithCustomerAndProvider(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy đơn cứu hộ"));
        if (vc.getStatus().isTerminal()) {
            return toResponse(vc, booking);
        }

        VoiceCallStatus targetStatus;
        String normalizedReason = (reason != null && !reason.isBlank()) ? reason.trim().toUpperCase() : "HANGUP";
        if (vc.getStatus() == VoiceCallStatus.RINGING) {
            if ("MISSED".equals(normalizedReason) || "TIMEOUT".equals(normalizedReason)) {
                targetStatus = VoiceCallStatus.MISSED;
            } else if (isCallee) {
                targetStatus = VoiceCallStatus.REJECTED;
            } else {
                targetStatus = VoiceCallStatus.CANCELLED;
            }
        } else {
            targetStatus = VoiceCallStatus.ENDED;
        }
        return finalizeCall(vc, booking, targetStatus, user, normalizedReason, true);
    }

    @Transactional
    public void endActiveCallsForBooking(UUID bookingId, String reason) {
        List<VoiceCall> active = voiceCallRepository.findByBookingIdAndStatusInWithLock(bookingId, ACTIVE_STATUSES);
        if (active.isEmpty()) {
            return;
        }
        Booking booking = bookingRepository.findByIdWithCustomerAndProvider(bookingId).orElse(null);
        if (booking == null) {
            return;
        }
        for (VoiceCall vc : active) {
            VoiceCallStatus nextStatus = vc.getStatus() == VoiceCallStatus.RINGING
                    ? VoiceCallStatus.CANCELLED
                    : VoiceCallStatus.ENDED;
            finalizeCall(vc, booking, nextStatus, null, reason != null ? reason : "BOOKING_CLOSED", true);
        }
    }

    @Transactional
    public void endActiveCallsForUser(UUID userId, String reason) {
        List<VoiceCall> active = voiceCallRepository.findActiveByUserId(userId, ACTIVE_STATUSES);
        for (VoiceCall vc : active) {
            Booking booking = vc.getBooking();
            VoiceCallStatus nextStatus = vc.getStatus() == VoiceCallStatus.RINGING
                    ? VoiceCallStatus.CANCELLED
                    : VoiceCallStatus.ENDED;
            finalizeCall(vc, booking, nextStatus, null, reason != null ? reason : "ACCOUNT_LOCKED", true);
        }
    }

    @Scheduled(fixedDelay = 15000)
    @Transactional
    public void expireStaleRingingCalls() {
        Instant cutoff = Instant.now().minusSeconds(streamVideoGateway.getRingTimeoutSeconds());
        List<VoiceCall> expired = voiceCallRepository.findExpiredByStatusAndStartedAtBefore(VoiceCallStatus.RINGING, cutoff);
        for (VoiceCall vc : expired) {
            try {
                Booking booking = bookingRepository.findByIdWithCustomerAndProvider(vc.getBooking().getId()).orElse(vc.getBooking());
                finalizeCall(vc, booking, VoiceCallStatus.MISSED, null, "TIMEOUT", true);
            } catch (Exception ex) {
                log.warn("Failed expiring ringing voice call {}: {}", vc.getId(), ex.getMessage());
            }
        }
    }

    private void expireStaleRingingForBookingInternal(UUID bookingId) {
        Instant cutoff = Instant.now().minusSeconds(streamVideoGateway.getRingTimeoutSeconds());
        List<VoiceCall> active = voiceCallRepository.findByBookingIdAndStatusInWithLock(bookingId, EnumSet.of(VoiceCallStatus.RINGING));
        if (active.isEmpty()) {
            return;
        }
        Booking booking = bookingRepository.findByIdWithCustomerAndProvider(bookingId).orElse(null);
        for (VoiceCall vc : active) {
            if (vc.getStartedAt() != null && !vc.getStartedAt().isAfter(cutoff) && booking != null) {
                finalizeCall(vc, booking, VoiceCallStatus.MISSED, null, "TIMEOUT", true);
            }
        }
    }

    private VoiceCallResponse finalizeCall(
            VoiceCall vc,
            Booking booking,
            VoiceCallStatus targetStatus,
            User actor,
            String reason,
            boolean writeChatLog
    ) {
        Instant now = Instant.now();
        vc.setStatus(targetStatus);
        vc.setEndedAt(now);
        vc.setEndedBy(actor);
        vc.setEndReason(reason != null && reason.length() > 64 ? reason.substring(0, 64) : reason);
        if (vc.getAnsweredAt() != null) {
            long secs = Math.max(0L, Duration.between(vc.getAnsweredAt(), now).getSeconds());
            vc.setDurationSeconds((int) Math.min(secs, Integer.MAX_VALUE));
        } else {
            vc.setDurationSeconds(0);
        }
        VoiceCall saved = voiceCallRepository.save(vc);

        // Best-effort remote Stream call termination
        streamVideoGateway.endCall(saved.getStreamCallType(), saved.getStreamCallId());

        VoiceCallResponse response = toResponse(saved, booking);
        UUID actorId = actor != null ? actor.getId() : null;
        webSocketSyncService.notifyVoiceCallEvent(booking, SyncEventType.VOICE_CALL_ENDED, response, actorId);

        if (writeChatLog) {
            saveAndBroadcastCallLog(booking, saved);
        }
        return response;
    }

    private void saveAndBroadcastCallLog(Booking booking, VoiceCall call) {
        try {
            ChatMessage logMsg = new ChatMessage();
            logMsg.setBooking(booking);
            logMsg.setSender(call.getCaller());
            logMsg.setVoiceCall(call);
            logMsg.setMessage(formatCallLogMessage(call));
            logMsg.setCreatedAt(Instant.now());
            ChatMessage savedMsg = chatMessageRepository.save(logMsg);

            String senderRole = isBookingProvider(booking, call.getCaller()) ? "PROVIDER" : "CUSTOMER";
            ChatMessageResponse payload = new ChatMessageResponse(
                    savedMsg.getId(),
                    booking.getId(),
                    call.getCaller().getId(),
                    call.getCaller().getFullName(),
                    senderRole,
                    savedMsg.getMessage(),
                    "CALL",
                    null,
                    null,
                    null,
                    null,
                    savedMsg.getCreatedAt(),
                    call.getId(),
                    call.getStatus().name(),
                    call.getDurationSeconds()
            );
            webSocketSyncService.notifyChatMessage(booking, payload);
        } catch (Exception ex) {
            log.warn("Could not persist voice call chat log for call {}: {}", call.getId(), ex.getMessage());
        }
    }

    private static String formatCallLogMessage(VoiceCall call) {
        return switch (call.getStatus()) {
            case ENDED -> "Cuộc gọi thoại · " + formatDuration(call.getDurationSeconds());
            case REJECTED -> "Cuộc gọi bị từ chối";
            case MISSED -> "Cuộc gọi nhỡ";
            case CANCELLED -> "Đã hủy cuộc gọi";
            default -> "Cuộc gọi thoại kết thúc";
        };
    }

    private static String formatDuration(Integer seconds) {
        int safe = seconds != null ? Math.max(0, seconds) : 0;
        int m = safe / 60;
        int s = safe % 60;
        return String.format("%02d:%02d", m, s);
    }

    private User resolveCounterpartyForActiveBooking(Booking booking, User caller) {
        assertCallableBookingStatus(booking);
        boolean isCustomer = booking.getCustomer() != null && booking.getCustomer().getId().equals(caller.getId());
        boolean isProvider = isBookingProvider(booking, caller);
        if (!isCustomer && !isProvider) {
            throw new AccessDeniedException("Bạn không có quyền gọi điện trong đơn cứu hộ này");
        }
        User counterparty = isCustomer
                ? (booking.getProvider() != null ? booking.getProvider().getUser() : null)
                : booking.getCustomer();
        if (counterparty == null) {
            throw new ConflictException("Đơn cứu hộ chưa có người nhận để thực hiện cuộc gọi.");
        }
        return counterparty;
    }

    private void assertParticipant(Booking booking, User user) {
        boolean isCustomer = booking.getCustomer() != null && booking.getCustomer().getId().equals(user.getId());
        boolean isProvider = isBookingProvider(booking, user);
        if (!isCustomer && !isProvider) {
            throw new AccessDeniedException("Bạn không có quyền truy cập cuộc gọi trong đơn cứu hộ này");
        }
    }

    private static void assertCallableBookingStatus(Booking booking) {
        BookingStatus st = booking.getStatus();
        if (st == BookingStatus.SEARCHING) {
            throw new ConflictException("Chưa thể gọi thoại khi đơn đang ở trạng thái tìm thợ.");
        }
        if (st == BookingStatus.COMPLETED || st == BookingStatus.CANCELLED) {
            throw new ConflictException("Đơn cứu hộ đã kết thúc. Không thể thực hiện cuộc gọi.");
        }
    }

    private static boolean isBookingProvider(Booking booking, User user) {
        return booking.getProvider() != null
                && booking.getProvider().getUser() != null
                && user != null
                && booking.getProvider().getUser().getId().equals(user.getId());
    }

    private static VoiceCallResponse toResponse(VoiceCall vc, Booking booking) {
        String callerRole = isBookingProvider(booking, vc.getCaller()) ? "PROVIDER" : "CUSTOMER";
        String calleeRole = isBookingProvider(booking, vc.getCallee()) ? "PROVIDER" : "CUSTOMER";
        return new VoiceCallResponse(
                vc.getId(),
                booking.getId(),
                vc.getStreamCallType(),
                vc.getStreamCallId(),
                vc.getCaller().getId(),
                vc.getCaller().getFullName(),
                callerRole,
                vc.getCallee().getId(),
                vc.getCallee().getFullName(),
                calleeRole,
                vc.getStatus(),
                vc.getStartedAt(),
                vc.getAnsweredAt(),
                vc.getEndedAt(),
                vc.getDurationSeconds(),
                vc.getEndReason()
        );
    }
}
