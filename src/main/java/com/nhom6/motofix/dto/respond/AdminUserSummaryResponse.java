package com.nhom6.motofix.dto.respond;

import com.nhom6.motofix.enums.ApprovalStatus;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

public record AdminUserSummaryResponse(
        UUID id,
        String fullName,
        String email,
        String phone,
        String avatarUrl,
        String status,
        Set<String> roles,
        String currentRole,
        String authProvider,
        ApprovalStatus providerApprovalStatus,
        Boolean providerIsActive,
        Instant createdAt
) {
}
