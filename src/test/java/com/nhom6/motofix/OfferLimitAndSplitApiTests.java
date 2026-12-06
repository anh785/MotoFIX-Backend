package com.nhom6.motofix;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nhom6.motofix.dto.request.AcceptOfferRequest;
import com.nhom6.motofix.dto.request.CancelBookingRequest;
import com.nhom6.motofix.dto.request.CreateBookingRequest;
import com.nhom6.motofix.dto.request.DeclineOfferRequest;
import com.nhom6.motofix.dto.respond.BookingResponse;
import com.nhom6.motofix.dto.respond.IncomingOfferResponse;
import com.nhom6.motofix.entity.Booking;
import com.nhom6.motofix.entity.BookingOffer;
import com.nhom6.motofix.entity.ProviderProfile;
import com.nhom6.motofix.entity.Role;
import com.nhom6.motofix.entity.User;
import com.nhom6.motofix.enums.ApprovalStatus;
import com.nhom6.motofix.enums.BookingStatus;
import com.nhom6.motofix.enums.OfferStatus;
import com.nhom6.motofix.enums.SyncEventType;
import com.nhom6.motofix.job.OfferExpirationJob;
import com.nhom6.motofix.repository.BookingOfferRepository;
import com.nhom6.motofix.repository.BookingRepository;
import com.nhom6.motofix.repository.ProviderProfileRepository;
import com.nhom6.motofix.repository.RoleRepository;
import com.nhom6.motofix.repository.UserRepository;
import com.nhom6.motofix.security.JwtService;
import com.nhom6.motofix.service.BookingService;
import com.nhom6.motofix.service.MapboxService;
import com.nhom6.motofix.service.OfferService;
import com.nhom6.motofix.websocket.BookingSyncApplicationEvent;
import com.nhom6.motofix.websocket.WebSocketEventBridge;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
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

import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class OfferLimitAndSplitApiTests {

    // Tọa độ riêng biệt (Phan Thiết) để không bị nhiễu dữ liệu seed
    private static final double LAT = 10.9289;
    private static final double LNG = 108.1021;

    private MockMvc mockMvc;

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private BookingService bookingService;

    @Autowired
    private OfferService offerService;

    @Autowired
    private OfferExpirationJob offerExpirationJob;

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
        u.setEmail("t1_" + UUID.randomUUID() + "@motofix.vn");
        u.setPhone("03" + String.format("%015d", UUID.randomUUID().getLeastSignificantBits() & 0x3FFFFFFFFFFFFL));
        u.setPasswordHash(passwordEncoder.encode("Password123@"));
        u.setStatus("active");
        u.setCurrentRole(currentRole);
        u.getRoles().add(role);
        User saved = userRepository.save(u);
        createdUserIds.add(saved.getId());
        return saved;
    }

    private ProviderProfile createProvider(User user, String businessName) {
        ProviderProfile p = new ProviderProfile();
        p.setUser(user);
        p.setBusinessName(businessName);
        p.setAddress("Phan Thiết");
        p.setBaseLat((float) LAT);
        p.setBaseLng((float) LNG);
        p.setServiceRadiusKm(10.0f);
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

    private Booking createSearchingBooking(User customer) {
        Booking b = new Booking();
        b.setCustomer(customer);
        b.setStatus(BookingStatus.SEARCHING);
        b.setSearchRound(1);
        b.setAddress("Phan Thiết");
        b.setLatitude(LAT);
        b.setLongitude(LNG);
        b.setVehicleBrand("Honda");
        b.setVehicleModel("Wave");
        b.setProblemDescription("Hỏng xe");
        Booking saved = bookingRepository.save(b);
        createdBookingIds.add(saved.getId());
        return saved;
    }

    private BookingOffer createOffer(Booking booking, ProviderProfile provider, OfferStatus status, Instant expiresAt) {
        BookingOffer o = new BookingOffer();
        o.setBooking(booking);
        o.setProvider(provider);
        o.setStatus(status);
        o.setDistanceM(300.0);
        o.setExpiresAt(expiresAt);
        if (status == OfferStatus.ACCEPTED) {
            o.setEstimatedMin(BigDecimal.valueOf(100000));
            o.setEstimatedMax(BigDecimal.valueOf(150000));
            o.setEstimatedArrivalMinutes(10);
        }
        return bookingOfferRepository.save(o);
    }

    private BookingResponse createBookingViaService(User customer) {
        CreateBookingRequest req = new CreateBookingRequest(
                "Thủng lốp", null, LAT, LNG, "Phan Thiết", "Yamaha", "Sirius", "86-B1 99999"
        );
        BookingResponse res = bookingService.createBooking(req, customer.getId());
        createdBookingIds.add(res.id());
        return res;
    }

    @Test
    @DisplayName("1. Thợ có 9 PENDING được nhận thêm 1; đủ 10 PENDING không được nhận thêm; ACCEPTED không chiếm giới hạn 10")
    void testTenPendingOfferLimit_AndAcceptedDoesNotCount() {
        User providerUser = createTestUser("Thợ Giới Hạn", providerRole, "PROVIDER");
        ProviderProfile provider = createProvider(providerUser, "Tiệm Giới Hạn");

        // Tạo 9 offer PENDING còn hạn + 3 offer ACCEPTED + 2 offer DECLINED + 2 offer PENDING đã quá hạn
        for (int i = 0; i < 9; i++) {
            User c = createTestUser("Khách P" + i, customerRole, "CUSTOMER");
            createOffer(createSearchingBooking(c), provider, OfferStatus.PENDING, Instant.now().plus(Duration.ofMinutes(10)));
        }
        for (int i = 0; i < 3; i++) {
            User c = createTestUser("Khách A" + i, customerRole, "CUSTOMER");
            createOffer(createSearchingBooking(c), provider, OfferStatus.ACCEPTED, Instant.now().plus(Duration.ofMinutes(10)));
        }
        for (int i = 0; i < 2; i++) {
            User c = createTestUser("Khách D" + i, customerRole, "CUSTOMER");
            createOffer(createSearchingBooking(c), provider, OfferStatus.DECLINED, Instant.now().plus(Duration.ofMinutes(10)));
        }
        for (int i = 0; i < 2; i++) {
            User c = createTestUser("Khách E" + i, customerRole, "CUSTOMER");
            createOffer(createSearchingBooking(c), provider, OfferStatus.PENDING, Instant.now().minus(Duration.ofMinutes(5)));
        }

        // Tạo booking mới -> thợ đang có 9 PENDING hợp lệ -> phải nhận được offer thứ 10
        User c10 = createTestUser("Khách Thứ 10", customerRole, "CUSTOMER");
        BookingResponse b10 = createBookingViaService(c10);
        assertEquals(1, b10.totalProviders());

        // Tạo booking tiếp theo -> thợ đã đủ 10 PENDING -> KHÔNG được nhận thêm
        User c11 = createTestUser("Khách Thứ 11", customerRole, "CUSTOMER");
        BookingResponse b11 = createBookingViaService(c11);
        assertEquals(0, b11.totalProviders());
    }

    @Test
    @DisplayName("2. Nhiều booking tạo đồng thời khi thợ có 9 PENDING -> tổng PENDING không vượt quá 10")
    void testConcurrentBookings_NeverExceedsTenPendingOffers() throws Exception {
        User providerUser = createTestUser("Thợ Đồng Thời", providerRole, "PROVIDER");
        ProviderProfile provider = createProvider(providerUser, "Tiệm Đồng Thời");

        for (int i = 0; i < 9; i++) {
            User c = createTestUser("Khách Pre" + i, customerRole, "CUSTOMER");
            createOffer(createSearchingBooking(c), provider, OfferStatus.PENDING, Instant.now().plus(Duration.ofMinutes(10)));
        }

        User cA = createTestUser("Khách Concurrent A", customerRole, "CUSTOMER");
        User cB = createTestUser("Khách Concurrent B", customerRole, "CUSTOMER");
        User cC = createTestUser("Khách Concurrent C", customerRole, "CUSTOMER");

        ExecutorService pool = Executors.newFixedThreadPool(3);
        List<Callable<BookingResponse>> tasks = List.of(
                () -> createBookingViaService(cA),
                () -> createBookingViaService(cB),
                () -> createBookingViaService(cC)
        );
        List<Future<BookingResponse>> futures = pool.invokeAll(tasks);
        int totalDispatched = 0;
        for (Future<BookingResponse> f : futures) {
            totalDispatched += f.get().totalProviders();
        }
        pool.shutdown();

        assertEquals(1, totalDispatched, "Chỉ đúng 1 trong 3 booking đồng thời được phép phát offer thứ 10 cho thợ");

        List<BookingOffer> activePending = bookingOfferRepository.findPendingIncomingOffersForProvider(
                provider.getId(), Instant.now(), BookingStatus.SEARCHING
        );
        assertEquals(10, activePending.size(), "Tổng số offer PENDING còn hiệu lực của thợ phải đúng bằng 10");
    }

    @Test
    @DisplayName("3. Đồng ý, từ chối hoặc hết hạn offer giúp thợ nhận được offer mới; thợ đang làm đơn không được nhận")
    void testAcceptRejectExpireFreesSlot_AndBusyProviderExcluded() {
        User providerUser = createTestUser("Thợ FreeSlot", providerRole, "PROVIDER");
        ProviderProfile provider = createProvider(providerUser, "Tiệm FreeSlot");

        List<BookingOffer> initialOffers = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            User c = createTestUser("Khách Slot" + i, customerRole, "CUSTOMER");
            initialOffers.add(createOffer(createSearchingBooking(c), provider, OfferStatus.PENDING, Instant.now().plus(Duration.ofMinutes(10))));
        }

        // 3a. Accept 1 offer -> còn 9 PENDING -> nhận được 1 offer mới
        offerService.accept(initialOffers.get(0).getId(),
                new AcceptOfferRequest(BigDecimal.valueOf(100000), BigDecimal.valueOf(150000), 10, "OK"), providerUser);
        BookingResponse afterAccept = createBookingViaService(createTestUser("Khách Sau Accept", customerRole, "CUSTOMER"));
        assertEquals(1, afterAccept.totalProviders());

        // 3b. Reject 1 offer -> còn 9 PENDING -> nhận được 1 offer mới
        offerService.reject(initialOffers.get(1).getId(), new DeclineOfferRequest("Bận"), providerUser);
        BookingResponse afterReject = createBookingViaService(createTestUser("Khách Sau Reject", customerRole, "CUSTOMER"));
        assertEquals(1, afterReject.totalProviders());

        // 3c. Expire 1 offer qua OfferExpirationJob -> còn 9 PENDING -> nhận được 1 offer mới + phát WS OFFER_EXPIRED
        BookingOffer toExpire = initialOffers.get(2);
        toExpire.setExpiresAt(Instant.now().minusSeconds(10));
        bookingOfferRepository.save(toExpire);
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
        offerExpirationJob.expirePendingOffers();

        boolean expiredEventSent = webSocketEventBridge.getCapturedEvents().stream()
                .anyMatch(e -> e.destination().equals("/topic/providers/" + provider.getId() + "/offers")
                        && e.payload().eventType() == SyncEventType.OFFER_EXPIRED
                        && toExpire.getId().equals(e.payload().offerId()));
        assertTrue(expiredEventSent, "OfferExpirationJob phải phát OFFER_EXPIRED tới thợ");

        BookingResponse afterExpire = createBookingViaService(createTestUser("Khách Sau Expire", customerRole, "CUSTOMER"));
        assertEquals(1, afterExpire.totalProviders());

        // 3d. Thợ đang xử lý booking -> KHÔNG được nhận offer mới dù PENDING < 10
        Booking busyBooking = createSearchingBooking(createTestUser("Khách Đang Làm", customerRole, "CUSTOMER"));
        busyBooking.setProvider(provider);
        busyBooking.setStatus(BookingStatus.IN_PROGRESS);
        bookingRepository.save(busyBooking);

        BookingResponse whileBusy = createBookingViaService(createTestUser("Khách Khi Bận", customerRole, "CUSTOMER"));
        assertEquals(0, whileBusy.totalProviders());
    }

    @Test
    @DisplayName("4. Tách API incoming-offers & accepted-offers: đúng trạng thái, đúng thợ, biến mất khi chọn/hủy và đồng bộ WS 2 danh sách")
    void testSplitApis_AndWebSocketSyncForBothLists() throws Exception {
        User p1User = createTestUser("Thợ 1", providerRole, "PROVIDER");
        User p2User = createTestUser("Thợ 2", providerRole, "PROVIDER");
        ProviderProfile p1 = createProvider(p1User, "Tiệm 1");
        ProviderProfile p2 = createProvider(p2User, "Tiệm 2");
        String p1Token = jwtService.generateToken(p1User);

        User custA = createTestUser("Khách A", customerRole, "CUSTOMER");
        User custB = createTestUser("Khách B", customerRole, "CUSTOMER");
        String custAToken = jwtService.generateToken(custA);

        // Khách A tạo đơn -> p1 và p2 đều nhận OFFER_NEW với snapshotUrl=/api/providers/incoming-offers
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
        BookingResponse bookingA = createBookingViaService(custA);

        List<BookingSyncApplicationEvent> p1NewEvents = webSocketEventBridge.getCapturedEvents().stream()
                .filter(e -> e.destination().equals("/topic/providers/" + p1.getId() + "/offers")
                        && e.payload().eventType() == SyncEventType.OFFER_NEW)
                .toList();
        assertEquals(1, p1NewEvents.size());
        assertEquals("/api/providers/incoming-offers", p1NewEvents.get(0).payload().snapshotUrl());
        assertNotNull(p1NewEvents.get(0).payload().offerId());
        assertInstanceOf(IncomingOfferResponse.class, p1NewEvents.get(0).payload().data());

        UUID p1OfferAId = p1NewEvents.get(0).payload().offerId();
        UUID p2OfferAId = webSocketEventBridge.getCapturedEvents().stream()
                .filter(e -> e.destination().equals("/topic/providers/" + p2.getId() + "/offers")
                        && e.payload().eventType() == SyncEventType.OFFER_NEW)
                .findFirst().orElseThrow().payload().offerId();

        // Khách B tạo đơn -> p1 có thêm 1 PENDING
        BookingResponse bookingB = createBookingViaService(custB);
        UUID p1OfferBId = webSocketEventBridge.getCapturedEvents().stream()
                .filter(e -> e.destination().equals("/topic/providers/" + p1.getId() + "/offers")
                        && e.payload().eventType() == SyncEventType.OFFER_NEW
                        && e.payload().bookingId().equals(bookingB.id()))
                .findFirst().orElseThrow().payload().offerId();

        // Kiểm tra p1: 2 PENDING, 0 ACCEPTED
        mockMvc.perform(get("/api/providers/incoming-offers")
                        .header("Authorization", "Bearer " + p1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)));
        mockMvc.perform(get("/api/providers/accepted-offers")
                        .header("Authorization", "Bearer " + p1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));

        // p1 đồng ý offer A -> p1 nhận OFFER_ACCEPTED trên kênh provider với snapshotUrl=/api/providers/accepted-offers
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
        offerService.accept(p1OfferAId,
                new AcceptOfferRequest(BigDecimal.valueOf(120000), BigDecimal.valueOf(180000), 12, "Nhận đơn A"), p1User);

        BookingSyncApplicationEvent p1AcceptedWs = webSocketEventBridge.getCapturedEvents().stream()
                .filter(e -> e.destination().equals("/topic/providers/" + p1.getId() + "/offers")
                        && e.payload().eventType() == SyncEventType.OFFER_ACCEPTED)
                .findFirst().orElse(null);
        assertNotNull(p1AcceptedWs);
        assertEquals("/api/providers/accepted-offers", p1AcceptedWs.payload().snapshotUrl());
        assertEquals(p1OfferAId, p1AcceptedWs.payload().offerId());
        assertInstanceOf(IncomingOfferResponse.class, p1AcceptedWs.payload().data());

        // REST API của p1: 1 PENDING (offer B), 1 ACCEPTED (offer A)
        mockMvc.perform(get("/api/providers/incoming-offers")
                        .header("Authorization", "Bearer " + p1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].offerId").value(p1OfferBId.toString()));
        mockMvc.perform(get("/api/providers/accepted-offers")
                        .header("Authorization", "Bearer " + p1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].offerId").value(p1OfferAId.toString()));

        // p1 từ chối offer B -> phát OFFER_DECLINED tới kênh provider -> incoming-offers rỗng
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
        offerService.reject(p1OfferBId, new DeclineOfferRequest("Không tiện đường"), p1User);

        BookingSyncApplicationEvent p1DeclinedWs = webSocketEventBridge.getCapturedEvents().stream()
                .filter(e -> e.destination().equals("/topic/providers/" + p1.getId() + "/offers")
                        && e.payload().eventType() == SyncEventType.OFFER_DECLINED)
                .findFirst().orElse(null);
        assertNotNull(p1DeclinedWs);
        assertEquals(p1OfferBId, p1DeclinedWs.payload().offerId());

        mockMvc.perform(get("/api/providers/incoming-offers")
                        .header("Authorization", "Bearer " + p1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));

        // p2 cũng đồng ý offer A, sau đó Khách A chọn p2 -> p1 phải bị xóa khỏi accepted-offers và nhận OFFER_EXPIRED
        offerService.accept(p2OfferAId,
                new AcceptOfferRequest(BigDecimal.valueOf(110000), BigDecimal.valueOf(160000), 10, "Nhận đơn A"), p2User);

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
        bookingService.selectOffer(bookingA.id(), p2OfferAId, custA.getId());

        boolean p1ExpiredWs = webSocketEventBridge.getCapturedEvents().stream()
                .anyMatch(e -> e.destination().equals("/topic/providers/" + p1.getId() + "/offers")
                        && e.payload().eventType() == SyncEventType.OFFER_EXPIRED
                        && p1OfferAId.equals(e.payload().offerId()));
        assertTrue(p1ExpiredWs, "p1 phải nhận OFFER_EXPIRED khi Khách A chọn p2");

        // Cả p1 và p2 đều không còn offer A trong accepted-offers
        mockMvc.perform(get("/api/providers/accepted-offers")
                        .header("Authorization", "Bearer " + p1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));
        mockMvc.perform(get("/api/providers/accepted-offers")
                        .header("Authorization", "Bearer " + jwtService.generateToken(p2User)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));

        // Kiểm tra hủy booking: p1 chấp nhận booking B rồi Khách B hủy -> p1 nhận OFFER_EXPIRED và biến mất khỏi accepted-offers
        BookingOffer p1NewOfferOnB = createOffer(bookingRepository.findById(bookingB.id()).orElseThrow(),
                p1, OfferStatus.ACCEPTED, Instant.now().plus(Duration.ofMinutes(10)));
        mockMvc.perform(get("/api/providers/accepted-offers")
                        .header("Authorization", "Bearer " + p1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)));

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
        bookingService.cancelBooking(bookingB.id(), new CancelBookingRequest("Khách tự xử lý được"), custB);

        boolean p1CancelExpiredWs = webSocketEventBridge.getCapturedEvents().stream()
                .anyMatch(e -> e.destination().equals("/topic/providers/" + p1.getId() + "/offers")
                        && e.payload().eventType() == SyncEventType.OFFER_EXPIRED
                        && p1NewOfferOnB.getId().equals(e.payload().offerId()));
        assertTrue(p1CancelExpiredWs, "p1 phải nhận OFFER_EXPIRED khi Khách B hủy booking");

        mockMvc.perform(get("/api/providers/accepted-offers")
                        .header("Authorization", "Bearer " + p1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));

        // Dọn bookingA (đang ở SELECTED_PROVIDER -> chuyển về COMPLETED/CANCELLED để tearDown sạch)
        Booking bA = bookingRepository.findById(bookingA.id()).orElseThrow();
        bA.setStatus(BookingStatus.CANCELLED);
        bookingRepository.save(bA);
        assertNotNull(custAToken);
    }
}
