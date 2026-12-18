package com.nhom6.motofix.dto.respond;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.nhom6.motofix.enums.BookingStatus;
import com.nhom6.motofix.enums.PaymentMethod;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record BookingResponse(
        UUID id,
        BookingStatus status,
        String problemDescription,
        String address,
        Double latitude,
        Double longitude,
        String vehicleBrand,
        String vehicleModel,
        String vehicleLicensePlate,
        List<UploadMediaResponse> media,
        Instant createdAt,
        Instant updatedAt,
        Instant completedAt,
        Instant reviewDeadline,
        Boolean isReviewed,
        UUID customerId,
        UUID providerId,
        PaymentMethod paymentMethod,
        BigDecimal totalAmount,
        Integer searchRound,
        Integer totalProviders,
        Double searchRadiusKm,
        Instant lastSearchAt,
        Instant nextSearchAvailableAt,
        Boolean canSearchAgain,
        Integer currentRoundCandidatesCount
) {
    public BookingResponse(UUID id, BookingStatus status, String problemDescription, String address,
                           Double latitude, Double longitude, String vehicleBrand, String vehicleModel,
                           String vehicleLicensePlate, List<UploadMediaResponse> media, Instant createdAt,
                           Instant updatedAt, Instant completedAt, Instant reviewDeadline,
                           Boolean isReviewed, UUID customerId, UUID providerId, PaymentMethod paymentMethod,
                           BigDecimal totalAmount, Integer searchRound, Integer totalProviders,
                           Double searchRadiusKm, Instant lastSearchAt,
                           Instant nextSearchAvailableAt, Boolean canSearchAgain) {
        this(id, status, problemDescription, address, latitude, longitude, vehicleBrand, vehicleModel,
                vehicleLicensePlate, media, createdAt, updatedAt, completedAt, reviewDeadline, isReviewed,
                customerId, providerId, paymentMethod, totalAmount, searchRound, totalProviders,
                searchRadiusKm, lastSearchAt, nextSearchAvailableAt, canSearchAgain, null);
    }

    public BookingResponse(UUID id, BookingStatus status, String problemDescription, String address,
                           Double latitude, Double longitude, String vehicleBrand, String vehicleModel,
                           String vehicleLicensePlate, List<UploadMediaResponse> media, Instant createdAt,
                           Instant updatedAt, Instant completedAt, Instant reviewDeadline,
                           Boolean isReviewed, UUID customerId, UUID providerId, PaymentMethod paymentMethod,
                           BigDecimal totalAmount, Integer searchRound, Integer totalProviders) {
        this(id, status, problemDescription, address, latitude, longitude, vehicleBrand, vehicleModel,
                vehicleLicensePlate, media, createdAt, updatedAt, completedAt, reviewDeadline, isReviewed,
                customerId, providerId, paymentMethod, totalAmount, searchRound, totalProviders,
                null, null, null, null);
    }

    public BookingResponse(
            UUID id,
            BookingStatus status,
            String problemDescription,
            String address,
            Double latitude,
            Double longitude,
            String vehicleBrand,
            String vehicleModel,
            String vehicleLicensePlate,
            List<UploadMediaResponse> media,
            Instant createdAt,
            Instant updatedAt,
            Instant completedAt,
            Instant reviewDeadline,
            Boolean isReviewed,
            UUID customerId,
            UUID providerId,
            PaymentMethod paymentMethod,
            BigDecimal totalAmount,
            Integer searchRound
    ) {
        this(id, status, problemDescription, address, latitude, longitude, vehicleBrand, vehicleModel, vehicleLicensePlate, media, createdAt, updatedAt, completedAt, reviewDeadline, isReviewed, customerId, providerId, paymentMethod, totalAmount, searchRound, null);
    }

    public BookingResponse(
            UUID id,
            BookingStatus status,
            String problemDescription,
            String address,
            Double latitude,
            Double longitude,
            String vehicleBrand,
            String vehicleModel,
            String vehicleLicensePlate,
            List<UploadMediaResponse> media,
            Instant createdAt,
            Instant updatedAt,
            UUID customerId,
            UUID providerId,
            PaymentMethod paymentMethod,
            BigDecimal totalAmount,
            Integer searchRound
    ) {
        this(id, status, problemDescription, address, latitude, longitude, vehicleBrand, vehicleModel, vehicleLicensePlate, media, createdAt, updatedAt, null, null, null, customerId, providerId, paymentMethod, totalAmount, searchRound, null);
    }

    public BookingResponse(
            UUID id,
            BookingStatus status,
            String problemDescription,
            List<UploadMediaResponse> media,
            Double latitude,
            Double longitude,
            Instant createdAt,
            UUID customerId,
            UUID providerId,
            PaymentMethod paymentMethod,
            BigDecimal totalAmount
    ) {
        this(id, status, problemDescription, null, latitude, longitude, null, null, null, media, createdAt, null, null, null, null, customerId, providerId, paymentMethod, totalAmount, 1, null);
    }

    public BookingResponse(
            UUID id,
            BookingStatus status,
            String problemDescription,
            String address,
            Double latitude,
            Double longitude,
            String vehicleBrand,
            String vehicleModel,
            String vehicleLicensePlate,
            List<UploadMediaResponse> media,
            Instant createdAt,
            Instant updatedAt,
            UUID customerId,
            UUID providerId,
            PaymentMethod paymentMethod,
            BigDecimal totalAmount
    ) {
        this(id, status, problemDescription, address, latitude, longitude, vehicleBrand, vehicleModel, vehicleLicensePlate, media, createdAt, updatedAt, null, null, null, customerId, providerId, paymentMethod, totalAmount, 1, null);
    }
}

