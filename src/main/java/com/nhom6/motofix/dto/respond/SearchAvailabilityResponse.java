package com.nhom6.motofix.dto.respond;

import java.time.LocalDateTime;

/** Availability-only update: it does not replace the last search round's counts. */
public record SearchAvailabilityResponse(
        Integer round,
        Double radiusKm,
        Integer searchRound,
        Double searchRadiusKm,
        LocalDateTime lastSearchAt,
        LocalDateTime nextSearchAvailableAt,
        Boolean canSearchAgain
) {
    public SearchAvailabilityResponse(Integer searchRound, Double searchRadiusKm, LocalDateTime lastSearchAt,
                                      LocalDateTime nextSearchAvailableAt, Boolean canSearchAgain) {
        this(searchRound, searchRadiusKm, searchRound, searchRadiusKm, lastSearchAt,
                nextSearchAvailableAt, canSearchAgain);
    }
}
