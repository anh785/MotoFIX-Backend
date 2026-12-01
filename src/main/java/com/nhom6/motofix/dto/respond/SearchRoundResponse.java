package com.nhom6.motofix.dto.respond;

public record SearchRoundResponse(
        Integer round,
        Double radiusKm,
        Integer candidatesCount,
        Integer totalProviders,
        String message,
        Integer searchRound,
        Double searchRadiusKm,
        java.time.LocalDateTime lastSearchAt,
        java.time.LocalDateTime nextSearchAvailableAt,
        Boolean canSearchAgain
) {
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
