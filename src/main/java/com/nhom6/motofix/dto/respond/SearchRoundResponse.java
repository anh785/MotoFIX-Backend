package com.nhom6.motofix.dto.respond;

public record SearchRoundResponse(
        Integer round,
        Double radiusKm,
        Integer candidatesCount,
        Integer totalProviders,
        String message,
        Integer searchRound,
        Double searchRadiusKm,
        java.time.Instant lastSearchAt,
        java.time.Instant nextSearchAvailableAt,
        Boolean canSearchAgain,
        Integer currentRoundCandidatesCount
) {
    public SearchRoundResponse(Integer round, Double radiusKm, Integer candidatesCount,
                               Integer totalProviders, String message,
                               Integer searchRound, Double searchRadiusKm,
                               java.time.Instant lastSearchAt,
                               java.time.Instant nextSearchAvailableAt,
                               Boolean canSearchAgain) {
        this(round, radiusKm, candidatesCount, totalProviders, message, searchRound, searchRadiusKm,
                lastSearchAt, nextSearchAvailableAt, canSearchAgain, candidatesCount);
    }

    public SearchRoundResponse(Integer round, Double radiusKm, Integer candidatesCount,
                               Integer totalProviders, String message) {
        this(round, radiusKm, candidatesCount, totalProviders, message, round, radiusKm, null, null, false);
    }

    public SearchRoundResponse(
            Integer round,
            Double radiusKm,
            Integer candidatesCount,
            String message
    ) {
        this(round, radiusKm, candidatesCount, null, message);
    }
}
