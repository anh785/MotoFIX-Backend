package com.nhom6.motofix;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nhom6.motofix.dto.request.*;
import com.nhom6.motofix.dto.respond.*;
import com.nhom6.motofix.entity.*;
import com.nhom6.motofix.enums.*;
import com.nhom6.motofix.job.OfferExpirationJob;
import com.nhom6.motofix.repository.*;
import com.nhom6.motofix.security.JwtService;
import com.nhom6.motofix.service.*;
import com.nhom6.motofix.websocket.*;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"spring.jpa.properties.hibernate.generate_statistics=true",
        "spring.jpa.show-sql=false", "logging.level.org.hibernate.SQL=OFF",
        "logging.level.org.hibernate.stat=OFF", "logging.level.org.hibernate.orm.session.metrics=OFF"})
class BookingDistributionTask3Tests {
    private static final double LAT = 17.31, LNG = 106.21;
    @Autowired BookingService bookings;
    @Autowired OfferService offers;
    @Autowired ProviderService providers;
    @Autowired BookingRepository bookingRepository;
    @MockitoSpyBean BookingOfferRepository offerRepository;
    @MockitoSpyBean ProviderProfileRepository providerRepository;
    @Autowired UserRepository userRepository;
    @Autowired RoleRepository roleRepository;
    @Autowired WebSocketEventBridge bridge;
    @Autowired JwtService jwt;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManagerFactory emf;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired WebApplicationContext context;
    @MockitoBean OfferExpirationJob expirationJob;
    @MockitoBean MapboxService mapboxService;
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    private final List<UUID> userIds = new ArrayList<>(), providerIds = new ArrayList<>();
    private final List<UUID> bookingIds = new CopyOnWriteArrayList<>();
    private MockMvc mvc;
    private Statistics statistics;
    private UUID customerRole, providerRole;

    @BeforeEach
    void setup() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        customerRole = role("CUSTOMER"); providerRole = role("PROVIDER");
        statistics = emf.unwrap(SessionFactory.class).getStatistics();
        bridge.clearCapturedEvents();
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
    }

    private void deleteByIds(String sql, List<UUID> ids) {
        if (!ids.isEmpty()) jdbc.batchUpdate(sql, ids.stream().map(id -> new Object[]{id}).toList());
    }

    private UUID role(String name) {
        return roleRepository.findByName(name).orElseGet(() -> {
            Role r = new Role(); r.setName(name); return roleRepository.save(r);
        }).getId();
    }

    private UUID insertUser(String currentRole, List<Object[]> users, List<Object[]> roles) {
        UUID id = UUID.randomUUID(); LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        users.add(new Object[]{id, "Task 3", "t3_" + id + "@motofix.vn",
                "03" + String.format("%015d", id.getLeastSignificantBits() & 0x3FFFFFFFFFFFFL),
                "test-only", "active", currentRole, 0, now, now});
        roles.add(new Object[]{id, "CUSTOMER".equals(currentRole) ? customerRole : providerRole});
        userIds.add(id); return id;
    }

    private void insertUsers(List<Object[]> users, List<Object[]> roles) {
        jdbc.batchUpdate("INSERT INTO users(id,full_name,email,phone,password_hash,status,\"current_role\",token_version,created_at,updated_at) VALUES (?,?,?,?,?,?,?,?,?,?)", users);
        jdbc.batchUpdate("INSERT INTO user_roles(user_id,role_id) VALUES (?,?)", roles);
    }

    private User customer() {
        List<Object[]> users = new ArrayList<>(), roles = new ArrayList<>();
        UUID id = insertUser("CUSTOMER", users, roles);
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> insertUsers(users, roles));
        return userRepository.findById(id).orElseThrow();
    }

    private List<UUID> providers(int size, double northKm) {
        List<Object[]> users = new ArrayList<>(), roles = new ArrayList<>(), profiles = new ArrayList<>(), locations = new ArrayList<>();
        List<UUID> result = new ArrayList<>(); LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        Timestamp tsNow = Timestamp.from(Instant.now());
        for (int i = 0; i < size; i++) {
            UUID userId = insertUser("PROVIDER", users, roles), id = UUID.randomUUID();
            double lat = LAT + northKm / 110.6;
            profiles.add(new Object[]{id, userId, "Task 3", "Task 3", (float) lat,
                    (float) LNG, 20f, "APPROVED", true, 0, now, now});
            locations.add(new Object[]{id, lat, LNG, 10.0, 0.0, 0.0, tsNow, tsNow});
            providerIds.add(id); result.add(id);
        }
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            insertUsers(users, roles);
            jdbc.batchUpdate("INSERT INTO provider_profile(id,user_id,business_name,address,base_lat,base_lng,service_radius_km,approval_status,is_active,rating_count,created_at,updated_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?)", profiles);
            jdbc.batchUpdate("INSERT INTO provider_locations(provider_id,latitude,longitude,accuracy_m,heading,speed_mps,recorded_at,updated_at) VALUES (?,?,?,?,?,?,?,?)", locations);
        });
        return result;
    }

    private Booking booking(User customer) {
        Booking b = new Booking(); b.setCustomer(customer); b.setLatitude(LAT); b.setLongitude(LNG);
        b.setProblemDescription("Task 3"); b.setAddress("Task 3"); b.setVehicleBrand("Honda"); b.setVehicleModel("Wave");
        b.setLastSearchAt(Instant.now().minus(Duration.ofMinutes(16)));
        b = bookingRepository.save(b); bookingIds.add(b.getId()); return b;
    }

    private CreateBookingRequest request() {
        return new CreateBookingRequest("Task 3", null, LAT, LNG, "Task 3", "Honda", "Wave", null);
    }

    private BookingResponse create(User c) {
        BookingResponse response = bookings.createBooking(request(), c.getId());
        bookingIds.add(response.id()); return response;
    }

    private void waitAgain(UUID id) {
        jdbc.update("UPDATE bookings SET last_search_at = ? WHERE id = ?", LocalDateTime.now(ZoneOffset.UTC).minusMinutes(16), id);
    }

    private void pendingOffers(UUID bookingId, List<UUID> ids) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        jdbc.batchUpdate("INSERT INTO booking_offers(id,booking_id,provider_id,status,distance_m,created_at,expires_at) VALUES (?,?,?,'PENDING',100,?,?)",
                ids.stream().map(id -> new Object[]{UUID.randomUUID(), bookingId, id, now, now.plusHours(2)}).toList());
    }

    private List<BookingSyncApplicationEvent> events(UUID id, SyncEventType type) {
        return bridge.getCapturedEvents().stream().filter(e -> id.equals(e.payload().bookingId())
                && e.payload().eventType() == type).toList();
    }

    @Test
    void all125ProvidersReceiveOffersFromCreateApiWithOneScanAndBoundedQueries() throws Exception {
        Set<UUID> expected = new HashSet<>(providers(125, 1)); User c = customer();
        statistics.clear(); clearInvocations(providerRepository);
        String body = mvc.perform(post("/api/bookings").header("Authorization", "Bearer " + jwt.generateToken(c))
                .contentType("application/json").content(json.writeValueAsString(request())))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        BookingResponse response = json.readValue(body, BookingResponse.class); bookingIds.add(response.id());
        long prepared = statistics.getPrepareStatementCount();
        assertEquals(125, response.totalProviders());
        assertTrue(prepared < 50, "Dispatch must avoid N+1 selects/inserts, prepared statements=" + prepared);
        verify(providerRepository, times(1)).findNearbyEligibleProviders(anyDouble(), anyDouble(), anyDouble(), any(UUID.class), eq(c.getId()), any(), any(), anyDouble());
        List<BookingOffer> saved = offerRepository.findByBookingId(response.id());
        assertEquals(expected, saved.stream().map(o -> o.getProvider().getId()).collect(java.util.stream.Collectors.toSet()));
        assertEquals(125, saved.size()); assertEquals(125, events(response.id(), SyncEventType.OFFER_NEW).size());
        String token = jwt.generateToken(c);
        for (String url : List.of("/api/bookings/" + response.id(), "/api/bookings/active")) {
            mvc.perform(get(url).header("Authorization", "Bearer " + token)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalProviders").value(125)).andExpect(jsonPath("$.searchRadiusKm").value(3.0));
        }
    }

    @Test
    void expansionReachesAll125AndCountsActualNewOrRefreshedRecipients() throws Exception {
        List<UUID> near = providers(25, 1); providers(100, 5); User c = customer();
        BookingResponse first = create(c); assertEquals(25, first.totalProviders());
        List<BookingOffer> old = offerRepository.findByBookingId(first.id());
        Map<UUID, UUID> oldIds = old.stream().collect(java.util.stream.Collectors.toMap(o -> o.getProvider().getId(), BookingOffer::getId));
        UUID declined = near.get(0), expired = near.get(1), overdue = near.get(2), full = near.get(3);
        jdbc.update("UPDATE booking_offers SET status='DECLINED' WHERE id=?", oldIds.get(declined));
        jdbc.update("UPDATE booking_offers SET status='EXPIRED' WHERE id=?", oldIds.get(expired));
        jdbc.update("UPDATE booking_offers SET expires_at=? WHERE id=?", LocalDateTime.now(ZoneOffset.UTC).minusMinutes(1), oldIds.get(overdue));
        for (int i = 0; i < 9; i++) pendingOffers(booking(customer()).getId(), List.of(full));
        waitAgain(first.id()); bridge.clearCapturedEvents(); clearInvocations(providerRepository); statistics.clear();
        String body = mvc.perform(post("/api/bookings/" + first.id() + "/search-rounds")
                .header("Authorization", "Bearer " + jwt.generateToken(c)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        SearchRoundResponse response = json.readValue(body, SearchRoundResponse.class);
        long prepared = statistics.getPrepareStatementCount();
        assertEquals(124, response.candidatesCount()); assertEquals(125, response.totalProviders());
        assertTrue(prepared < 50, "Resend must use batch queries/writes, prepared statements=" + prepared);
        verify(providerRepository, times(1)).findNearbyEligibleProviders(anyDouble(), anyDouble(), eq(6000d), eq(first.id()), eq(c.getId()), any(), any(), anyDouble());
        List<BookingOffer> history = offerRepository.findByBookingId(first.id());
        assertEquals(127, history.size());
        assertEquals(124, history.stream().filter(o -> o.getStatus() == OfferStatus.PENDING).count());
        assertEquals(OfferStatus.EXPIRED, offerRepository.findById(oldIds.get(overdue)).orElseThrow().getStatus());
        assertEquals(22, events(first.id(), SyncEventType.OFFER_REFRESHED).size());
        assertEquals(102, events(first.id(), SyncEventType.OFFER_NEW).size());
        assertTrue(events(first.id(), SyncEventType.OFFER_REFRESHED).stream().anyMatch(e -> oldIds.get(full).equals(e.payload().offerId())));
        assertEquals(1, events(first.id(), SyncEventType.SEARCH_ROUND_UPDATED).size());
        assertEquals(response, events(first.id(), SyncEventType.SEARCH_ROUND_UPDATED).get(0).payload().data());
        assertEquals(125, bookings.getBookingById(first.id(), c).totalProviders());
        assertEquals(125, bookings.getActiveBooking(c.getId()).totalProviders());
    }

    @Test
    void allBusinessFiltersRemainEffectiveWithoutARecipientLimit() {
        List<UUID> ids = providers(11, 1); User c = customer(); Booking b = booking(c);
        jdbc.update("UPDATE provider_profile SET is_active=false WHERE id=?", ids.get(1));
        jdbc.update("UPDATE provider_profile SET approval_status='PENDING' WHERE id=?", ids.get(2));
        jdbc.update("UPDATE users SET status='disabled' WHERE id=(SELECT user_id FROM provider_profile WHERE id=?)", ids.get(3));
        jdbc.update("UPDATE provider_profile SET service_radius_km=0.1 WHERE id=?", ids.get(4));
        Booking busy = booking(customer());
        jdbc.update("UPDATE bookings SET provider_id=?, status='IN_PROGRESS' WHERE id=?", ids.get(5), busy.getId());
        pendingOffers(b.getId(), List.of(ids.get(6)));
        jdbc.update("UPDATE booking_offers SET status='DECLINED' WHERE booking_id=? AND provider_id=?", b.getId(), ids.get(6));
        for (int i = 0; i < 10; i++) pendingOffers(booking(customer()).getId(), List.of(ids.get(7)));
        jdbc.update("UPDATE users SET \"current_role\"='CUSTOMER' WHERE id=(SELECT user_id FROM provider_profile WHERE id=?)", ids.get(8));
        User providerCustomer = userRepository.findById(jdbc.queryForObject("SELECT user_id FROM provider_profile WHERE id=?", UUID.class, ids.get(9))).orElseThrow();
        booking(providerCustomer);
        jdbc.update("UPDATE provider_profile SET user_id=? WHERE id=?", c.getId(), ids.get(10)); // Self is excluded.
        providers(1, 7); // Outside round 2's 6 km.
        SearchRoundResponse response = bookings.triggerSearchRound(b.getId(), null, c);
        assertEquals(1, response.candidatesCount()); assertEquals(2, response.totalProviders()); // one historical DECLINED
        List<BookingOffer> pending = offerRepository.findByBookingId(b.getId()).stream().filter(o -> o.getStatus() == OfferStatus.PENDING).toList();
        assertEquals(1, pending.size()); assertEquals(ids.get(0), pending.get(0).getProvider().getId());
    }

    @Test
    void providerSearchUsesInclusiveGpsLimitsAndRecoversWithoutTogglingOnline() {
        List<UUID> ids = providers(5, 1);
        User c = customer();
        Booking b = booking(c);
        Instant now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        Instant cutoff = now.minusSeconds(300);
        jdbc.update("UPDATE provider_locations SET recorded_at=?, accuracy_m=199 WHERE provider_id=?",
                Timestamp.from(now.minusSeconds(299)), ids.get(0));
        jdbc.update("UPDATE provider_locations SET recorded_at=?, accuracy_m=200 WHERE provider_id=?",
                Timestamp.from(cutoff), ids.get(1));
        jdbc.update("UPDATE provider_locations SET recorded_at=? WHERE provider_id=?",
                Timestamp.from(cutoff.minusMillis(1)), ids.get(2));
        jdbc.update("UPDATE provider_locations SET accuracy_m=200.1 WHERE provider_id=?", ids.get(3));
        jdbc.update("UPDATE provider_profile SET is_active=false WHERE id=?", ids.get(4));
        var eligible = providerRepository.findNearbyEligibleProviders(
                LAT, LNG, 3000, b.getId(), c.getId(), LocalDateTime.ofInstant(now, ZoneOffset.UTC), cutoff, 200);
        assertEquals(2, eligible.size());
        assertTrue(eligible.stream().anyMatch(p -> p.getId().equals(ids.get(0))));
        assertTrue(eligible.stream().anyMatch(p -> p.getId().equals(ids.get(1))));

        jdbc.update("UPDATE provider_locations SET recorded_at=? WHERE provider_id=?", Timestamp.from(now), ids.get(2));
        var recovered = providerRepository.findNearbyEligibleProviders(
                LAT, LNG, 3000, b.getId(), c.getId(), LocalDateTime.ofInstant(now, ZoneOffset.UTC), cutoff, 200);
        assertEquals(3, recovered.size());
        assertTrue(recovered.stream().anyMatch(p -> p.getId().equals(ids.get(2))));
    }

    @Test
    void concurrentCreationAndExpansionFor25ProvidersNeverExceedsTenPending() throws Exception {
        List<UUID> ids = providers(25, 1);
        for (int i = 0; i < 9; i++) pendingOffers(booking(customer()).getId(), ids);
        User a = customer(), b = customer();
        List<BookingResponse> created = race(() -> create(a), () -> create(b));
        assertEquals(25, created.stream().mapToInt(BookingResponse::totalProviders).sum());
        for (BookingResponse response : created) waitAgain(response.id());
        List<SearchRoundResponse> expanded = race(() -> bookings.triggerSearchRound(created.get(0).id(), null, a),
                () -> bookings.triggerSearchRound(created.get(1).id(), null, b));
        assertEquals(25, expanded.stream().mapToInt(SearchRoundResponse::candidatesCount).sum());
        assertEquals(25, expanded.stream().mapToInt(SearchRoundResponse::totalProviders).sum());
        List<Object[]> counts = offerRepository.countActivePendingOffersByProviderIds(ids, Instant.now());
        assertEquals(25, counts.size()); assertTrue(counts.stream().allMatch(row -> ((Long) row[1]) == 10L));
        assertTrue(jdbc.queryForList("SELECT booking_id,provider_id FROM booking_offers WHERE status='PENDING' AND booking_id IN (?,?) GROUP BY booking_id,provider_id HAVING COUNT(*)>1", created.get(0).id(), created.get(1).id()).isEmpty());
    }

    private <T> List<T> race(Callable<T> first, Callable<T> second) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2); CountDownLatch start = new CountDownLatch(1);
        try {
            Future<T> a = pool.submit(() -> { start.await(); return first.call(); });
            Future<T> b = pool.submit(() -> { start.await(); return second.call(); }); start.countDown();
            return List.of(a.get(60, TimeUnit.SECONDS), b.get(60, TimeUnit.SECONDS));
        } finally { pool.shutdownNow(); }
    }

    @Test
    void acceptanceDoesNotCountOrScanAndUnavailableOffersStillSynchronize() throws Exception {
        UUID id = providers(25, 1).get(0); User c = customer(); BookingResponse first = create(c);
        BookingOffer own = offerRepository.findByBookingId(first.id()).stream().filter(o -> id.equals(o.getProvider().getId())).findFirst().orElseThrow();
        User provider = userRepository.findById(jdbc.queryForObject("SELECT user_id FROM provider_profile WHERE id=?", UUID.class, id)).orElseThrow();
        waitAgain(first.id()); bridge.clearCapturedEvents(); clearInvocations(providerRepository, offerRepository);
        offers.accept(own.getId(), new AcceptOfferRequest(BigDecimal.ONE, BigDecimal.TEN, 5, null), provider);
        verify(providerRepository, never()).findNearbyEligibleProviders(anyDouble(), anyDouble(), anyDouble(), any(), any(), any(), any(), anyDouble());
        verify(offerRepository, never()).countDistinctProvidersByBookingId(any());
        verify(offerRepository, never()).hasSelectableAcceptedOffers(any(), anyCollection(), anyCollection());
        assertEquals(2, events(first.id(), SyncEventType.OFFER_ACCEPTED).size());
        SearchAvailabilityResponse acceptedState = (SearchAvailabilityResponse) events(first.id(), SyncEventType.SEARCH_ROUND_UPDATED).get(0).payload().data();
        assertFalse(acceptedState.canSearchAgain());
        var serialized = json.valueToTree(acceptedState);
        assertFalse(serialized.has("totalProviders")); assertFalse(serialized.has("candidatesCount"));
        bridge.clearCapturedEvents(); providers.updateActiveStatus(provider, new ProviderActiveRequest(false));
        assertEquals(2, events(first.id(), SyncEventType.OFFER_EXPIRED).size());
        SearchAvailabilityResponse unavailable = (SearchAvailabilityResponse) events(first.id(), SyncEventType.SEARCH_ROUND_UPDATED).get(0).payload().data();
        assertTrue(unavailable.canSearchAgain());
        assertEquals(25, bookings.getBookingById(first.id(), c).totalProviders());
        assertEquals(25, offerRepository.findByBookingId(first.id()).size());
        assertTrue(bookings.getAcceptedOffers(first.id(), c.getId()).isEmpty());
    }
}
