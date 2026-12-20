package com.nhom6.motofix.websocket;

import java.util.List;
import java.util.UUID;

public record OfferBatchPushApplicationEvent(
        UUID bookingId,
        List<OfferPushTarget> targets
) {
    public record OfferPushTarget(UUID providerId, UUID offerId, UUID eventId) {}
}
