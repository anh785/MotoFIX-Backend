package com.nhom6.motofix.service;

import com.nhom6.motofix.dto.respond.BookingRouteResponse;
import com.nhom6.motofix.entity.Booking;
import com.nhom6.motofix.entity.ProviderLocation;
import com.nhom6.motofix.exception.BadRequestException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class BookingRouteService {

    private final MapboxService mapboxService;
    private final Duration refreshInterval;
    private final ConcurrentHashMap<UUID, BookingRouteResponse> cache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Object> locks = new ConcurrentHashMap<>();
    private Clock clock = Clock.systemDefaultZone();

    @Autowired
    public BookingRouteService(
            MapboxService mapboxService,
            @Value("${booking.route.refresh-interval:30s}") Duration refreshInterval
    ) {
        this.mapboxService = mapboxService;
        this.refreshInterval = refreshInterval != null ? refreshInterval : Duration.ofSeconds(30);
    }

    @Autowired(required = false)
    public void setClock(Clock clock) {
        if (clock != null) {
            this.clock = clock;
        }
    }

    public BookingRouteResponse getOrRefreshRoute(Booking booking, ProviderLocation origin) {
        UUID bookingId = booking.getId();
        LocalDateTime now = LocalDateTime.now(clock);

        BookingRouteResponse existing = cache.get(bookingId);
        if (existing != null && existing.calculatedAt().plus(refreshInterval).isAfter(now)) {
            return existing;
        }

        Object lock = locks.computeIfAbsent(bookingId, id -> new Object());
        synchronized (lock) {
            LocalDateTime currentNow = LocalDateTime.now(clock);
            BookingRouteResponse cached = cache.get(bookingId);
            if (cached != null && cached.calculatedAt().plus(refreshInterval).isAfter(currentNow)) {
                return cached;
            }

            MapboxService.RouteDetails details = mapboxService.getDirections(
                    origin.getLatitude(),
                    origin.getLongitude(),
                    booking.getLatitude(),
                    booking.getLongitude()
            );
            if (details == null) {
                throw new BadRequestException("Không tìm thấy tuyến đường phù hợp từ vị trí thợ tới điểm cứu hộ");
            }

            int etaMinutes = Math.max(1, (int) Math.ceil(details.durationSeconds() / 60.0));
            BookingRouteResponse response = new BookingRouteResponse(
                    bookingId,
                    details.distanceM(),
                    details.durationSeconds(),
                    etaMinutes,
                    details.geometry(),
                    details.steps(),
                    currentNow,
                    origin.getRecordedAt()
            );
            cache.put(bookingId, response);
            return response;
        }
    }

    public void evict(UUID bookingId) {
        if (bookingId != null) {
            cache.remove(bookingId);
            locks.remove(bookingId);
        }
    }
}
