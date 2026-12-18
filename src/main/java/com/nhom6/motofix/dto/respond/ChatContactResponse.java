package com.nhom6.motofix.dto.respond;

import java.util.UUID;

public record ChatContactResponse(
        UUID bookingId,
        String counterpartName,
        String counterpartPhone,
        String counterpartRole,
        boolean canCall
) {}
