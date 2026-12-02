package com.nhom6.motofix.dto.request;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;

import java.time.Instant;

public record UpdateProviderLocationRequest(
        @NotNull(message = "Vĩ độ không được để trống")
        @DecimalMin(value = "-90.0", message = "Vĩ độ phải từ -90.0 đến 90.0")
        @DecimalMax(value = "90.0", message = "Vĩ độ phải từ -90.0 đến 90.0")
        Double latitude,

        @NotNull(message = "Kinh độ không được để trống")
        @DecimalMin(value = "-180.0", message = "Kinh độ phải từ -180.0 đến 180.0")
        @DecimalMax(value = "180.0", message = "Kinh độ phải từ -180.0 đến 180.0")
        Double longitude,

        @NotNull(message = "Độ chính xác GPS không được để trống")
        @Positive(message = "Độ chính xác GPS phải lớn hơn 0")
        Double accuracyM,

        @DecimalMin(value = "0.0", message = "Hướng di chuyển phải từ 0 đến 360 độ")
        @DecimalMax(value = "360.0", message = "Hướng di chuyển phải từ 0 đến 360 độ")
        Double heading,

        @PositiveOrZero(message = "Tốc độ di chuyển không được âm")
        Double speedMps,

        @NotNull(message = "Thời điểm lấy GPS (recordedAt) không được để trống")
        Instant recordedAt
) {
}
