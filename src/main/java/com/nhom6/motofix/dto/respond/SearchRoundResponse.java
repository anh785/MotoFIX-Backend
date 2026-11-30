package com.nhom6.motofix.dto.respond;

public record SearchRoundResponse(
        Integer round,
        Double radiusKm,
        Integer candidatesCount,
        Integer totalProviders,
        String message
) {
    public SearchRoundResponse(
            Integer round,
            Double radiusKm,
            Integer candidatesCount,
            String message
    ) {
        this(round, radiusKm, candidatesCount, null, message);
    }
}
