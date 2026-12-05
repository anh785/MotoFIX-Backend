package com.nhom6.motofix.dto.respond;

public record SignedDocumentUrlResponse(
        String url,
        int expiresInSeconds
) {
}
