package com.nhom6.motofix.dto.respond;

import com.nhom6.motofix.enums.MediaType;

public record UploadChatMediaResponse(
        String mediaPath,
        MediaType mediaType,
        String mimeType,
        long fileSizeBytes
) {}
