package com.nhom6.motofix.dto.request;

import jakarta.validation.constraints.NotBlank;

public record UpdateUserStatusRequest(
        @NotBlank(message = "Trạng thái tài khoản là bắt buộc")
        String status
) {
}
