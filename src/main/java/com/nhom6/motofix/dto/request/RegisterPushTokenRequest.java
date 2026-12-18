package com.nhom6.motofix.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record RegisterPushTokenRequest(
        @NotBlank(message = "Expo push token is required")
        @Size(max = 255, message = "Expo push token is too long")
        @Pattern(
                regexp = "^(ExponentPushToken|ExpoPushToken)\\[[^\\]]+\\]$",
                message = "Invalid Expo push token format"
        )
        String expoPushToken,

        @NotBlank(message = "Platform is required")
        @Pattern(regexp = "^(ANDROID|IOS)$", message = "Platform must be ANDROID or IOS")
        String platform,

        @Size(max = 128, message = "Device ID must not exceed 128 characters")
        String deviceId
) {
}
