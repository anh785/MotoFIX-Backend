package com.nhom6.motofix.dto.respond;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.nhom6.motofix.enums.OfferStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record IncomingOfferResponse(
        UUID offerId,
        UUID bookingId,
        OfferStatus status,
        String problemDescription,
        String address,
        Double latitude,
        Double longitude,
        String vehicleBrand,
        String vehicleModel,
        String vehicleLicensePlate,
        List<UploadMediaResponse> media,
        Double distanceM,
        Integer routeDurationSeconds,
        Instant sentAt,
        Instant expiresAt,
        BigDecimal estimatedMin,
        BigDecimal estimatedMax,
        Integer estimatedArrivalMinutes,
        String note,
        String customerName,
        String customerAvatarUrl
) {
    public IncomingOfferResponse(
            UUID offerId,
            UUID bookingId,
            OfferStatus status,
            String problemDescription,
            String address,
            Double latitude,
            Double longitude,
            String vehicleBrand,
            String vehicleModel,
            String vehicleLicensePlate,
            List<UploadMediaResponse> media,
            Double distanceM,
            Integer routeDurationSeconds,
            Instant sentAt,
            Instant expiresAt,
            BigDecimal estimatedMin,
            BigDecimal estimatedMax,
            Integer estimatedArrivalMinutes,
            String note
    ) {
        this(offerId, bookingId, status, problemDescription, address, latitude, longitude, vehicleBrand, vehicleModel, vehicleLicensePlate, media, distanceM, routeDurationSeconds, sentAt, expiresAt, estimatedMin, estimatedMax, estimatedArrivalMinutes, note, null, null);
    }

    public IncomingOfferResponse(
            UUID offerId,
            UUID bookingId,
            OfferStatus status,
            String problemDescription,
            String address,
            Double latitude,
            Double longitude,
            String vehicleBrand,
            String vehicleModel,
            String vehicleLicensePlate,
            List<UploadMediaResponse> media,
            Double distanceM,
            Instant sentAt,
            Instant expiresAt,
            BigDecimal estimatedMin,
            BigDecimal estimatedMax,
            Integer estimatedArrivalMinutes,
            String note
    ) {
        this(offerId, bookingId, status, problemDescription, address, latitude, longitude, vehicleBrand, vehicleModel, vehicleLicensePlate, media, distanceM, null, sentAt, expiresAt, estimatedMin, estimatedMax, estimatedArrivalMinutes, note);
    }

    public IncomingOfferResponse(
            UUID offerId,
            UUID bookingId,
            String problemDescription,
            Double latitude,
            Double longitude,
            Double distanceM,
            Instant sentAt,
            Instant expiresAt
    ) {
        this(offerId, bookingId, OfferStatus.PENDING, problemDescription, null, latitude, longitude, null, null, null, null, distanceM, null, sentAt, expiresAt, null, null, null, null);
    }

    public static IncomingOfferResponse from(com.nhom6.motofix.entity.BookingOffer o) {
        if (o == null) return null;
        com.nhom6.motofix.entity.Booking b = o.getBooking();
        List<UploadMediaResponse> mediaResponses = (b != null && b.getMedia() != null) ?
                b.getMedia().stream()
                        .map(m -> new UploadMediaResponse(m.getUrl(), m.getType()))
                        .toList() : null;

        String customerName = null;
        String customerAvatarUrl = null;
        if (b != null) {
            try {
                com.nhom6.motofix.entity.User customer = b.getCustomer();
                if (customer != null) {
                    customerName = customer.getFullName();
                    customerAvatarUrl = customer.getAvatarUrl();
                }
            } catch (Exception ignored) {
                // Detached proxy without initialized customer in unit tests
            }
        }

        return new IncomingOfferResponse(
                o.getId(),
                b != null ? b.getId() : null,
                o.getStatus(),
                b != null ? b.getProblemDescription() : null,
                b != null ? b.getAddress() : null,
                b != null ? b.getLatitude() : null,
                b != null ? b.getLongitude() : null,
                b != null ? b.getVehicleBrand() : null,
                b != null ? b.getVehicleModel() : null,
                b != null ? b.getVehicleLicensePlate() : null,
                mediaResponses,
                o.getDistanceM(),
                o.getRouteDurationSeconds(),
                o.getCreatedAt(),
                o.getExpiresAt(),
                o.getEstimatedMin(),
                o.getEstimatedMax(),
                o.getEstimatedArrivalMinutes(),
                o.getNote(),
                customerName,
                customerAvatarUrl
        );
    }
}
