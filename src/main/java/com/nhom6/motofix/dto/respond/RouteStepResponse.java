package com.nhom6.motofix.dto.respond;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record RouteStepResponse(
        String instruction,
        Double distanceM,
        Integer durationSeconds,
        String name,
        String maneuverType,
        String maneuverModifier,
        List<Double> location
) {
}
