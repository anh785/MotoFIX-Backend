package com.nhom6.motofix.dto.respond;

import java.time.Instant;

public record MobileLoginResponse(
        String accessToken,
        String tokenType,
        String refreshToken,
        Instant refreshExpiresAt,
        LoginResponse.UserInfo user
) {
}
