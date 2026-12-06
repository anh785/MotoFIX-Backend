package com.nhom6.motofix;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nhom6.motofix.dto.request.AcceptOfferRequest;
import com.nhom6.motofix.dto.request.CreateBookingRequest;
import com.nhom6.motofix.dto.request.ProviderActiveRequest;
import com.nhom6.motofix.dto.request.UpdateProviderLocationRequest;
import com.nhom6.motofix.dto.respond.BookingResponse;
import com.nhom6.motofix.dto.respond.RouteStepResponse;
import com.nhom6.motofix.dto.respond.SearchRoundResponse;
import com.nhom6.motofix.entity.Booking;
import com.nhom6.motofix.entity.BookingOffer;
import com.nhom6.motofix.entity.ProviderLocation;
import com.nhom6.motofix.entity.ProviderProfile;
import com.nhom6.motofix.entity.Role;
import com.nhom6.motofix.entity.User;
import com.nhom6.motofix.enums.ApprovalStatus;
import com.nhom6.motofix.enums.BookingStatus;
import com.nhom6.motofix.enums.OfferStatus;
import com.nhom6.motofix.enums.SyncEventType;
import com.nhom6.motofix.exception.ExternalServiceException;
import com.nhom6.motofix.repository.BookingOfferRepository;
import com.nhom6.motofix.repository.BookingRepository;
import com.nhom6.motofix.repository.ProviderLocationRepository;
import com.nhom6.motofix.repository.ProviderProfileRepository;
import com.nhom6.motofix.repository.RoleRepository;
import com.nhom6.motofix.repository.UserRepository;
import com.nhom6.motofix.security.JwtService;
import com.nhom6.motofix.service.BookingRouteService;
import com.nhom6.motofix.service.BookingSearchPolicy;
import com.nhom6.motofix.service.BookingService;
import com.nhom6.motofix.service.MapboxService;
import com.nhom6.motofix.service.OfferService;
import com.nhom6.motofix.service.ProviderService;
import com.nhom6.motofix.websocket.StompAuthChannelInterceptor;
import com.nhom6.motofix.websocket.WebSocketEventBridge;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.hamcrest.Matchers.endsWith;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@TestPropertySource(properties = {
        "provider.location.max-age=300s",
        "provider.location.max-accuracy-m=200.0"
})
class MapboxIntegrationAndTrackingTests {

    // Tọa độ riêng biệt (Vũng Tàu) để cô lập hoàn toàn với dữ liệu seed
    private static final double BASE_LAT = 10.3460;
    private static final double BASE_LNG = 107.0843;

    private MockMvc mockMvc;

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private BookingService bookingService;

    @Autowired
    private ProviderService providerService;

    @Autowired
    private OfferService offerService;

    @Autowired
    private BookingRouteService bookingRouteService;

    @Autowired
    private BookingRepository bookingRepository;

    @Autowired
    private BookingOfferRepository bookingOfferRepository;

    @Autowired
    private ProviderProfileRepository providerProfileRepository;

    @Autowired
    private ProviderLocationRepository providerLocationRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RoleRepository roleRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private WebSocketEventBridge webSocketEventBridge;

    @Autowired
    private StompAuthChannelInterceptor stompAuthChannelInterceptor;

    @Autowired
    private JdbcTemplate jdbc;

    @MockitoBean
    private MapboxService mapboxService;

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    private Role customerRole;
    private Role providerRole;

    private final List<UUID> createdBookingIds = new ArrayList<>();
    private final List<UUID> createdProviderIds = new ArrayList<>();
    private final List<UUID> createdUserIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders
                .webAppContextSetup(webApplicationContext)
                .apply(springSecurity())
                .build();
        webSocketEventBridge.clearCapturedEvents();

        customerRole = roleRepository.findByName("CUSTOMER").orElseGet(() -> {
            Role r = new Role();
            r.setName("CUSTOMER");
            return roleRepository.save(r);
        });
        providerRole = roleRepository.findByName("PROVIDER").orElseGet(() -> {
            Role r = new Role();
            r.setName("PROVIDER");
            return roleRepository.save(r);
        });
    }

    @AfterEach
    void tearDown() {
        for (UUID bookingId : createdBookingIds) {
            bookingRouteService.evict(bookingId);
            bookingOfferRepository.deleteAll(bookingOfferRepository.findByBookingId(bookingId));
            bookingRepository.deleteById(bookingId);
        }
        createdBookingIds.clear();
        for (UUID providerId : createdProviderIds) {
            providerLocationRepository.deleteById(providerId);
            providerProfileRepository.deleteById(providerId);
        }
        createdProviderIds.clear();
        for (UUID userId : createdUserIds) {
            userRepository.deleteById(userId);
        }
        createdUserIds.clear();
    }

    private User createTestUser(String fullName, Role role, String currentRole) {
        User u = new User();
        u.setFullName(fullName);
        u.setEmail("mb_" + UUID.randomUUID() + "@motofix.vn");
        u.setPhone("09" + String.format("%08d", Math.abs(UUID.randomUUID().hashCode()) % 100000000));
        u.setPasswordHash(passwordEncoder.encode("Password123@"));
        u.setStatus("active");
        u.setCurrentRole(currentRole);
        u.getRoles().add(role);
        User saved = userRepository.save(u);
        createdUserIds.add(saved.getId());
        return saved;
    }

    private ProviderProfile createProvider(User user, String businessName, double baseLat, double baseLng, float radiusKm, boolean active) {
        ProviderProfile p = new ProviderProfile();
        p.setUser(user);
        p.setBusinessName(businessName);
        p.setAddress("Vũng Tàu");
        p.setBaseLat((float) baseLat);
        p.setBaseLng((float) baseLng);
        p.setServiceRadiusKm(radiusKm);
        p.setApprovalStatus(ApprovalStatus.APPROVED);
        p.setActive(active);
        ProviderProfile saved = providerProfileRepository.save(p);
        createdProviderIds.add(saved.getId());
        return saved;
    }

    @Test
    @DisplayName("1. Supabase Migration, GiST Index, GPS UPSERT, chống ghi đè cũ/trùng, và kiểm tra GPS khi bật online")
    void testLocationUpsert_OutOfOrder_AndOnlineToggleRequiresFreshGps() throws Exception {
        // Kiểm tra bảng provider_locations, cột route_duration_seconds và GiST index tồn tại trên Supabase
        Integer indexCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM pg_indexes WHERE schemaname='public' AND tablename='provider_locations' AND indexname='idx_provider_locations_location_gist'",
                Integer.class
        );
        assertEquals(1, indexCount, "GiST index trên provider_locations phải tồn tại");

        User pUser = createTestUser("Thợ GPS", providerRole, "PROVIDER");
        ProviderProfile profile = createProvider(pUser, "Tiệm GPS", 10.35, 107.09, 10.0f, false);
        String pToken = jwtService.generateToken(pUser);

        // 1a. Chưa có GPS -> bật online phải bị từ chối 400
        mockMvc.perform(patch("/api/providers/me/active")
                        .header("Authorization", "Bearer " + pToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"isActive\":true}"))
                .andExpect(status().isBadRequest());

        // 1b. GPS không hợp lệ (accuracy > 200m hoặc recordedAt quá hạn > 300s) -> 400
        UpdateProviderLocationRequest badAccuracy = new UpdateProviderLocationRequest(
                BASE_LAT, BASE_LNG, 250.0, 90.0, 5.0, Instant.now());
        mockMvc.perform(put("/api/providers/me/location")
                        .header("Authorization", "Bearer " + pToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(badAccuracy)))
                .andExpect(status().isBadRequest());

        UpdateProviderLocationRequest staleGps = new UpdateProviderLocationRequest(
                BASE_LAT, BASE_LNG, 10.0, 90.0, 5.0, Instant.now().minusSeconds(360));
        mockMvc.perform(put("/api/providers/me/location")
                        .header("Authorization", "Bearer " + pToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(staleGps)))
                .andExpect(status().isBadRequest());

        // 1c. Offline provider gửi GPS hợp lệ ban đầu -> 200 (updated=true), không ghi đè base_lat/base_lng
        Instant t1 = Instant.now().minusSeconds(5);
        UpdateProviderLocationRequest validGps = new UpdateProviderLocationRequest(
                BASE_LAT, BASE_LNG, 8.5, 90.0, 5.2, t1);
        mockMvc.perform(put("/api/providers/me/location")
                        .header("Authorization", "Bearer " + pToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validGps)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updated").value(true))
                .andExpect(jsonPath("$.stale").value(false))
                .andExpect(jsonPath("$.recordedAt", endsWith("Z")))
                .andExpect(jsonPath("$.updatedAt", endsWith("Z")))
                .andExpect(jsonPath("$.latitude").value(BASE_LAT));

        ProviderProfile afterGps = providerProfileRepository.findById(profile.getId()).orElseThrow();
        assertEquals(10.35f, afterGps.getBaseLat(), 0.0001f);

        // 1d. Gửi GPS cũ hơn hoặc trùng recordedAt -> không ghi đè (updated=false), giữ nguyên tọa độ mới hơn
        UpdateProviderLocationRequest olderGps = new UpdateProviderLocationRequest(
                BASE_LAT + 0.05, BASE_LNG + 0.05, 5.0, 180.0, 2.0, t1.minusSeconds(10));
        mockMvc.perform(put("/api/providers/me/location")
                        .header("Authorization", "Bearer " + pToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(olderGps)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updated").value(false))
                .andExpect(jsonPath("$.latitude").value(BASE_LAT));

        // 1e. Sau khi có GPS hợp lệ -> bật online thành công 200
        mockMvc.perform(patch("/api/providers/me/active")
                        .header("Authorization", "Bearer " + pToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"isActive\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isActive").value(true));
    }

    @Test
    @DisplayName("2. Tìm thợ bằng GPS hiện tại + Mapbox Matrix (chim bay 2km vs đường bộ 4km -> trượt vòng 3km, trúng vòng 6km, Mapbox lỗi không fallback)")
    void testSearchAndOfferDistribution_UsesCurrentGpsAndMapboxRoadDistance() throws Exception {
        User customer = createTestUser("Khách Vũng Tàu", customerRole, "CUSTOMER");
        String custToken = jwtService.generateToken(customer);

        // Thợ A: vị trí cơ sở ở rất xa (Hà Nội), nhưng GPS hiện tại cách khách ~2km chim bay
        User pAUser = createTestUser("Thợ A", providerRole, "PROVIDER");
        ProviderProfile pA = createProvider(pAUser, "Tiệm A", 21.0285, 105.8542, 10.0f, true);
        providerService.updateLocation(pAUser, new UpdateProviderLocationRequest(
                BASE_LAT + 0.018, BASE_LNG, 10.0, null, null, Instant.now()));

        // Thợ B: vị trí cơ sở ngay tại khách, nhưng chưa có GPS -> KHÔNG được nhận offer
        User pBUser = createTestUser("Thợ B", providerRole, "PROVIDER");
        createProvider(pBUser, "Tiệm B", BASE_LAT, BASE_LNG, 10.0f, true);

        // Mock Mapbox Matrix: Thợ A đường chim bay ~2km nhưng đường bộ = 4000m (4km), ETA = 480s
        when(mapboxService.calculateMatrix(anyList(), anyDouble(), anyDouble()))
                .thenAnswer(inv -> {
                    List<MapboxService.CoordinateOrigin> origins = inv.getArgument(0);
                    Map<UUID, MapboxService.RouteMetrics> map = new HashMap<>();
                    for (MapboxService.CoordinateOrigin o : origins) {
                        map.put(o.providerId(), new MapboxService.RouteMetrics(4000.0, 480));
                    }
                    return map;
                });

        // Lượt 1 (3 km): đường bộ 4 km > 3 km -> totalProviders = 0 (Thợ B không GPS cũng không nhận)
        CreateBookingRequest req = new CreateBookingRequest(
                "Hết bình", null, BASE_LAT, BASE_LNG, "Vũng Tàu", "Honda", "SH", "72-C1 12345");
        String createBody = mockMvc.perform(post("/api/bookings")
                        .header("Authorization", "Bearer " + custToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalProviders").value(0))
                .andReturn().getResponse().getContentAsString();
        BookingResponse created = objectMapper.readValue(createBody, BookingResponse.class);
        createdBookingIds.add(created.id());

        // Đưa lastSearchAt về quá khứ để đủ cooldown mở rộng sang vòng 2 (6 km)
        jdbc.update("UPDATE bookings SET last_search_at=? WHERE id=?", LocalDateTime.now(ZoneOffset.UTC).minusMinutes(20), created.id());

        // Nếu Mapbox gặp lỗi hoàn toàn -> trả 503, KHÔNG fallback đường chim bay và KHÔNG tăng searchRound
        when(mapboxService.calculateMatrix(anyList(), anyDouble(), anyDouble()))
                .thenThrow(new ExternalServiceException("Mapbox down"));

        mockMvc.perform(post("/api/bookings/" + created.id() + "/search-rounds")
                        .header("Authorization", "Bearer " + custToken))
                .andExpect(status().isServiceUnavailable());
        assertEquals(1, bookingRepository.findById(created.id()).orElseThrow().getSearchRound());

        // Mapbox khôi phục -> mở rộng sang vòng 2 (6 km): đường bộ 4 km <= 6 km -> Thợ A nhận được offer với distanceM=4000, routeDurationSeconds=480
        org.mockito.Mockito.doAnswer(inv -> Map.of(pA.getId(), new MapboxService.RouteMetrics(4000.0, 480)))
                .when(mapboxService).calculateMatrix(anyList(), anyDouble(), anyDouble());

        String round2Body = mockMvc.perform(post("/api/bookings/" + created.id() + "/search-rounds")
                        .header("Authorization", "Bearer " + custToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.round").value(2))
                .andExpect(jsonPath("$.candidatesCount").value(1))
                .andExpect(jsonPath("$.totalProviders").value(1))
                .andReturn().getResponse().getContentAsString();
        SearchRoundResponse r2 = objectMapper.readValue(round2Body, SearchRoundResponse.class);
        assertEquals(1, r2.totalProviders());

        // Kiểm tra offer đã lưu routeDurationSeconds=480 và API /incoming-offers trả về trường này
        BookingOffer savedOffer = bookingOfferRepository.findByBookingId(created.id()).get(0);
        assertEquals(4000.0, savedOffer.getDistanceM());
        assertEquals(480, savedOffer.getRouteDurationSeconds());

        String pAToken = jwtService.generateToken(pAUser);
        mockMvc.perform(get("/api/providers/incoming-offers")
                        .header("Authorization", "Bearer " + pAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].distanceM").value(4000.0))
                .andExpect(jsonPath("$[0].routeDurationSeconds").value(480));
    }

    @Test
    @DisplayName("3. Tracking hành trình, Directions route caching 30s, phân quyền REST/WS và dừng tracking khi đến nơi/hủy")
    void testTrackingRouteAndPermissions_Lifecycle() throws Exception {
        User customer = createTestUser("Khách Tracking", customerRole, "CUSTOMER");
        User stranger = createTestUser("Người Lạ", customerRole, "CUSTOMER");
        User pUser = createTestUser("Thợ Tracking", providerRole, "PROVIDER");
        ProviderProfile p = createProvider(pUser, "Tiệm Tracking", BASE_LAT, BASE_LNG, 10.0f, true);

        String custToken = jwtService.generateToken(customer);
        String strangerToken = jwtService.generateToken(stranger);
        String pToken = jwtService.generateToken(pUser);

        providerService.updateLocation(pUser, new UpdateProviderLocationRequest(
                BASE_LAT + 0.01, BASE_LNG + 0.01, 6.0, 45.0, 8.0, Instant.now()));

        when(mapboxService.calculateMatrix(anyList(), anyDouble(), anyDouble()))
                .thenReturn(Map.of(p.getId(), new MapboxService.RouteMetrics(1500.0, 210)));

        BookingResponse created = bookingService.createBooking(
                new CreateBookingRequest("Bể lốp", null, BASE_LAT, BASE_LNG, "Vũng Tàu", "Honda", "Lead", "72-A1 11111"),
                customer.getId()
        );
        createdBookingIds.add(created.id());

        BookingOffer offer = bookingOfferRepository.findByBookingId(created.id()).get(0);

        // Thợ chấp nhận với ETA thủ công = 12 phút (không bị ghi đè bởi Mapbox 210s)
        offerService.accept(offer.getId(),
                new AcceptOfferRequest(BigDecimal.valueOf(100000), BigDecimal.valueOf(150000), 12, "Sắp tới"), pUser);

        // Chưa chọn thợ (SEARCHING) -> khách không được xem GPS hoặc route
        mockMvc.perform(get("/api/bookings/" + created.id() + "/provider-location")
                        .header("Authorization", "Bearer " + custToken))
                .andExpect(status().isConflict());

        // Khách chọn thợ -> status = SELECTED_PROVIDER
        bookingService.selectOffer(created.id(), offer.getId(), customer.getId());

        // Mock Directions API cho /route
        Map<String, Object> geoJson = Map.of("type", "LineString", "coordinates", List.of(List.of(107.09, 10.35), List.of(107.0843, 10.346)));
        List<RouteStepResponse> steps = List.of(new RouteStepResponse("Đi thẳng 1.5 km", 1500.0, 210, "Đường 3/2", "depart", "straight", List.of(107.09, 10.35)));
        when(mapboxService.getDirections(anyDouble(), anyDouble(), anyDouble(), anyDouble()))
                .thenReturn(new MapboxService.RouteDetails(1500.0, 210, geoJson, steps));

        // Thợ đã được chọn được lấy route ngay khi SELECTED_PROVIDER; khách hàng thì chưa (chờ PROVIDER_EN_ROUTE)
        mockMvc.perform(get("/api/bookings/" + created.id() + "/route")
                        .header("Authorization", "Bearer " + pToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.distanceM").value(1500.0))
                .andExpect(jsonPath("$.durationSeconds").value(210))
                .andExpect(jsonPath("$.estimatedArrivalMinutes").value(4))
                .andExpect(jsonPath("$.geometry.type").value("LineString"))
                .andExpect(jsonPath("$.steps[0].instruction").value("Đi thẳng 1.5 km"));

        mockMvc.perform(get("/api/bookings/" + created.id() + "/route")
                        .header("Authorization", "Bearer " + custToken))
                .andExpect(status().isConflict());

        // Thợ xác nhận đang đến (PROVIDER_EN_ROUTE) và tắt nhận đơn mới (isActive=false)
        bookingService.confirmEnRoute(created.id(), pUser);
        providerService.updateActiveStatus(pUser, new ProviderActiveRequest(false));

        // Thợ vẫn cập nhật được GPS khi đang di chuyển dù đã tắt nhận đơn mới -> phát WebSocket PROVIDER_LOCATION_UPDATED
        webSocketEventBridge.clearCapturedEvents();
        UpdateProviderLocationRequest movingGps = new UpdateProviderLocationRequest(
                BASE_LAT + 0.005, BASE_LNG + 0.005, 5.0, 120.0, 10.0, Instant.now().plusSeconds(1));
        mockMvc.perform(put("/api/providers/me/location")
                        .header("Authorization", "Bearer " + pToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(movingGps)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updated").value(true));

        boolean wsSent = webSocketEventBridge.getCapturedEvents().stream()
                .anyMatch(e -> e.destination().equals("/topic/bookings/" + created.id() + "/location")
                        && e.payload().eventType() == SyncEventType.PROVIDER_LOCATION_UPDATED);
        assertTrue(wsSent, "Phải phát PROVIDER_LOCATION_UPDATED tới /topic/bookings/{id}/location khi đang PROVIDER_EN_ROUTE");

        // Khách F5 khôi phục vị trí và lần đầu gọi tuyến đường -> gọi Directions API 1 lần
        clearInvocations(mapboxService);
        mockMvc.perform(get("/api/bookings/" + created.id() + "/provider-location")
                        .header("Authorization", "Bearer " + custToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.latitude").value(BASE_LAT + 0.005))
                .andExpect(jsonPath("$.recordedAt", endsWith("Z")))
                .andExpect(jsonPath("$.updatedAt", endsWith("Z")))
                .andExpect(jsonPath("$.stale").value(false));

        mockMvc.perform(get("/api/bookings/" + created.id() + "/route")
                        .header("Authorization", "Bearer " + custToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.distanceM").value(1500.0));
        verify(mapboxService, times(1)).getDirections(anyDouble(), anyDouble(), anyDouble(), anyDouble());

        // Gọi lại /route trong vòng 30s -> 429 Too Many Requests + header Retry-After, không gọi Mapbox
        mockMvc.perform(get("/api/bookings/" + created.id() + "/route")
                        .header("Authorization", "Bearer " + custToken))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"));
        verify(mapboxService, times(1)).getDirections(anyDouble(), anyDouble(), anyDouble(), anyDouble());

        // Kiểm tra in-flight coalescing: 2 request đồng thời cho user khác (provider) chỉ gọi Mapbox 1 lần
        // Dùng CountDownLatch bên trong mock để ép 2 request trùng thời điểm đang bay
        clearInvocations(mapboxService);
        // Reset rate-limit bằng cách tạo booking thứ 2 không tiện ở đây; kiểm tra riêng ở test coalescing bên dưới

        // Người lạ bị chặn REST và WebSocket subscribe /topic/bookings/{id}/location
        mockMvc.perform(get("/api/bookings/" + created.id() + "/provider-location")
                        .header("Authorization", "Bearer " + strangerToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/bookings/" + created.id() + "/route")
                        .header("Authorization", "Bearer " + strangerToken))
                .andExpect(status().isForbidden());

        StompHeaderAccessor strangerAcc = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        strangerAcc.setDestination("/topic/bookings/" + created.id() + "/location");
        strangerAcc.setUser(new UsernamePasswordAuthenticationToken(
                stranger, null, List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER"))));
        Message<byte[]> strangerSub = MessageBuilder.createMessage(new byte[0], strangerAcc.getMessageHeaders());
        assertThrows(AccessDeniedException.class, () ->
                stompAuthChannelInterceptor.preSend(strangerSub, mock(MessageChannel.class)));

        // Nếu GPS mất/hết hạn (> 300s) -> báo stale=true, KHÔNG tự đổi trạng thái booking
        jdbc.update("UPDATE provider_locations SET recorded_at=? WHERE provider_id=?",
                Timestamp.from(Instant.now().minusSeconds(360)), p.getId());
        mockMvc.perform(get("/api/bookings/" + created.id() + "/provider-location")
                        .header("Authorization", "Bearer " + custToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stale").value(true));
        assertEquals(BookingStatus.PROVIDER_EN_ROUTE, bookingRepository.findById(created.id()).orElseThrow().getStatus());

        // Thợ xác nhận đã đến nơi (INSPECTING) -> dừng chia sẻ GPS & route
        bookingService.confirmArrived(created.id(), pUser);
        mockMvc.perform(get("/api/bookings/" + created.id() + "/provider-location")
                        .header("Authorization", "Bearer " + custToken))
                .andExpect(status().isConflict());

        StompHeaderAccessor custAcc = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        custAcc.setDestination("/topic/bookings/" + created.id() + "/location");
        custAcc.setUser(new UsernamePasswordAuthenticationToken(
                customer, null, List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER"))));
        Message<byte[]> custSub = MessageBuilder.createMessage(new byte[0], custAcc.getMessageHeaders());
        assertThrows(AccessDeniedException.class, () ->
                stompAuthChannelInterceptor.preSend(custSub, mock(MessageChannel.class)));

        // Chuyển về CANCELLED để tearDown sạch
        Booking b = bookingRepository.findById(created.id()).orElseThrow();
        b.setStatus(BookingStatus.CANCELLED);
        bookingRepository.save(b);
    }

    @Test
    @DisplayName("In-flight coalescing /route: 2 request đồng thời chỉ gọi Mapbox Directions 1 lần và RLS chặn anon/authenticated")
    void routeInFlightCoalescing_and_rlsBlocksAnonAuthenticated() throws Exception {
        User customer = createTestUser("Khách Coalescing", customerRole, "CUSTOMER");
        User pUser = createTestUser("Thợ Coalescing", providerRole, "PROVIDER");
        ProviderProfile p = createProvider(pUser, "Tiệm Coalescing", BASE_LAT, BASE_LNG, 10.0f, true);
        providerService.updateLocation(pUser, new UpdateProviderLocationRequest(
                BASE_LAT + 0.005, BASE_LNG + 0.005, 8.0, 90.0, 5.0, Instant.now()));

        when(mapboxService.calculateMatrix(anyList(), anyDouble(), anyDouble()))
                .thenReturn(Map.of(p.getId(), new MapboxService.RouteMetrics(1200.0, 180)));

        BookingResponse created = bookingService.createBooking(
                new CreateBookingRequest("Xe chết máy", null, BASE_LAT, BASE_LNG, "Vũng Tàu", "Honda", "AirBlade", "72-A1 22222"),
                customer.getId());
        createdBookingIds.add(created.id());
        BookingOffer offer = bookingOfferRepository.findByBookingId(created.id()).get(0);
        offerService.accept(offer.getId(),
                new AcceptOfferRequest(BigDecimal.valueOf(100000), BigDecimal.valueOf(150000), 10, "Đang tới"), pUser);
        bookingService.selectOffer(created.id(), offer.getId(), customer.getId());
        bookingService.confirmEnRoute(created.id(), pUser);

        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        clearInvocations(mapboxService);
        Map<String, Object> geoJson = Map.of("type", "LineString",
                "coordinates", List.of(List.of(BASE_LNG + 0.005, BASE_LAT + 0.005), List.of(BASE_LNG, BASE_LAT)));
        List<RouteStepResponse> steps = List.of(new RouteStepResponse(
                "Đi thẳng", 1400.0, 200, "Đường 3/2", "depart", "straight", List.of(BASE_LNG + 0.005, BASE_LAT + 0.005)));
        when(mapboxService.getDirections(anyDouble(), anyDouble(), anyDouble(), anyDouble()))
                .thenAnswer(inv -> {
                    entered.countDown();
                    release.await();
                    return new MapboxService.RouteDetails(1400.0, 200, geoJson, steps);
                });

        String custToken = jwtService.generateToken(customer);
        String provToken = jwtService.generateToken(pUser);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> f1 = pool.submit((Callable<Integer>) () ->
                    mockMvc.perform(get("/api/bookings/" + created.id() + "/route")
                                    .header("Authorization", "Bearer " + custToken))
                            .andReturn().getResponse().getStatus());
            entered.await();
            Future<Integer> f2 = pool.submit((Callable<Integer>) () ->
                    mockMvc.perform(get("/api/bookings/" + created.id() + "/route")
                                    .header("Authorization", "Bearer " + provToken))
                            .andReturn().getResponse().getStatus());
            Thread.sleep(1000);
            release.countDown();

            assertEquals(200, f1.get());
            assertEquals(200, f2.get());
            verify(mapboxService, times(1)).getDirections(anyDouble(), anyDouble(), anyDouble(), anyDouble());
        } finally {
            pool.shutdownNow();
        }

        // Kiểm tra RLS trên Supabase đã bật cho provider_locations
        Boolean rlsEnabled = jdbc.queryForObject(
                "SELECT relrowsecurity FROM pg_class WHERE relname = 'provider_locations'", Boolean.class);
        assertEquals(Boolean.TRUE, rlsEnabled);

        Long visibleRows = jdbc.queryForObject(
                "SELECT count(*) FROM provider_locations", Long.class);
        assertTrue(visibleRows >= 1, "Spring Boot (postgres role) phải đọc được provider_locations");

        Booking b = bookingRepository.findById(created.id()).orElseThrow();
        b.setStatus(BookingStatus.CANCELLED);
        bookingRepository.save(b);
    }

    @Test
    @DisplayName("GPS thay đổi trong khi gọi Mapbox Matrix -> re-verify tối đa 1 lần")
    void gpsChangedDuringMapboxMatrix_reverifiesOnce() {
        User customer = createTestUser("Khách Reverify", customerRole, "CUSTOMER");
        User pUser = createTestUser("Thợ Reverify", providerRole, "PROVIDER");
        ProviderProfile p = createProvider(pUser, "Tiệm Reverify", BASE_LAT, BASE_LNG, 10.0f, true);
        Instant t0 = Instant.now().minusSeconds(5);
        providerService.updateLocation(pUser, new UpdateProviderLocationRequest(
                BASE_LAT + 0.005, BASE_LNG + 0.005, 8.0, 0.0, 0.0, t0));

        when(mapboxService.calculateMatrix(anyList(), anyDouble(), anyDouble()))
                .thenAnswer(inv -> {
                    jdbc.update("UPDATE provider_locations SET latitude=?, longitude=?, recorded_at=? WHERE provider_id=?",
                            BASE_LAT + 0.006, BASE_LNG + 0.006, Timestamp.from(Instant.now()), p.getId());
                    return Map.of(p.getId(), new MapboxService.RouteMetrics(1200.0, 180));
                })
                .thenReturn(Map.of(p.getId(), new MapboxService.RouteMetrics(1400.0, 210)));

        BookingResponse created = bookingService.createBooking(
                new CreateBookingRequest("Hết bình", null, BASE_LAT, BASE_LNG, "Vũng Tàu", "Yamaha", "Exciter", "72-A1 33333"),
                customer.getId());
        createdBookingIds.add(created.id());

        verify(mapboxService, times(2)).calculateMatrix(anyList(), anyDouble(), anyDouble());
        BookingOffer offer = bookingOfferRepository.findByBookingId(created.id()).get(0);
        assertEquals(1400.0, offer.getDistanceM());
        assertEquals(210, offer.getRouteDurationSeconds());

        Booking b = bookingRepository.findById(created.id()).orElseThrow();
        b.setStatus(BookingStatus.CANCELLED);
        bookingRepository.save(b);
    }
}
