package com.nhom6.motofix.dto.respond;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.nhom6.motofix.enums.MediaType;

import java.time.Instant;
import java.util.UUID;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ChatMessageResponse(
        UUID id,
        UUID bookingId,
        UUID senderId,
        String senderName,
        String senderRole,
        String message,
        String messageType,
        MediaType mediaType,
        String mediaUrl,
        String mediaMimeType,
        Long mediaSizeBytes,
        Instant createdAt,
        UUID callId,
        String callStatus,
        Integer callDurationSeconds
) {
    public ChatMessageResponse(
            UUID id,
            UUID bookingId,
            UUID senderId,
            String senderName,
            String senderRole,
            String message,
            String messageType,
            MediaType mediaType,
            String mediaUrl,
            String mediaMimeType,
            Long mediaSizeBytes,
            Instant createdAt
    ) {
        this(id, bookingId, senderId, senderName, senderRole, message, messageType, mediaType, mediaUrl, mediaMimeType, mediaSizeBytes, createdAt, null, null, null);
    }

    public ChatMessageResponse(
            UUID id,
            UUID bookingId,
            UUID senderId,
            String senderName,
            String senderRole,
            String message,
            Instant createdAt
    ) {
        this(id, bookingId, senderId, senderName, senderRole, message, "TEXT", null, null, null, null, createdAt, null, null, null);
    }

    public ChatMessageResponse withoutSignedUrl() {
        return new ChatMessageResponse(
                id,
                bookingId,
                senderId,
                senderName,
                senderRole,
                message,
                messageType,
                mediaType,
                null,
                mediaMimeType,
                mediaSizeBytes,
                createdAt,
                callId,
                callStatus,
                callDurationSeconds
        );
    }
}
