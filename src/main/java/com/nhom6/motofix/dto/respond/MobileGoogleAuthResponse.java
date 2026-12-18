package com.nhom6.motofix.dto.respond;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record MobileGoogleAuthResponse(
        String status,
        String accessToken,
        String tokenType,
        String refreshToken,
        Instant refreshExpiresAt,
        LoginResponse.UserInfo user,
        GoogleProfilePreview googleProfile,
        String message
) {
}
