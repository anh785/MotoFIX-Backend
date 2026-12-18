package com.nhom6.motofix.mapper;

import com.nhom6.motofix.dto.request.CreateBookingRequest;
import com.nhom6.motofix.dto.respond.BookingResponse;
import com.nhom6.motofix.dto.respond.UploadMediaResponse;
import com.nhom6.motofix.entity.Booking;
import com.nhom6.motofix.entity.BookingMedia;
import com.nhom6.motofix.enums.QuoteStatus;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import java.math.BigDecimal;
import java.util.Objects;

@Mapper(componentModel = "spring")
public abstract class BookingMapper {

    @org.springframework.beans.factory.annotation.Autowired
    protected com.nhom6.motofix.service.BookingSearchPolicy searchPolicy;

    @Mapping(target = "id", ignore = true)
    @Mapping(target = "customer", ignore = true)
    @Mapping(target = "provider", ignore = true)
    @Mapping(target = "status", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "offers", ignore = true)
    @Mapping(target = "quotes", ignore = true)
    @Mapping(target = "media", ignore = true)
    @Mapping(target = "paymentMethod", ignore = true)
    @Mapping(target = "searchRound", ignore = true)
    @Mapping(target = "lastSearchAt", ignore = true)
    @Mapping(target = "lastSearchCandidatesCount", ignore = true)
    @Mapping(target = "completedAt", ignore = true)
    @Mapping(target = "review", ignore = true)
    public abstract Booking toBooking(CreateBookingRequest request);

    @Mapping(target = "customerId", source = "customer.id")
    @Mapping(target = "providerId", source = "provider.id")
    @Mapping(target = "completedAt", source = "completedAt")
    @Mapping(target = "reviewDeadline", expression = "java(extractReviewDeadline(booking))")
    @Mapping(target = "isReviewed", expression = "java(booking.getReview() != null)")
    @Mapping(target = "totalAmount", expression = "java(extractAcceptedTotalAmount(booking))")
    @Mapping(target = "totalProviders", ignore = true)
    @Mapping(target = "searchRound", expression = "java(searchPolicy.round(booking))")
    @Mapping(target = "searchRadiusKm", expression = "java(searchPolicy.radiusKm(booking))")
    @Mapping(target = "nextSearchAvailableAt", expression = "java(searchPolicy.nextSearchAvailableAt(booking))")
    @Mapping(target = "canSearchAgain", expression = "java(searchPolicy.canSearchAgain(booking))")
    @Mapping(target = "currentRoundCandidatesCount", source = "lastSearchCandidatesCount")
    public abstract BookingResponse toBookingResponse(Booking booking);

    public BookingResponse toBookingResponse(Booking booking, Integer totalProviders) {
        BookingResponse base = toBookingResponse(booking);
        if (base == null) {
            return null;
        }
        return new BookingResponse(
                base.id(),
                base.status(),
                base.problemDescription(),
                base.address(),
                base.latitude(),
                base.longitude(),
                base.vehicleBrand(),
                base.vehicleModel(),
                base.vehicleLicensePlate(),
                base.media(),
                base.createdAt(),
                base.updatedAt(),
                base.completedAt(),
                base.reviewDeadline(),
                base.isReviewed(),
                base.customerId(),
                base.providerId(),
                base.paymentMethod(),
                base.totalAmount(),
                base.searchRound(),
                totalProviders,
                base.searchRadiusKm(),
                base.lastSearchAt(),
                base.nextSearchAvailableAt(),
                base.canSearchAgain(),
                base.currentRoundCandidatesCount()
        );
    }

    public java.time.Instant extractReviewDeadline(Booking booking) {
        if (booking == null) {
            return null;
        }
        java.time.Instant completedAt = booking.getCompletedAt();
        if (completedAt == null && booking.getStatus() == com.nhom6.motofix.enums.BookingStatus.COMPLETED) {
            completedAt = booking.getUpdatedAt() != null ? booking.getUpdatedAt() : booking.getCreatedAt();
        }
        return completedAt != null ? completedAt.plus(java.time.Duration.ofHours(168)) : null;
    }

    public BigDecimal extractAcceptedTotalAmount(Booking booking) {
        if (booking == null || booking.getQuotes() == null) {
            return null;
        }
        return booking.getQuotes().stream()
                .filter(q -> q.getStatus() == QuoteStatus.ACCEPTED)
                .sorted(java.util.Comparator.comparing(com.nhom6.motofix.entity.RepairQuote::getVersion, java.util.Comparator.nullsLast(java.util.Comparator.reverseOrder())))
                .map(com.nhom6.motofix.entity.RepairQuote::getTotalAmount)
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
    }

    public abstract UploadMediaResponse toUploadMediaResponse(BookingMedia media);
}
