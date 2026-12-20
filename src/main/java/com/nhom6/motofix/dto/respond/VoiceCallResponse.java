package com.nhom6.motofix.dto.respond;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.nhom6.motofix.enums.VoiceCallStatus;

import java.time.Instant;
import java.util.UUID;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record VoiceCallResponse(
        UUID id,
        UUID bookingId,
        String streamCallType,
        String streamCallId,
        UUID callerId,
        String callerName,
        String callerRole,
        UUID calleeId,
        String calleeName,
        String calleeRole,
        VoiceCallStatus status,
        Instant startedAt,
        Instant answeredAt,
        Instant endedAt,
        Integer durationSeconds,
        String endReason
) {
}
