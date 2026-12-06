package com.nhom6.motofix;

import com.nhom6.motofix.dto.request.CancelBookingRequest;
import com.nhom6.motofix.dto.request.CreateBookingRequest;
import com.nhom6.motofix.dto.respond.BookingResponse;
import com.nhom6.motofix.dto.respond.SearchRoundResponse;
import com.nhom6.motofix.entity.Role;
import com.nhom6.motofix.entity.User;
import com.nhom6.motofix.enums.BookingStatus;
import com.nhom6.motofix.repository.BookingOfferRepository;
import com.nhom6.motofix.repository.BookingRepository;
import com.nhom6.motofix.repository.RoleRepository;
import com.nhom6.motofix.repository.UserRepository;
import com.nhom6.motofix.service.BookingService;
import com.nhom6.motofix.service.MapboxService;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.when;

@SpringBootTest
class MapboxPerformanceAndConcurrencyTests {

    // Tọa độ riêng biệt (Nha Trang) để cô lập hoàn toàn
    private static final double LAT = 12.2388;
    private static final double LNG = 109.1967;

    @Autowired private BookingService bookingService;
    @Autowired private BookingRepository bookingRepository;
    @Autowired private BookingOfferRepository offerRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private RoleRepository roleRepository;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManagerFactory emf;
    @Autowired private PlatformTransactionManager transactionManager;

    @MockitoBean private MapboxService mapboxService;

    private UUID customerRoleId;
    private UUID providerRoleId;
    private final List<UUID> bookingIds = new ArrayList<>();
    private final List<UUID> providerIds = new ArrayList<>();
    private final List<UUID> userIds = new ArrayList<>();

    @BeforeEach
    void setup() {
        customerRoleId = role("CUSTOMER");
        providerRoleId = role("PROVIDER");
    }

    @AfterEach
    void cleanup() {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            deleteByIds("DELETE FROM booking_offers WHERE booking_id = ?", bookingIds);
            deleteByIds("DELETE FROM bookings WHERE id = ?", bookingIds);
            deleteByIds("DELETE FROM provider_locations WHERE provider_id = ?", providerIds);
            deleteByIds("DELETE FROM provider_profile WHERE id = ?", providerIds);
            deleteByIds("DELETE FROM user_roles WHERE user_id = ?", userIds);
            deleteByIds("DELETE FROM users WHERE id = ?", userIds);
        });
        bookingIds.clear();
        providerIds.clear();
        userIds.clear();
    }

    private void deleteByIds(String sql, List<UUID> ids) {
        if (!ids.isEmpty()) {
            jdbc.batchUpdate(sql, ids.stream().map(id -> new Object[]{id}).toList());
        }
    }

    private UUID role(String name) {
        return roleRepository.findByName(name).orElseGet(() -> {
            Role r = new Role();
            r.setName(name);
            return roleRepository.save(r);
        }).getId();
    }

    private User createCustomer() {
        UUID id = UUID.randomUUID();
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbc.update(
                    "INSERT INTO users(id,full_name,email,phone,password_hash,status,\"current_role\",token_version,created_at,updated_at) VALUES (?,?,?,?,?,?,?,?,?,?)",
                    id, "Perf Customer", "perf_c_" + id + "@motofix.vn",
                    "03" + String.format("%015d", id.getLeastSignificantBits() & 0x3FFFFFFFFFFFFL),
                    "test-only", "active", "CUSTOMER", 0, now, now
            );
            jdbc.update("INSERT INTO user_roles(user_id,role_id) VALUES (?,?)", id, customerRoleId);
        });
        userIds.add(id);
        return userRepository.findById(id).orElseThrow();
    }

    private void seedProviders(int count) {
        List<Object[]> users = new ArrayList<>();
        List<Object[]> roles = new ArrayList<>();
        List<Object[]> profiles = new ArrayList<>();
        List<Object[]> locations = new ArrayList<>();
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        Timestamp tsNow = Timestamp.from(Instant.now());

        for (int i = 0; i < count; i++) {
            UUID userId = UUID.randomUUID();
            UUID provId = UUID.randomUUID();
            double lat = LAT + (i % 10) * 0.0008;
            double lng = LNG + (i / 10) * 0.0008;
            users.add(new Object[]{
                    userId, "Perf Provider " + i, "perf_p_" + userId + "@motofix.vn",
                    "03" + String.format("%015d", userId.getLeastSignificantBits() & 0x3FFFFFFFFFFFFL),
                    "test-only", "active", "PROVIDER", 0, now, now
            });
            roles.add(new Object[]{userId, providerRoleId});
            profiles.add(new Object[]{provId, userId, "Tiệm Perf " + i, "Nha Trang", (float) lat, (float) lng, 10f, "APPROVED", true, 0, now, now});
            locations.add(new Object[]{provId, lat, lng, 8.0, 0.0, 0.0, tsNow, tsNow});
            userIds.add(userId);
            providerIds.add(provId);
        }

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbc.batchUpdate("INSERT INTO users(id,full_name,email,phone,password_hash,status,\"current_role\",token_version,created_at,updated_at) VALUES (?,?,?,?,?,?,?,?,?,?)", users);
            jdbc.batchUpdate("INSERT INTO user_roles(user_id,role_id) VALUES (?,?)", roles);
            jdbc.batchUpdate("INSERT INTO provider_profile(id,user_id,business_name,address,base_lat,base_lng,service_radius_km,approval_status,is_active,rating_count,created_at,updated_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?)", profiles);
            jdbc.batchUpdate("INSERT INTO provider_locations(provider_id,latitude,longitude,accuracy_m,heading,speed_mps,recorded_at,updated_at) VALUES (?,?,?,?,?,?,?,?)", locations);
        });
    }

    private AtomicInteger stubMatrixBatchCounter() {
        AtomicInteger batchCalls = new AtomicInteger(0);
        when(mapboxService.calculateMatrix(anyList(), anyDouble(), anyDouble())).thenAnswer(inv -> {
            List<MapboxService.CoordinateOrigin> origins = inv.getArgument(0);
            int batches = (int) Math.ceil(origins.size() / 24.0);
            batchCalls.addAndGet(batches);
            Map<UUID, MapboxService.RouteMetrics> result = new LinkedHashMap<>();
            for (MapboxService.CoordinateOrigin o : origins) {
                result.put(o.providerId(), new MapboxService.RouteMetrics(950.0, 140));
            }
            return result;
        });
        return batchCalls;
    }

    @Test
    @DisplayName("Benchmark 1, 2, 24, 25, 49, 125 providers + GiST index EXPLAIN trên Supabase")
    void benchmarkProviderScaling_and_verifyGistIndexPlan() {
        List<Integer> counts = List.of(1, 2, 24, 25, 49, 125);
        Statistics stats = emf.unwrap(SessionFactory.class).getStatistics();
        stats.setStatisticsEnabled(true);

        int seededSoFar = 0;
        for (int target : counts) {
            seedProviders(target - seededSoFar);
            seededSoFar = target;
            User customer = createCustomer();
            AtomicInteger mapboxBatches = stubMatrixBatchCounter();

            stats.clear();
            long t0 = System.nanoTime();
            BookingResponse resp = bookingService.createBooking(
                    new CreateBookingRequest("Perf test " + target, null, LAT, LNG, "Nha Trang", "Honda", "Wave", null),
                    customer.getId()
            );
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);
            bookingIds.add(resp.id());

            long prepared = stats.getPrepareStatementCount();
            int expectedBatches = (int) Math.ceil(target / 24.0);
            System.out.printf("BENCHMARK providers=%d elapsedMs=%d mapboxBatches=%d dbPrepared=%d totalProviders=%d%n",
                    target, elapsedMs, mapboxBatches.get(), prepared, resp.totalProviders());

            assertEquals(target, resp.totalProviders());
            assertEquals(expectedBatches, mapboxBatches.get(), "Số batch Mapbox Matrix 24+1 phải đúng cho " + target + " thợ");
            assertTrue(prepared < 50, "Không được có N+1 query cho " + target + " thợ, prepared=" + prepared);
        }

        // Kiểm tra GiST index plan trên Supabase (với enable_seqscan=off để xác nhận planner dùng được GiST)
        List<String> planLines = new TransactionTemplate(transactionManager).execute(status -> {
            jdbc.execute("SET LOCAL enable_seqscan = off");
            return jdbc.queryForList(
                    """
                    EXPLAIN (FORMAT TEXT)
                    SELECT pl.provider_id
                    FROM provider_locations pl
                    WHERE extensions.ST_DWithin(
                        pl.location,
                        extensions.ST_SetSRID(extensions.ST_MakePoint(?, ?), 4326)::extensions.geography,
                        3000.0
                    )
                    """,
                    String.class, LNG, LAT
            );
        });
        assertNotNull(planLines);
        String planText = String.join("\n", planLines);
        System.out.println("EXPLAIN PLAN:\n" + planText);
        assertTrue(planText.contains("idx_provider_locations_location_gist"),
                "Planner phải sử dụng idx_provider_locations_location_gist: " + planText);
    }

    @Test
    @DisplayName("Concurrency: 2 tab bấm mở rộng tìm kiếm đồng thời không gửi trùng và chỉ tăng 1 round; hủy đơn khi Mapbox đang bay không tạo offer mồ côi")
    void concurrentSearchRound_and_cancelDuringMapboxFlight() throws Exception {
        seedProviders(5);
        User c1 = createCustomer();
        stubMatrixBatchCounter();

        BookingResponse b1 = bookingService.createBooking(
                new CreateBookingRequest("Race round", null, LAT, LNG, "Nha Trang", "Honda", "Lead", null),
                c1.getId()
        );
        bookingIds.add(b1.id());
        jdbc.update("UPDATE bookings SET last_search_at = ? WHERE id = ?", LocalDateTime.now(ZoneOffset.UTC).minusMinutes(16), b1.id());

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch start = new CountDownLatch(1);
            Callable<Boolean> task = () -> {
                start.await();
                try {
                    SearchRoundResponse r = bookingService.triggerSearchRound(b1.id(), null, c1);
                    return r.round() == 2;
                } catch (RuntimeException ex) {
                    return false;
                }
            };
            Future<Boolean> f1 = pool.submit(task);
            Future<Boolean> f2 = pool.submit(task);
            start.countDown();
            int successes = (f1.get(30, TimeUnit.SECONDS) ? 1 : 0) + (f2.get(30, TimeUnit.SECONDS) ? 1 : 0);
            assertEquals(1, successes, "Chỉ 1 tab được phép nâng round tìm kiếm đồng thời");
            assertEquals(2, bookingRepository.findById(b1.id()).orElseThrow().getSearchRound());
            assertEquals(5, offerRepository.findByBookingId(b1.id()).size());
        } finally {
            pool.shutdownNow();
        }

        // Hủy booking trong lúc Mapbox Matrix đang bay cho triggerSearchRound -> không lưu offer mồ côi
        User c2 = createCustomer();
        BookingResponse b2 = bookingService.createBooking(
                new CreateBookingRequest("Cancel in flight", null, LAT, LNG, "Nha Trang", "Yamaha", "Sirius", null),
                c2.getId()
        );
        bookingIds.add(b2.id());
        jdbc.update("UPDATE bookings SET last_search_at = ? WHERE id = ?", LocalDateTime.now(ZoneOffset.UTC).minusMinutes(16), b2.id());

        CountDownLatch enteredMapbox = new CountDownLatch(1);
        CountDownLatch cancelledDone = new CountDownLatch(1);
        when(mapboxService.calculateMatrix(anyList(), anyDouble(), anyDouble())).thenAnswer(inv -> {
            enteredMapbox.countDown();
            cancelledDone.await(15, TimeUnit.SECONDS);
            List<MapboxService.CoordinateOrigin> origins = inv.getArgument(0);
            Map<UUID, MapboxService.RouteMetrics> result = new LinkedHashMap<>();
            for (MapboxService.CoordinateOrigin o : origins) {
                result.put(o.providerId(), new MapboxService.RouteMetrics(950.0, 140));
            }
            return result;
        });

        ExecutorService cancelPool = Executors.newSingleThreadExecutor();
        try {
            Future<?> searchFuture = cancelPool.submit(() -> {
                try {
                    bookingService.triggerSearchRound(b2.id(), null, c2);
                } catch (RuntimeException ignored) {
                    // Expected ConflictException once booking is CANCELLED
                }
            });
            assertTrue(enteredMapbox.await(15, TimeUnit.SECONDS));
            bookingService.cancelBooking(b2.id(), new CancelBookingRequest("Hủy giữa chừng"), c2);
            cancelledDone.countDown();
            searchFuture.get(15, TimeUnit.SECONDS);

            assertEquals(BookingStatus.CANCELLED, bookingRepository.findById(b2.id()).orElseThrow().getStatus());
            assertTrue(offerRepository.findByBookingId(b2.id()).stream()
                            .noneMatch(o -> o.getStatus() == com.nhom6.motofix.enums.OfferStatus.PENDING),
                    "Không được còn offer PENDING mồ côi sau khi booking đã CANCELLED");
        } finally {
            cancelPool.shutdownNow();
        }
    }
}
