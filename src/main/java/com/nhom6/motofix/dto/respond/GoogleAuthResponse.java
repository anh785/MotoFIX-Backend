package com.nhom6.motofix.dto.respond;

import com.fasterxml.jackson.annotation.JsonInclude;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record GoogleAuthResponse(
        String status,
        String accessToken,
        String tokenType,
        LoginResponse.UserInfo user,
        GoogleProfilePreview googleProfile,
        String message
) {
}
