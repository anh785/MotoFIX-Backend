package com.nhom6.motofix.dto.respond;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.nhom6.motofix.enums.BookingStatus;
import com.nhom6.motofix.enums.PaymentMethod;

import java.math.BigDecimal;
import java.time.LocalDateTime;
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
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        LocalDateTime completedAt,
        LocalDateTime reviewDeadline,
        Boolean isReviewed,
        UUID customerId,
        UUID providerId,
        PaymentMethod paymentMethod,
        BigDecimal totalAmount,
        Integer searchRound,
        Integer totalProviders,
        Double searchRadiusKm,
        LocalDateTime lastSearchAt,
        LocalDateTime nextSearchAvailableAt,
        Boolean canSearchAgain
) {
    public BookingResponse(UUID id, BookingStatus status, String problemDescription, String address,
                           Double latitude, Double longitude, String vehicleBrand, String vehicleModel,
                           String vehicleLicensePlate, List<UploadMediaResponse> media, LocalDateTime createdAt,
                           LocalDateTime updatedAt, LocalDateTime completedAt, LocalDateTime reviewDeadline,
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
            LocalDateTime createdAt,
            LocalDateTime updatedAt,
            LocalDateTime completedAt,
            LocalDateTime reviewDeadline,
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
            LocalDateTime createdAt,
            LocalDateTime updatedAt,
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
            LocalDateTime createdAt,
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
            LocalDateTime createdAt,
            LocalDateTime updatedAt,
            UUID customerId,
            UUID providerId,
            PaymentMethod paymentMethod,
            BigDecimal totalAmount
    ) {
        this(id, status, problemDescription, address, latitude, longitude, vehicleBrand, vehicleModel, vehicleLicensePlate, media, createdAt, updatedAt, null, null, null, customerId, providerId, paymentMethod, totalAmount, 1, null);
    }
}

