package com.nhom6.motofix.service;

import com.nhom6.motofix.dto.respond.BookingRouteResponse;
import com.nhom6.motofix.entity.Booking;
import com.nhom6.motofix.entity.ProviderLocation;
import com.nhom6.motofix.exception.BadRequestException;
import com.nhom6.motofix.exception.TooManyRequestsException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Điều phối gọi Mapbox Directions API cho một booking:
 * - Không lưu trữ/cache kết quả tuyến đường đã hoàn thành (tuân thủ điều khoản Mapbox).
 * - Gộp (coalesce) các request đồng thời đang xử lý trên cùng booking để tránh gọi trùng Mapbox.
 * - Giới hạn tần suất làm mới theo BOOKING_ROUTE_REFRESH_INTERVAL (mặc định 30s) và trả HTTP 429 kèm Retry-After.
 */
@Service
public class BookingRouteService {

    private record RateLimitKey(UUID bookingId, UUID userId) {}

    private final MapboxService mapboxService;
    private final Duration refreshInterval;
    private final ConcurrentHashMap<UUID, CompletableFuture<BookingRouteResponse>> inFlight = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<RateLimitKey, Instant> lastRequestedAt = new ConcurrentHashMap<>();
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

    public BookingRouteResponse getRoute(Booking booking, ProviderLocation origin, UUID userId) {
        UUID bookingId = booking.getId();
        Instant now = Instant.now(clock);

        // Nếu đang có request in-flight cho cùng bookingId -> gộp để dùng chung 1 lần gọi Mapbox
        CompletableFuture<BookingRouteResponse> existingInFlight = inFlight.get(bookingId);
        if (existingInFlight != null) {
            return awaitFuture(existingInFlight);
        }

        // Kiểm tra giới hạn tần suất làm mới cho (bookingId, userId)
        RateLimitKey rlKey = new RateLimitKey(bookingId, userId);
        Instant prev = lastRequestedAt.get(rlKey);
        if (prev != null) {
            Instant nextAllowed = prev.plus(refreshInterval);
            if (now.isBefore(nextAllowed)) {
                long retryAfter = Math.max(1L, Duration.between(now, nextAllowed).toSeconds());
                throw new TooManyRequestsException(
                        "Tuyến đường vừa được làm mới, vui lòng thử lại sau " + retryAfter + " giây",
                        retryAfter
                );
            }
        }

        CompletableFuture<BookingRouteResponse> created = new CompletableFuture<>();
        CompletableFuture<BookingRouteResponse> raceWinner = inFlight.putIfAbsent(bookingId, created);
        if (raceWinner != null) {
            return awaitFuture(raceWinner);
        }

        try {
            MapboxService.RouteDetails details = mapboxService.getDirections(
                    origin.getLatitude(),
                    origin.getLongitude(),
                    booking.getLatitude(),
                    booking.getLongitude()
            );
            if (details == null) {
                throw new BadRequestException("Không tìm thấy tuyến đường phù hợp từ vị trí thợ tới điểm cứu hộ");
            }

            Instant completedAt = Instant.now(clock);
            int etaMinutes = Math.max(1, (int) Math.ceil(details.durationSeconds() / 60.0));
            BookingRouteResponse response = new BookingRouteResponse(
                    bookingId,
                    details.distanceM(),
                    details.durationSeconds(),
                    etaMinutes,
                    details.geometry(),
                    details.steps(),
                    LocalDateTime.ofInstant(completedAt, clock.getZone()),
                    LocalDateTime.ofInstant(origin.getRecordedAt(), clock.getZone())
            );
            lastRequestedAt.put(rlKey, completedAt);
            created.complete(response);
            return response;
        } catch (RuntimeException ex) {
            created.completeExceptionally(ex);
            throw ex;
        } finally {
            inFlight.remove(bookingId, created);
        }
    }

    private BookingRouteResponse awaitFuture(CompletableFuture<BookingRouteResponse> future) {
        try {
            return future.join();
        } catch (CompletionException ex) {
            if (ex.getCause() instanceof RuntimeException re) {
                throw re;
            }
            throw new RuntimeException(ex.getCause());
        }
    }

    public void evict(UUID bookingId) {
        if (bookingId != null) {
            inFlight.remove(bookingId);
            lastRequestedAt.keySet().removeIf(k -> bookingId.equals(k.bookingId()));
        }
    }
}
