package com.nhom6.motofix.dto.request;

public record MobileLogoutRequest(
        String refreshToken,
        String expoPushToken) {
    public MobileLogoutRequest(String refreshToken) {
        this(refreshToken, null);
    }
}
