package com.nhom6.motofix.dto.respond;

import com.nhom6.motofix.entity.BookingOffer;
import com.nhom6.motofix.entity.ProviderProfile;
import com.nhom6.motofix.entity.User;
import com.nhom6.motofix.enums.OfferStatus;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

public record BookingOfferSummaryResponse(
        UUID id,
        UUID offerId,
        UUID bookingId,
        OfferStatus status,
        BigDecimal estimatedMin,
        BigDecimal estimatedMax,
        Integer estimatedArrivalMinutes,
        String note,
        Double distanceM,
        Integer routeDurationSeconds,
        LocalDateTime createdAt,
        LocalDateTime expiresAt,
        UUID providerId,
        String businessName,
        String fullName,
        String phone,
        String avatarUrl,
        Float ratingAvg,
        int ratingCount,
        Float baseLat,
        Float baseLng
) {
    public BookingOfferSummaryResponse(
            UUID id,
            UUID offerId,
            UUID bookingId,
            OfferStatus status,
            BigDecimal estimatedMin,
            BigDecimal estimatedMax,
            Integer estimatedArrivalMinutes,
            String note,
            Double distanceM,
            LocalDateTime createdAt,
            LocalDateTime expiresAt,
            UUID providerId,
            String businessName,
            String fullName,
            String phone,
            String avatarUrl,
            Float ratingAvg,
            int ratingCount,
            Float baseLat,
            Float baseLng
    ) {
        this(id, offerId, bookingId, status, estimatedMin, estimatedMax, estimatedArrivalMinutes, note, distanceM, null, createdAt, expiresAt, providerId, businessName, fullName, phone, avatarUrl, ratingAvg, ratingCount, baseLat, baseLng);
    }

    public static BookingOfferSummaryResponse from(BookingOffer offer, ProviderProfile provider, User user) {
        return new BookingOfferSummaryResponse(
                offer.getId(),
                offer.getId(),
                offer.getBooking() != null ? offer.getBooking().getId() : null,
                offer.getStatus(),
                offer.getEstimatedMin(),
                offer.getEstimatedMax(),
                offer.getEstimatedArrivalMinutes(),
                offer.getNote(),
                offer.getDistanceM(),
                offer.getRouteDurationSeconds(),
                offer.getCreatedAt(),
                offer.getExpiresAt(),
                provider != null ? provider.getId() : null,
                provider != null ? provider.getBusinessName() : null,
                user != null ? user.getFullName() : null,
                user != null ? user.getPhone() : null,
                user != null ? user.getAvatarUrl() : null,
                provider != null ? provider.getRatingAvg() : null,
                provider != null ? provider.getRatingCount() : 0,
                provider != null ? provider.getBaseLat() : null,
                provider != null ? provider.getBaseLng() : null
        );
    }
}
