package com.nhom6.motofix.dto.respond;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.LocalDateTime;
import java.util.UUID;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record BookingProviderLocationResponse(
        UUID bookingId,
        UUID providerId,
        Double latitude,
        Double longitude,
        Double accuracyM,
        Double heading,
        Double speedMps,
        LocalDateTime recordedAt,
        LocalDateTime updatedAt,
        boolean stale,
        String message
) {
}
