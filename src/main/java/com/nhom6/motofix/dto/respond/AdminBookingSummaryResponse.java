package com.nhom6.motofix.dto.respond;

import com.nhom6.motofix.enums.BookingStatus;
import com.nhom6.motofix.enums.PaymentMethod;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record AdminBookingSummaryResponse(
        UUID id,
        String shortCode,
        BookingStatus status,
        Instant createdAt,
        Instant updatedAt,
        Instant completedAt,
        String address,
        String vehicleBrand,
        String vehicleModel,
        String vehicleLicensePlate,
        UUID customerId,
        String customerName,
        String customerPhone,
        UUID providerId,
        String providerBusinessName,
        PaymentMethod paymentMethod,
        BigDecimal finalAmount,
        Integer reviewRating
) {
}
