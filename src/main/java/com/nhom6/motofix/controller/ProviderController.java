package com.nhom6.motofix.controller;

import com.nhom6.motofix.dto.request.ProviderActiveRequest;
import com.nhom6.motofix.dto.request.ProviderProfileRequest;
import com.nhom6.motofix.dto.request.UpdateProviderLocationRequest;
import com.nhom6.motofix.dto.respond.BookingResponse;
import com.nhom6.motofix.dto.respond.IncomingOfferResponse;
import com.nhom6.motofix.dto.respond.ProviderLocationResponse;
import com.nhom6.motofix.dto.respond.ProviderProfileResponse;
import com.nhom6.motofix.dto.respond.PublicProviderProfileResponse;
import com.nhom6.motofix.dto.respond.ProviderRevenueResponse;
import com.nhom6.motofix.dto.respond.ReviewResponse;
import com.nhom6.motofix.dto.respond.SignedDocumentUrlResponse;
import com.nhom6.motofix.dto.respond.UploadProviderDocumentResponse;
import com.nhom6.motofix.entity.User;
import com.nhom6.motofix.enums.BookingStatus;
import com.nhom6.motofix.service.ProviderService;
import com.nhom6.motofix.service.ReviewService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/providers")
@RequiredArgsConstructor
public class ProviderController {
    private final ProviderService providerService;
    private final ReviewService reviewService;

    @PostMapping(value = "/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<UploadProviderDocumentResponse> uploadDocument(
            @AuthenticationPrincipal User user,
            @RequestPart("file") MultipartFile file
    ) throws IOException {
        return ResponseEntity.ok(providerService.uploadProviderDocument(user, file));
    }

    @GetMapping("/me/documents/{docType}/signed-url")
    public ResponseEntity<SignedDocumentUrlResponse> getMyDocumentSignedUrl(
            @AuthenticationPrincipal User user,
            @PathVariable String docType
    ) {
        return ResponseEntity.ok()
                .cacheControl(org.springframework.http.CacheControl.noStore())
                .body(providerService.getMyDocumentSignedUrl(user, docType));
    }

    @PostMapping("/register")
    public ResponseEntity<ProviderProfileResponse> uploadProfile(
            @AuthenticationPrincipal User user,
            @RequestBody @Valid ProviderProfileRequest request
    ) {
        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(providerService.uploadProfile(user, request));
    }

    @GetMapping("/me")
    public ResponseEntity<ProviderProfileResponse> getMyProfile(
            @AuthenticationPrincipal User user
    ) {
        return ResponseEntity.ok(providerService.getMyProfile(user));
    }

    @GetMapping("/{providerId}")
    public ResponseEntity<PublicProviderProfileResponse> getPublicProfile(
            @PathVariable UUID providerId
    ) {
        return ResponseEntity.ok(providerService.getPublicProfile(providerId));
    }

    @PutMapping("/me")
    public ResponseEntity<ProviderProfileResponse> updateMyProfile(
            @AuthenticationPrincipal User user,
            @RequestBody @Valid ProviderProfileRequest request
    ) {
        return ResponseEntity.ok(providerService.updateMyProfile(user, request));
    }

    @PatchMapping({"/me/active", "/me/online"})
    public ResponseEntity<ProviderProfileResponse> updateActiveStatus(
            @AuthenticationPrincipal User user,
            @RequestBody @Valid ProviderActiveRequest request
    ) {
        return ResponseEntity.ok(providerService.updateActiveStatus(user, request));
    }

    @PutMapping("/me/location")
    @PreAuthorize("hasRole('PROVIDER')")
    public ResponseEntity<ProviderLocationResponse> updateLocation(
            @AuthenticationPrincipal User user,
            @RequestBody @Valid UpdateProviderLocationRequest request
    ) {
        return ResponseEntity.ok(providerService.updateLocation(user, request));
    }

    @GetMapping("/bookings")
    @PreAuthorize("hasRole('PROVIDER')")
    public ResponseEntity<Page<BookingResponse>> getProviderBookings(
            @AuthenticationPrincipal User user,
            @RequestParam(required = false) BookingStatus status,
            @PageableDefault(sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable
    ) {
        return ResponseEntity.ok(providerService.getProviderBookings(user, status, pageable));
    }

    @GetMapping("/me/revenue")
    @PreAuthorize("hasRole('PROVIDER')")
    public ResponseEntity<ProviderRevenueResponse> getMyRevenue(
            @AuthenticationPrincipal User user,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date
    ) {
        return ResponseEntity.ok(providerService.getProviderRevenue(user, date));
    }

    @GetMapping("/incoming-offers")
    @PreAuthorize("hasRole('PROVIDER')")
    public ResponseEntity<List<IncomingOfferResponse>> getIncomingOffers(
            @AuthenticationPrincipal User user
    ) {
        return ResponseEntity
                .status(HttpStatus.OK)
                .body(providerService.getIncomingOffers(user));
    }

    @GetMapping("/accepted-offers")
    @PreAuthorize("hasRole('PROVIDER')")
    public ResponseEntity<List<IncomingOfferResponse>> getAcceptedOffers(
            @AuthenticationPrincipal User user
    ) {
        return ResponseEntity
                .status(HttpStatus.OK)
                .body(providerService.getAcceptedOffers(user));
    }

    @GetMapping("/incoming-offers/{offerId}")
    @PreAuthorize("hasRole('PROVIDER')")
    public ResponseEntity<IncomingOfferResponse> getOfferDetails(
            @PathVariable UUID offerId,
            @AuthenticationPrincipal User user
    ) {
        return ResponseEntity.ok(providerService.getOfferDetails(offerId, user));
    }

    @GetMapping("/accepted-offers/{offerId}")
    @PreAuthorize("hasRole('PROVIDER')")
    public ResponseEntity<IncomingOfferResponse> getAcceptedOfferDetails(
            @PathVariable UUID offerId, @AuthenticationPrincipal User user) {
        return ResponseEntity.ok(providerService.getAcceptedOfferDetails(offerId, user));
    }

    @GetMapping("/{providerId}/reviews")
    public ResponseEntity<List<ReviewResponse>> getProviderReviews(
            @PathVariable UUID providerId
    ) {
        return ResponseEntity.ok(reviewService.getProviderReviews(providerId));
    }
}
