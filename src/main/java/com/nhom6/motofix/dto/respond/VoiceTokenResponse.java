package com.nhom6.motofix.dto.respond;

import java.time.Instant;

public record VoiceTokenResponse(
        String apiKey,
        String token,
        String userId,
        String userName,
        String userImage,
        String callType,
        Instant expiresAt
) {
}
