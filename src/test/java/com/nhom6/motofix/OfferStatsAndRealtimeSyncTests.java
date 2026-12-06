package com.nhom6.motofix;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nhom6.motofix.dto.request.AcceptOfferRequest;
import com.nhom6.motofix.dto.request.CreateBookingRequest;
import com.nhom6.motofix.dto.request.ProviderActiveRequest;
import com.nhom6.motofix.dto.request.SearchRoundRequest;
import com.nhom6.motofix.dto.respond.BookingOfferSummaryResponse;
import com.nhom6.motofix.dto.respond.BookingResponse;
import com.nhom6.motofix.dto.respond.OfferExpiredData;
import com.nhom6.motofix.dto.respond.SearchRoundResponse;
import com.nhom6.motofix.dto.respond.SyncEventPayload;
import com.nhom6.motofix.entity.Booking;
import com.nhom6.motofix.entity.BookingOffer;
import com.nhom6.motofix.entity.ProviderProfile;
import com.nhom6.motofix.entity.Role;
import com.nhom6.motofix.entity.User;
import com.nhom6.motofix.enums.ApprovalStatus;
import com.nhom6.motofix.enums.BookingStatus;
import com.nhom6.motofix.enums.OfferStatus;
import com.nhom6.motofix.enums.SyncEventType;
import com.nhom6.motofix.repository.BookingOfferRepository;
import com.nhom6.motofix.repository.BookingRepository;
import com.nhom6.motofix.repository.ProviderProfileRepository;
import com.nhom6.motofix.repository.RoleRepository;
import com.nhom6.motofix.repository.UserRepository;
import com.nhom6.motofix.security.JwtService;
import com.nhom6.motofix.service.BookingService;
import com.nhom6.motofix.service.MapboxService;
import com.nhom6.motofix.service.OfferService;
import com.nhom6.motofix.service.ProviderService;
import com.nhom6.motofix.websocket.BookingSyncApplicationEvent;
import com.nhom6.motofix.websocket.StompAuthChannelInterceptor;
import com.nhom6.motofix.websocket.WebSocketEventBridge;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class OfferStatsAndRealtimeSyncTests {

    private MockMvc mockMvc;

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private BookingService bookingService;

    @Autowired
    private OfferService offerService;

    @Autowired
    private ProviderService providerService;

    @Autowired
    private BookingRepository bookingRepository;

    @Autowired
    private BookingOfferRepository bookingOfferRepository;

    @Autowired
    private ProviderProfileRepository providerProfileRepository;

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

        when(mapboxService.calculateMatrix(anyList(), anyDouble(), anyDouble())).thenAnswer(inv -> {
            List<MapboxService.CoordinateOrigin> origins = inv.getArgument(0);
            double destLat = inv.getArgument(1);
            double destLng = inv.getArgument(2);
            Map<UUID, MapboxService.RouteMetrics> result = new LinkedHashMap<>();
            for (MapboxService.CoordinateOrigin o : origins) {
                double dLatM = (o.latitude() - destLat) * 110600.0;
                double dLngM = (o.longitude() - destLng) * 111320.0 * Math.cos(Math.toRadians(destLat));
                double distM = Math.max(100.0, Math.hypot(dLatM, dLngM));
                result.put(o.providerId(), new MapboxService.RouteMetrics(distM, Math.max(60, (int) (distM / 8.0))));
            }
            return result;
        });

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
            bookingOfferRepository.deleteAll(bookingOfferRepository.findByBookingId(bookingId));
            bookingRepository.deleteById(bookingId);
        }
        createdBookingIds.clear();
        for (UUID providerId : createdProviderIds) {
            jdbc.update("DELETE FROM provider_locations WHERE provider_id = ?", providerId);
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
        u.setEmail("test_" + UUID.randomUUID() + "@motofix.vn");
        u.setPhone("09" + String.format("%08d", Math.abs(UUID.randomUUID().hashCode()) % 100000000));
        u.setPasswordHash(passwordEncoder.encode("Password123@"));
        u.setStatus("active");
        u.setCurrentRole(currentRole);
        u.getRoles().add(role);
        User saved = userRepository.save(u);
        createdUserIds.add(saved.getId());
        return saved;
    }

    private ProviderProfile createProvider(User user, String businessName, double lat, double lng, float radiusKm) {
        ProviderProfile p = new ProviderProfile();
        p.setUser(user);
        p.setBusinessName(businessName);
        p.setAddress("TP.HCM");
        p.setBaseLat((float) lat);
        p.setBaseLng((float) lng);
        p.setServiceRadiusKm(radiusKm);
        p.setApprovalStatus(ApprovalStatus.APPROVED);
        p.setActive(true);
        ProviderProfile saved = providerProfileRepository.save(p);
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update(
                "INSERT INTO provider_locations(provider_id, latitude, longitude, accuracy_m, heading, speed_mps, recorded_at, updated_at) VALUES (?,?,?,?,?,?,?,?)",
                saved.getId(), (double) saved.getBaseLat(), (double) saved.getBaseLng(), 10.0, 0.0, 0.0, now, now
        );
        createdProviderIds.add(saved.getId());
        return saved;
    }

    @Test
    @DisplayName("1. Tạo booking trả về totalProviders và mở rộng bán kính không đếm trùng providerId + phát SEARCH_ROUND_UPDATED")
    void testCreateBookingAndExpandSearchRound_TotalProvidersDistinctAndWsEvent() throws Exception {
        // Dùng tọa độ tách biệt (Đà Lạt 11.94, 108.44) để không bị nhiễu bởi dữ liệu seed TP.HCM
        User customer = createTestUser("Khách Đà Lạt", customerRole, "CUSTOMER");
        String customerToken = jwtService.generateToken(customer);

        User p1User = createTestUser("Thợ Gần 1", providerRole, "PROVIDER");
        ProviderProfile p1 = createProvider(p1User, "Tiệm Gần 1", 11.9404, 108.4583, 15.0f);

        User p2User = createTestUser("Thợ Xa 2 (~5km)", providerRole, "PROVIDER");
        ProviderProfile p2 = createProvider(p2User, "Tiệm Xa 2", 11.9850, 108.4583, 15.0f);

        CreateBookingRequest req = new CreateBookingRequest(
                "Bể bánh xe",
                null,
                11.9404,
                108.4583,
                "Đà Lạt",
                "Honda",
                "Vision",
                "49-B1 11111"
        );

        String createBody = mockMvc.perform(post("/api/bookings")
                        .header("Authorization", "Bearer " + customerToken)
                        .contentType("application/json")
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.searchRound").value(1))
                .andExpect(jsonPath("$.totalProviders").value(1))
                .andReturn().getResponse().getContentAsString();

        BookingResponse created = objectMapper.readValue(createBody, BookingResponse.class);
        createdBookingIds.add(created.id());
        assertEquals(1, created.totalProviders());

        // Làm offer vòng 1 của p1 hết hạn (không DECLINED) để mô phỏng p1 cũng nằm trong vùng quét vòng 2
        List<BookingOffer> round1Offers = bookingOfferRepository.findByBookingId(created.id());
        assertEquals(1, round1Offers.size());
        BookingOffer o1 = round1Offers.get(0);
        o1.setStatus(OfferStatus.EXPIRED);
        o1.setExpiresAt(Instant.now().minus(Duration.ofMinutes(1)));
        bookingOfferRepository.save(o1);

        Booking waiting = bookingRepository.findById(created.id()).orElseThrow();
        waiting.setLastSearchAt(Instant.now().minus(Duration.ofMinutes(16)));
        bookingRepository.save(waiting);

        webSocketEventBridge.clearCapturedEvents();

        // Mở rộng sang vòng 2 (6 km): tìm thấy p1 (offer EXPIRED ở vòng 1) và p2 (mới)
        // Nhưng totalProviders phải đếm DISTINCT providerId = 2 (không đếm trùng p1 = 3)!
        mockMvc.perform(post("/api/bookings/" + created.id() + "/search-rounds")
                        .header("Authorization", "Bearer " + customerToken)
                        .contentType("application/json")
                        .content(objectMapper.writeValueAsString(new SearchRoundRequest(1))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.round").value(2))
                .andExpect(jsonPath("$.radiusKm").value(6.0))
                .andExpect(jsonPath("$.candidatesCount").value(2))
                .andExpect(jsonPath("$.totalProviders").value(2));

        // Kiểm tra WebSocket event SEARCH_ROUND_UPDATED đã được phát sau commit
        List<BookingSyncApplicationEvent> events = webSocketEventBridge.getCapturedEvents();
        BookingSyncApplicationEvent roundEvent = events.stream()
                .filter(e -> e.payload().eventType() == SyncEventType.SEARCH_ROUND_UPDATED)
                .findFirst()
                .orElse(null);

        assertNotNull(roundEvent, "Phải phát WebSocket event SEARCH_ROUND_UPDATED sau khi commit");
        assertEquals("/topic/bookings/" + created.id(), roundEvent.destination());
        assertNotNull(roundEvent.payload().eventId());
        assertNotNull(roundEvent.payload().timestamp());
        assertEquals(created.id(), roundEvent.payload().bookingId());
        assertInstanceOf(SearchRoundResponse.class, roundEvent.payload().data());
        SearchRoundResponse eventData = (SearchRoundResponse) roundEvent.payload().data();
        assertEquals(2, eventData.round());
        assertEquals(2, eventData.totalProviders());

        // Kiểm tra REST API lấy chi tiết và active đều trả về totalProviders = 2
        mockMvc.perform(get("/api/bookings/" + created.id())
                        .header("Authorization", "Bearer " + customerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalProviders").value(2))
                .andExpect(jsonPath("$.searchRound").value(2));

        mockMvc.perform(get("/api/bookings/active")
                        .header("Authorization", "Bearer " + customerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalProviders").value(2))
                .andExpect(jsonPath("$.searchRound").value(2));
    }

    @Test
    @DisplayName("2. Thợ đồng ý đồng thời: phát OFFER_ACCEPTED đủ thông tin thợ/offer, không quét lại vị trí và không đếm/lấy lại danh sách")
    void testConcurrentProviderAccept_EmitsFullSummaryWithoutRescanOrListQuery() throws Exception {
        User customer = createTestUser("Khách Đồng Thời", customerRole, "CUSTOMER");
        User p1User = createTestUser("Thợ A", providerRole, "PROVIDER");
        User p2User = createTestUser("Thợ B", providerRole, "PROVIDER");
        ProviderProfile p1 = createProvider(p1User, "Tiệm Thợ A", 10.77, 106.70, 5.0f);
        ProviderProfile p2 = createProvider(p2User, "Tiệm Thợ B", 10.78, 106.71, 5.0f);

        Booking booking = new Booking();
        booking.setCustomer(customer);
        booking.setStatus(BookingStatus.SEARCHING);
        booking.setSearchRound(1);
        booking.setAddress("Quận 1");
        booking.setLatitude(10.77);
        booking.setLongitude(106.70);
        booking.setVehicleBrand("Yamaha");
        booking.setVehicleModel("Sirius");
        booking.setProblemDescription("Đứt dây ga");
        booking = bookingRepository.save(booking);
        createdBookingIds.add(booking.getId());

        BookingOffer o1 = new BookingOffer();
        o1.setBooking(booking);
        o1.setProvider(p1);
        o1.setStatus(OfferStatus.PENDING);
        o1.setDistanceM(500.0);
        o1.setExpiresAt(Instant.now().plus(Duration.ofMinutes(10)));
        o1 = bookingOfferRepository.save(o1);

        BookingOffer o2 = new BookingOffer();
        o2.setBooking(booking);
        o2.setProvider(p2);
        o2.setStatus(OfferStatus.PENDING);
        o2.setDistanceM(800.0);
        o2.setExpiresAt(Instant.now().plus(Duration.ofMinutes(10)));
        o2 = bookingOfferRepository.save(o2);

        webSocketEventBridge.clearCapturedEvents();

        final UUID offer1Id = o1.getId();
        final UUID offer2Id = o2.getId();

        ExecutorService pool = Executors.newFixedThreadPool(2);
        Callable<Void> task1 = () -> {
            offerService.accept(offer1Id, new AcceptOfferRequest(
                    BigDecimal.valueOf(120000), BigDecimal.valueOf(180000), 10, "Có mặt sau 10 phút"), p1User);
            return null;
        };
        Callable<Void> task2 = () -> {
            offerService.accept(offer2Id, new AcceptOfferRequest(
                    BigDecimal.valueOf(150000), BigDecimal.valueOf(220000), 15, "Có mặt sau 15 phút"), p2User);
            return null;
        };

        List<Future<Void>> futures = pool.invokeAll(List.of(task1, task2));
        for (Future<Void> f : futures) {
            f.get();
        }
        pool.shutdown();

        // Phải có 2 sự kiện OFFER_ACCEPTED trên topic của booking với đầy đủ thông tin BookingOfferSummaryResponse
        final UUID bookingId = booking.getId();
        List<BookingSyncApplicationEvent> acceptedEvents = webSocketEventBridge.getCapturedEvents().stream()
                .filter(e -> e.destination().equals("/topic/bookings/" + bookingId)
                        && e.payload().eventType() == SyncEventType.OFFER_ACCEPTED)
                .toList();
        assertEquals(2, acceptedEvents.size());

        for (BookingSyncApplicationEvent ev : acceptedEvents) {
            assertEquals("/topic/bookings/" + booking.getId(), ev.destination());
            assertNotNull(ev.payload().eventId());
            assertInstanceOf(BookingOfferSummaryResponse.class, ev.payload().data());
            BookingOfferSummaryResponse summary = (BookingOfferSummaryResponse) ev.payload().data();
            assertEquals(OfferStatus.ACCEPTED, summary.status());
            assertEquals(booking.getId(), summary.bookingId());
            assertNotNull(summary.providerId());
            assertNotNull(summary.businessName());
            assertNotNull(summary.fullName());
            assertNotNull(summary.phone());
            assertNotNull(summary.estimatedMin());
            assertNotNull(summary.estimatedMax());
            assertNotNull(summary.estimatedArrivalMinutes());
        }

        // Đối chiếu cấu trúc với REST API GET /api/bookings/{id}/offers (F5 / Reconnect)
        String customerToken = jwtService.generateToken(customer);
        mockMvc.perform(get("/api/bookings/" + booking.getId() + "/offers")
                        .header("Authorization", "Bearer " + customerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].providerId").isNotEmpty())
                .andExpect(jsonPath("$[0].businessName").isNotEmpty());
    }

    @Test
    @DisplayName("3. Offer ACCEPTED bị vô hiệu hóa khi thợ được chọn ở booking khác hoặc tắt online -> phát OFFER_EXPIRED kèm providerId")
    void testAcceptedOfferInvalidated_SelectedElsewhereOrOffline_EmitsOfferExpired() throws Exception {
        User customer1 = createTestUser("Khách 1", customerRole, "CUSTOMER");
        User customer2 = createTestUser("Khách 2", customerRole, "CUSTOMER");
        User p1User = createTestUser("Thợ Đa Nhiệm", providerRole, "PROVIDER");
        User p2User = createTestUser("Thợ Dự Phòng", providerRole, "PROVIDER");
        ProviderProfile p1 = createProvider(p1User, "Tiệm Đa Nhiệm", 10.77, 106.70, 5.0f);
        ProviderProfile p2 = createProvider(p2User, "Tiệm Dự Phòng", 10.77, 106.70, 5.0f);

        Booking booking1 = new Booking();
        booking1.setCustomer(customer1);
        booking1.setStatus(BookingStatus.SEARCHING);
        booking1.setSearchRound(1);
        booking1.setAddress("10 Lê Lợi");
        booking1.setLatitude(10.77);
        booking1.setLongitude(106.70);
        booking1.setProblemDescription("Chết máy");
        booking1 = bookingRepository.save(booking1);
        createdBookingIds.add(booking1.getId());

        Booking booking2 = new Booking();
        booking2.setCustomer(customer2);
        booking2.setStatus(BookingStatus.SEARCHING);
        booking2.setSearchRound(1);
        booking2.setAddress("20 Nguyễn Huệ");
        booking2.setLatitude(10.77);
        booking2.setLongitude(106.70);
        booking2.setProblemDescription("Xịt lốp");
        booking2 = bookingRepository.save(booking2);
        createdBookingIds.add(booking2.getId());

        BookingOffer b1OfferP1 = new BookingOffer();
        b1OfferP1.setBooking(booking1);
        b1OfferP1.setProvider(p1);
        b1OfferP1.setStatus(OfferStatus.ACCEPTED);
        b1OfferP1.setEstimatedMin(BigDecimal.valueOf(100000));
        b1OfferP1.setEstimatedMax(BigDecimal.valueOf(150000));
        b1OfferP1.setEstimatedArrivalMinutes(10);
        b1OfferP1.setExpiresAt(Instant.now().plus(Duration.ofMinutes(10)));
        b1OfferP1 = bookingOfferRepository.save(b1OfferP1);

        BookingOffer b2OfferP1 = new BookingOffer();
        b2OfferP1.setBooking(booking2);
        b2OfferP1.setProvider(p1);
        b2OfferP1.setStatus(OfferStatus.ACCEPTED);
        b2OfferP1.setEstimatedMin(BigDecimal.valueOf(120000));
        b2OfferP1.setEstimatedMax(BigDecimal.valueOf(180000));
        b2OfferP1.setEstimatedArrivalMinutes(12);
        b2OfferP1.setExpiresAt(Instant.now().plus(Duration.ofMinutes(10)));
        b2OfferP1 = bookingOfferRepository.save(b2OfferP1);

        BookingOffer b2OfferP2 = new BookingOffer();
        b2OfferP2.setBooking(booking2);
        b2OfferP2.setProvider(p2);
        b2OfferP2.setStatus(OfferStatus.ACCEPTED);
        b2OfferP2.setEstimatedMin(BigDecimal.valueOf(130000));
        b2OfferP2.setEstimatedMax(BigDecimal.valueOf(190000));
        b2OfferP2.setEstimatedArrivalMinutes(15);
        b2OfferP2.setExpiresAt(Instant.now().plus(Duration.ofMinutes(10)));
        b2OfferP2 = bookingOfferRepository.save(b2OfferP2);

        // 3a. Khách 1 chọn Thợ p1 -> b2OfferP1 trên booking 2 phải bị expire và phát OFFER_EXPIRED tới /topic/bookings/{booking2}
        webSocketEventBridge.clearCapturedEvents();
        bookingService.selectOffer(booking1.getId(), b1OfferP1.getId(), customer1.getId());

        final UUID b2Id = booking2.getId();
        final UUID b2OfferP1Id = b2OfferP1.getId();
        BookingSyncApplicationEvent b2ExpiredEvent = webSocketEventBridge.getCapturedEvents().stream()
                .filter(e -> e.destination().equals("/topic/bookings/" + b2Id)
                        && e.payload().eventType() == SyncEventType.OFFER_EXPIRED)
                .findFirst()
                .orElse(null);

        assertNotNull(b2ExpiredEvent, "Booking 2 phải nhận OFFER_EXPIRED khi p1 được chọn ở Booking 1");
        assertEquals(b2OfferP1Id, b2ExpiredEvent.payload().offerId());
        assertInstanceOf(OfferExpiredData.class, b2ExpiredEvent.payload().data());
        OfferExpiredData expiredData1 = (OfferExpiredData) b2ExpiredEvent.payload().data();
        assertEquals(p1.getId(), expiredData1.providerId());
        assertEquals(b2OfferP1Id, expiredData1.offerId());

        // Kiểm tra lại snapshot API của Booking 2 chỉ còn p2
        String customer2Token = jwtService.generateToken(customer2);
        mockMvc.perform(get("/api/bookings/" + b2Id + "/offers")
                        .header("Authorization", "Bearer " + customer2Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].providerId").value(p2.getId().toString()));

        // 3b. Thợ p2 tắt online -> b2OfferP2 trên booking 2 phải phát OFFER_EXPIRED kèm providerId = p2
        webSocketEventBridge.clearCapturedEvents();
        providerService.updateActiveStatus(p2User, new ProviderActiveRequest(false));

        final UUID b2OfferP2Id = b2OfferP2.getId();
        BookingSyncApplicationEvent b2OfflineEvent = webSocketEventBridge.getCapturedEvents().stream()
                .filter(e -> e.destination().equals("/topic/bookings/" + b2Id)
                        && e.payload().eventType() == SyncEventType.OFFER_EXPIRED)
                .findFirst()
                .orElse(null);

        assertNotNull(b2OfflineEvent, "Booking 2 phải nhận OFFER_EXPIRED khi p2 tắt online");
        assertEquals(b2OfferP2Id, b2OfflineEvent.payload().offerId());
        OfferExpiredData expiredData2 = (OfferExpiredData) b2OfflineEvent.payload().data();
        assertEquals(p2.getId(), expiredData2.providerId());

        // Đồng bộ lại sau F5: danh sách accepted offers của Booking 2 rỗng
        mockMvc.perform(get("/api/bookings/" + b2Id + "/offers")
                        .header("Authorization", "Bearer " + customer2Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    @DisplayName("4. Phân quyền: Người dùng không liên quan bị từ chối xem chi tiết/offers và bị chặn subscribe WebSocket")
    void testAuthorization_UnrelatedUserBlockedFromRestAndWebSocket() throws Exception {
        User owner = createTestUser("Chủ Đơn", customerRole, "CUSTOMER");
        User stranger = createTestUser("Người Lạ", customerRole, "CUSTOMER");

        Booking booking = new Booking();
        booking.setCustomer(owner);
        booking.setStatus(BookingStatus.SEARCHING);
        booking.setSearchRound(1);
        booking.setAddress("Quận 3");
        booking.setLatitude(10.78);
        booking.setLongitude(106.69);
        booking.setProblemDescription("Thủng lốp");
        booking = bookingRepository.save(booking);
        createdBookingIds.add(booking.getId());

        String strangerToken = jwtService.generateToken(stranger);

        // REST API phải trả về 403 / 401
        mockMvc.perform(get("/api/bookings/" + booking.getId())
                        .header("Authorization", "Bearer " + strangerToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/bookings/" + booking.getId() + "/offers")
                        .header("Authorization", "Bearer " + strangerToken))
                .andExpect(status().isUnauthorized());

        // STOMP SUBSCRIBE tới /topic/bookings/{id} phải bị từ chối bằng AccessDeniedException
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        accessor.setDestination("/topic/bookings/" + booking.getId());
        accessor.setUser(new UsernamePasswordAuthenticationToken(
                stranger,
                null,
                List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER"))
        ));
        Message<byte[]> subscribeMessage = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
        MessageChannel mockChannel = mock(MessageChannel.class);

        assertThrows(AccessDeniedException.class, () ->
                stompAuthChannelInterceptor.preSend(subscribeMessage, mockChannel));
    }
}
