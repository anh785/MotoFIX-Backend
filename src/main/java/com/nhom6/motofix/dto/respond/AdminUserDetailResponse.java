package com.nhom6.motofix.dto.respond;

import com.nhom6.motofix.enums.ApprovalStatus;
import com.nhom6.motofix.enums.Gender;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

public record AdminUserDetailResponse(
        UUID id,
        String fullName,
        String email,
        String phone,
        String avatarUrl,
        Gender gender,
        String status,
        Set<String> roles,
        String currentRole,
        String authProvider,
        Instant createdAt,
        Instant updatedAt,
        long customerTotalBookings,
        long customerCompletedBookings,
        long customerCancelledBookings,
        long activeBookingsCount,
        ProviderSummary providerProfile
) {
    public record ProviderSummary(
            UUID id,
            String businessName,
            String address,
            ApprovalStatus approvalStatus,
            boolean isActive,
            Float ratingAvg,
            int ratingCount,
            long providerTotalBookings,
            long providerCompletedBookings
    ) {}
}
