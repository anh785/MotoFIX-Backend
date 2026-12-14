package com.nhom6.motofix.dto.request;

import jakarta.validation.constraints.NotBlank;

public record MobileRefreshRequest(
        @NotBlank(message = "Refresh token is required")
        String refreshToken
) {
}
