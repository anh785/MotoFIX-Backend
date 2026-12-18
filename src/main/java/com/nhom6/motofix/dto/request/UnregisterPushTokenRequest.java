package com.nhom6.motofix.dto.request;

import jakarta.validation.constraints.Size;

public record UnregisterPushTokenRequest(
        @Size(max = 255, message = "Expo push token is too long")
        String expoPushToken
) {
}
