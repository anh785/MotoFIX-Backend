package com.nhom6.motofix.dto.respond;

import java.time.Instant;

/** Availability-only update: it does not replace the last search round's counts. */
public record SearchAvailabilityResponse(
        Integer round,
        Double radiusKm,
        Integer searchRound,
        Double searchRadiusKm,
        Instant lastSearchAt,
        Instant nextSearchAvailableAt,
        Boolean canSearchAgain,
        Integer currentRoundCandidatesCount
) {
    public SearchAvailabilityResponse(Integer round, Double radiusKm, Integer searchRound,
                                      Double searchRadiusKm, Instant lastSearchAt,
                                      Instant nextSearchAvailableAt, Boolean canSearchAgain) {
        this(round, radiusKm, searchRound, searchRadiusKm, lastSearchAt,
                nextSearchAvailableAt, canSearchAgain, null);
    }

    public SearchAvailabilityResponse(Integer searchRound, Double searchRadiusKm, Instant lastSearchAt,
                                      Instant nextSearchAvailableAt, Boolean canSearchAgain) {
        this(searchRound, searchRadiusKm, searchRound, searchRadiusKm, lastSearchAt,
                nextSearchAvailableAt, canSearchAgain);
    }
}
