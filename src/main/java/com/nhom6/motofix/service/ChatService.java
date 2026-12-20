package com.nhom6.motofix.service;

import com.nhom6.motofix.dto.request.SendMessageRequest;
import com.nhom6.motofix.dto.respond.ChatContactResponse;
import com.nhom6.motofix.dto.respond.ChatMediaUrlResponse;
import com.nhom6.motofix.dto.respond.ChatMessageResponse;
import com.nhom6.motofix.dto.respond.UploadChatMediaResponse;
import com.nhom6.motofix.entity.Booking;
import com.nhom6.motofix.entity.ChatMessage;
import com.nhom6.motofix.entity.User;
import com.nhom6.motofix.enums.BookingStatus;
import com.nhom6.motofix.enums.MediaType;
import com.nhom6.motofix.exception.BadRequestException;
import com.nhom6.motofix.exception.ConflictException;
import com.nhom6.motofix.exception.ResourceNotFoundException;
import com.nhom6.motofix.exception.UnauthorizedException;
import com.nhom6.motofix.repository.BookingRepository;
import com.nhom6.motofix.repository.ChatMessageRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Instant;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class ChatService {

    private static final int CHAT_MEDIA_SIGNED_URL_TTL_SECONDS = 300;
    private static final int MAX_MESSAGE_LENGTH = 1000;

    private final ChatMessageRepository chatMessageRepository;
    private final BookingRepository bookingRepository;
    private final WebSocketSyncService webSocketSyncService;
    private final SupabaseStorageService supabaseStorageService;

    @Transactional(readOnly = true)
    public ChatContactResponse getChatContact(UUID bookingId, User user) {
        Booking booking = validateParticipantAndReadable(bookingId, user, "xem thông tin liên hệ của đơn này");
        boolean isCustomer = booking.getCustomer() != null && booking.getCustomer().getId().equals(user.getId());

        String counterpartName;
        String rawPhone;
        String counterpartRole;
        if (isCustomer) {
            User providerUser = booking.getProvider() != null ? booking.getProvider().getUser() : null;
            String businessName = booking.getProvider() != null ? booking.getProvider().getBusinessName() : null;
            counterpartName = (businessName != null && !businessName.isBlank())
                    ? businessName
                    : (providerUser != null ? providerUser.getFullName() : "Thợ sửa xe phụ trách");
            rawPhone = providerUser != null ? providerUser.getPhone() : null;
            counterpartRole = "PROVIDER";
        } else {
            User customer = booking.getCustomer();
            counterpartName = (customer != null && customer.getFullName() != null && !customer.getFullName().isBlank())
                    ? customer.getFullName()
                    : "Khách hàng";
            rawPhone = customer != null ? customer.getPhone() : null;
            counterpartRole = "CUSTOMER";
        }

        if (isTerminal(booking.getStatus())) {
            return new ChatContactResponse(bookingId, counterpartName, null, counterpartRole, false);
        }

        String normalizedPhone = rawPhone != null ? rawPhone.trim() : "";
        boolean canCall = !normalizedPhone.isEmpty();
        return new ChatContactResponse(
                bookingId,
                counterpartName,
                canCall ? normalizedPhone : null,
                counterpartRole,
                canCall
        );
    }

    public UploadChatMediaResponse uploadChatMedia(UUID bookingId, MultipartFile file, User user) throws IOException {
        Booking booking = validateParticipantAndReadable(bookingId, user, "tải lên tệp trong đơn này");
        if (isTerminal(booking.getStatus())) {
            throw new ConflictException("Đơn cứu hộ đã kết thúc (" + booking.getStatus() + "). Cuộc trò chuyện đã chuyển sang chế độ chỉ đọc.");
        }
        return supabaseStorageService.uploadChatMedia(bookingId, user.getId(), file);
    }

    @Transactional
    public ChatMessageResponse sendMessage(UUID bookingId, SendMessageRequest request, User user) {
        if (user == null || user.getId() == null) {
            throw new UnauthorizedException("Vui lòng đăng nhập để gửi tin nhắn");
        }

        String rawMessage = request != null && request.message() != null ? request.message() : "";
        String trimmedMessage = rawMessage.trim();
        boolean hasMedia = request != null && request.mediaPath() != null && !request.mediaPath().isBlank();

        if (!hasMedia && trimmedMessage.isEmpty()) {
            throw new BadRequestException("Nội dung tin nhắn không được để trống");
        }
        if (trimmedMessage.length() > MAX_MESSAGE_LENGTH) {
            throw new BadRequestException("Nội dung tin nhắn không được vượt quá 1000 ký tự");
        }

        Booking booking = validateParticipantAndReadable(bookingId, user, "tham gia trò chuyện trong đơn này");
        if (isTerminal(booking.getStatus())) {
            throw new ConflictException("Đơn cứu hộ đã kết thúc (" + booking.getStatus() + "). Cuộc trò chuyện đã chuyển sang chế độ chỉ đọc.");
        }

        String mediaPath = null;
        MediaType mediaType = null;
        String mediaMimeType = null;
        Long mediaSizeBytes = null;
        if (hasMedia) {
            if (request.mediaType() == null) {
                throw new BadRequestException("Thiếu loại media đính kèm (IMAGE/VIDEO).");
            }
            mediaPath = request.mediaPath().trim();
            mediaType = request.mediaType();
            supabaseStorageService.assertChatMediaExistsForSender(bookingId, user.getId(), mediaPath, mediaType);
            mediaMimeType = request.mediaMimeType();
            mediaSizeBytes = request.mediaSizeBytes();
        }

        ChatMessage chatMessage = new ChatMessage();
        chatMessage.setBooking(booking);
        chatMessage.setSender(user);
        chatMessage.setMessage(trimmedMessage);
        chatMessage.setMediaPath(mediaPath);
        chatMessage.setMediaType(mediaType);
        chatMessage.setMediaMimeType(mediaMimeType);
        chatMessage.setMediaSizeBytes(mediaSizeBytes);
        chatMessage.setCreatedAt(Instant.now());

        ChatMessage saved = chatMessageRepository.save(chatMessage);
        log.info("ChatMessage saved for booking {}: sender={}, role={}, mediaType={}",
                bookingId, user.getId(), user.getCurrentRole(), mediaType);

        ChatMessageResponse response = toResponse(saved, true);
        webSocketSyncService.notifyChatMessage(booking, response.withoutSignedUrl());
        return response;
    }

    @Transactional(readOnly = true)
    public Page<ChatMessageResponse> getChatHistory(UUID bookingId, User user, Pageable pageable) {
        validateParticipantAndReadable(bookingId, user, "xem lịch sử trò chuyện của đơn này");
        return chatMessageRepository.findByBookingIdWithSender(bookingId, pageable)
                .map(msg -> toResponse(msg, true));
    }

    @Transactional(readOnly = true)
    public ChatMediaUrlResponse getChatMessageMediaUrl(UUID bookingId, UUID messageId, User user) {
        validateParticipantAndReadable(bookingId, user, "xem media trong cuộc trò chuyện này");
        ChatMessage msg = chatMessageRepository.findById(messageId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy tin nhắn."));
        if (msg.getBooking() == null || !msg.getBooking().getId().equals(bookingId)) {
            throw new ResourceNotFoundException("Tin nhắn không thuộc đơn cứu hộ này.");
        }
        if (msg.getMediaPath() == null || msg.getMediaPath().isBlank() || msg.getMediaType() == null) {
            throw new BadRequestException("Tin nhắn này không có tệp đính kèm.");
        }
        String signedUrl = supabaseStorageService.createChatMediaSignedUrl(
                msg.getMediaPath(), CHAT_MEDIA_SIGNED_URL_TTL_SECONDS);
        return new ChatMediaUrlResponse(messageId, msg.getMediaType(), signedUrl, CHAT_MEDIA_SIGNED_URL_TTL_SECONDS);
    }

    private Booking validateParticipantAndReadable(UUID bookingId, User user, String actionLabel) {
        if (user == null || user.getId() == null) {
            throw new UnauthorizedException("Vui lòng đăng nhập để " + actionLabel);
        }

        Booking booking = bookingRepository.findByIdWithCustomerAndProvider(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found: " + bookingId));

        boolean isCustomer = booking.getCustomer() != null && booking.getCustomer().getId().equals(user.getId());
        boolean isAssignedProvider = booking.getProvider() != null
                && booking.getProvider().getUser() != null
                && booking.getProvider().getUser().getId().equals(user.getId());

        if (!isCustomer && !isAssignedProvider) {
            log.warn("User {} is not authorized to {} for booking {}", user.getId(), actionLabel, bookingId);
            throw new AccessDeniedException("Bạn không có quyền " + actionLabel);
        }

        if (booking.getStatus() == BookingStatus.SEARCHING) {
            throw new ConflictException("Chưa thể trò chuyện khi đơn đang ở trạng thái tìm thợ. Khách hàng cần chọn thợ trước.");
        }

        return booking;
    }

    private static boolean isTerminal(BookingStatus status) {
        return status == BookingStatus.COMPLETED || status == BookingStatus.CANCELLED;
    }

    private ChatMessageResponse toResponse(ChatMessage msg, boolean includeSignedUrl) {
        User sender = msg.getSender();
        com.nhom6.motofix.entity.VoiceCall vc = msg.getVoiceCall();
        String messageType = vc != null
                ? "CALL"
                : (msg.getMediaType() != null ? msg.getMediaType().name() : "TEXT");
        String signedUrl = null;
        if (includeSignedUrl && msg.getMediaPath() != null && !msg.getMediaPath().isBlank()) {
            try {
                signedUrl = supabaseStorageService.createChatMediaSignedUrl(
                        msg.getMediaPath(), CHAT_MEDIA_SIGNED_URL_TTL_SECONDS);
            } catch (Exception ex) {
                log.warn("Could not sign chat media URL for message {}: {}", msg.getId(), ex.getMessage());
            }
        }
        return new ChatMessageResponse(
                msg.getId(),
                msg.getBooking().getId(),
                sender.getId(),
                sender.getFullName(),
                sender.getCurrentRole(),
                msg.getMessage() != null ? msg.getMessage() : "",
                messageType,
                msg.getMediaType(),
                signedUrl,
                msg.getMediaMimeType(),
                msg.getMediaSizeBytes(),
                msg.getCreatedAt(),
                vc != null ? vc.getId() : null,
                vc != null && vc.getStatus() != null ? vc.getStatus().name() : null,
                vc != null ? vc.getDurationSeconds() : null
        );
    }
}
