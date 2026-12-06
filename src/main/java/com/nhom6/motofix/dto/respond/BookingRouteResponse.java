package com.nhom6.motofix.dto.respond;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record BookingRouteResponse(
        UUID bookingId,
        Double distanceM,
        Integer durationSeconds,
        Integer estimatedArrivalMinutes,
        Object geometry,
        List<RouteStepResponse> steps,
        Instant calculatedAt,
        Instant originRecordedAt
) {
}
