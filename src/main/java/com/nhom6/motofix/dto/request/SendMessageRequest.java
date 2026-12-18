package com.nhom6.motofix.dto.request;

import com.nhom6.motofix.enums.MediaType;
import jakarta.validation.constraints.Size;

public record SendMessageRequest(
        @Size(max = 1000, message = "Nội dung tin nhắn không được vượt quá 1000 ký tự")
        String message,
        String mediaPath,
        MediaType mediaType,
        String mediaMimeType,
        Long mediaSizeBytes
) {
    public SendMessageRequest(String message) {
        this(message, null, null, null, null);
    }
}
