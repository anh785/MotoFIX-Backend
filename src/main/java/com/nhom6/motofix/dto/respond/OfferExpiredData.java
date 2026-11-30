package com.nhom6.motofix.dto.respond;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.UUID;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record OfferExpiredData(
        UUID offerId,
        UUID providerId,
        UUID bookingId
) {
}
