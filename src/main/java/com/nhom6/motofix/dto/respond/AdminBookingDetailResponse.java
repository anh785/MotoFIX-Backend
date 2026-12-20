package com.nhom6.motofix.dto.respond;

import com.nhom6.motofix.enums.ApprovalStatus;
import com.nhom6.motofix.enums.BookingStatus;
import com.nhom6.motofix.enums.PaymentMethod;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record AdminBookingDetailResponse(
        UUID id,
        String shortCode,
        BookingStatus status,
        String problemDescription,
        String address,
        Double latitude,
        Double longitude,
        String vehicleBrand,
        String vehicleModel,
        String vehicleLicensePlate,
        CustomerInfo customer,
        ProviderInfo provider,
        List<QuoteResponse> quotes,
        PaymentMethod paymentMethod,
        BigDecimal finalAmount,
        ReviewInfo review,
        Instant createdAt,
        Instant updatedAt,
        Instant completedAt
) {
    public record CustomerInfo(
            UUID id,
            String fullName,
            String email,
            String phone,
            String status
    ) {}

    public record ProviderInfo(
            UUID id,
            UUID userId,
            String businessName,
            String ownerName,
            String phone,
            String address,
            ApprovalStatus approvalStatus,
            Float ratingAvg
    ) {}

    public record ReviewInfo(
            UUID id,
            int rating,
            String comment,
            Instant createdAt
    ) {}
}
