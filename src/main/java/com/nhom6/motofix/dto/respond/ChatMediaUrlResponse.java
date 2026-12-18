package com.nhom6.motofix.dto.respond;

import com.nhom6.motofix.enums.MediaType;

import java.util.UUID;

public record ChatMediaUrlResponse(
        UUID messageId,
        MediaType mediaType,
        String url,
        int expiresInSeconds
) {}
