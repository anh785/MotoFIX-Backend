package com.nhom6.motofix.exception;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.UUID;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ErrorResponse(
        int status,
        String message,
        Instant timestamp,
        UUID bookingId,
        String bookingStatus
) {
    public ErrorResponse(int status, String message, Instant timestamp) {
        this(status, message, timestamp, null, null);
    }
}
