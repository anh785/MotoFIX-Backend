package com.nhom6.motofix.controller;

import com.nhom6.motofix.dto.request.UpdateUserStatusRequest;
import com.nhom6.motofix.dto.respond.*;
import com.nhom6.motofix.entity.User;
import com.nhom6.motofix.service.AdminManagementService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.UUID;

@RestController
@RequestMapping("/api/admin")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class AdminManagementController {

    private final AdminManagementService adminManagementService;

    @GetMapping("/dashboard")
    public ResponseEntity<AdminDashboardResponse> getDashboard(
            @RequestParam(defaultValue = "14") int days
    ) {
        return ResponseEntity.ok(adminManagementService.getDashboard(days));
    }

    @GetMapping("/bookings")
    public ResponseEntity<Page<AdminBookingSummaryResponse>> listBookings(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size
    ) {
        return ResponseEntity.ok(adminManagementService.listBookings(q, status, from, to, page, size));
    }

    @GetMapping("/bookings/{bookingId}")
    public ResponseEntity<AdminBookingDetailResponse> getBookingDetail(
            @PathVariable UUID bookingId
    ) {
        return ResponseEntity.ok(adminManagementService.getBookingDetail(bookingId));
    }

    @GetMapping("/users")
    public ResponseEntity<Page<AdminUserSummaryResponse>> listUsers(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String role,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size
    ) {
        return ResponseEntity.ok(adminManagementService.listUsers(q, role, status, page, size));
    }

    @GetMapping("/users/{userId}")
    public ResponseEntity<AdminUserDetailResponse> getUserDetail(
            @PathVariable UUID userId
    ) {
        return ResponseEntity.ok(adminManagementService.getUserDetail(userId));
    }

    @PatchMapping("/users/{userId}/status")
    public ResponseEntity<AdminUserDetailResponse> updateUserStatus(
            @PathVariable UUID userId,
            @Valid @RequestBody UpdateUserStatusRequest request,
            @AuthenticationPrincipal User adminUser
    ) {
        return ResponseEntity.ok(adminManagementService.updateUserStatus(userId, request.status(), adminUser));
    }
}
