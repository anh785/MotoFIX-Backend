package com.nhom6.motofix.dto.respond;

public record VoiceConfigResponse(
        boolean enabled,
        String apiKey,
        String callType,
        int ringTimeoutSeconds
) {
}
