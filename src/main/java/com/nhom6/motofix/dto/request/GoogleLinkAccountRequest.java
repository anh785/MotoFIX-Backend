package com.nhom6.motofix.dto.request;

import jakarta.validation.constraints.NotBlank;

public record GoogleLinkAccountRequest(
        @NotBlank(message = "Google ID token is required")
        String idToken,

        @NotBlank(message = "Password is required")
        String password
) {
}
