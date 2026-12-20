package com.nhom6.motofix.dto.respond;

import java.util.List;

public record AdminDashboardResponse(
        long totalCustomers,
        long totalProviders,
        long approvedProviders,
        long pendingProviders,
        long rejectedProviders,
        long onlineProviders,
        long availableProviders,
        long totalBookings,
        long activeBookings,
        long completedBookings,
        long cancelledBookings,
        double successRatePercent,
        String successRateFormula,
        int days,
        List<AdminDailyBookingPoint> dailyBookings
) {
    public record AdminDailyBookingPoint(
            String date,
            long total,
            long completed,
            long cancelled,
            long active
    ) {}
}
