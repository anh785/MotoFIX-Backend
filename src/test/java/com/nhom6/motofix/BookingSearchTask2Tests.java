package com.nhom6.motofix;

import com.nhom6.motofix.dto.request.*;
import com.nhom6.motofix.dto.respond.*;
import com.nhom6.motofix.entity.*;
import com.nhom6.motofix.enums.*;
import com.nhom6.motofix.exception.BadRequestException;
import com.nhom6.motofix.exception.ConflictException;
import com.nhom6.motofix.repository.*;
import com.nhom6.motofix.security.JwtService;
import com.nhom6.motofix.service.*;
import com.nhom6.motofix.websocket.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
class BookingSearchTask2Tests {
    // Isolated from the existing workflow fixtures and seeded providers.
    private static final double LAT = 16.2;
    private static final double LNG = 106.1;
    @Autowired BookingService bookings;
    @Autowired OfferService offers;
    @Autowired OfferExpirationService expiration;
    @Autowired ProviderService providers;
    @Autowired BookingRepository bookingRepository;
    @Autowired BookingOfferRepository offerRepository;
    @Autowired ProviderProfileRepository providerRepository;
    @Autowired UserRepository userRepository;
    @Autowired RoleRepository roleRepository;
    @Autowired WebSocketEventBridge bridge;
    @Autowired WebSocketSyncService sync;
    @Autowired JwtService jwt;
    @Autowired WebApplicationContext context;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean MapboxService mapboxService;
    @Value("${booking.offer-ttl}") Duration ttl;
    private MockMvc mvc;
    private final List<UUID> bookingIds = new CopyOnWriteArrayList<>();
    private final List<UUID> providerIds = new ArrayList<>();
    private final List<UUID> userIds = new ArrayList<>();

    @BeforeEach
    void setup() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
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
        for (UUID id : bookingIds) {
            offerRepository.deleteAll(offerRepository.findByBookingId(id));
            bookingRepository.deleteById(id);
        }
        for (UUID id : providerIds) {
            jdbc.update("DELETE FROM provider_locations WHERE provider_id = ?", id);
            providerRepository.deleteById(id);
        }
        for (UUID id : userIds) userRepository.deleteById(id);
    }

    private User user(String roleName) {
        Role role = roleRepository.findByName(roleName).orElseGet(() -> {
            Role r = new Role(); r.setName(roleName); return roleRepository.save(r);
        });
        User u = new User();
        u.setEmail("task2_" + UUID.randomUUID() + "@motofix.vn");
        u.setPhone("09" + String.format("%08d", UUID.randomUUID().hashCode() & 0x3ffffff));
        u.setFullName("Task 2 fixture");
        u.setPasswordHash("test-only");
        u.setStatus("active");
        u.setCurrentRole(roleName);
        u.getRoles().add(role);
        u = userRepository.save(u);
        userIds.add(u.getId());
        return u;
    }

    private ProviderProfile provider(double northKm) {
        ProviderProfile p = new ProviderProfile();
        p.setUser(user("PROVIDER"));
        p.setBusinessName("Task 2"); p.setAddress("Task 2");
        p.setBaseLat((float) (LAT + northKm / 110.6)); p.setBaseLng((float) LNG);
        p.setServiceRadiusKm(20f); p.setApprovalStatus(ApprovalStatus.APPROVED); p.setActive(true);
        p = providerRepository.save(p);
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update(
                "INSERT INTO provider_locations(provider_id, latitude, longitude, accuracy_m, heading, speed_mps, recorded_at, updated_at) VALUES (?,?,?,?,?,?,?,?)",
                p.getId(), (double) p.getBaseLat(), (double) p.getBaseLng(), 10.0, 0.0, 0.0, now, now
        );
        providerIds.add(p.getId());
        return p;
    }

    private Booking booking(User customer, boolean waited) {
        Booking b = new Booking();
        b.setCustomer(customer); b.setLatitude(LAT); b.setLongitude(LNG);
        b.setAddress("Task 2"); b.setVehicleBrand("Honda"); b.setVehicleModel("Wave");
        b.setProblemDescription("Task 2"); b.setSearchRound(1);
        b.setLastSearchCandidatesCount(5);
        b.setLastSearchAt(Instant.now().minus(Duration.ofMinutes(waited ? 6 : 0)));
        b = bookingRepository.save(b); bookingIds.add(b.getId());
        return b;
    }

    private BookingOffer offer(Booking b, ProviderProfile p, OfferStatus status, boolean live) {
        BookingOffer o = new BookingOffer(); o.setBooking(b); o.setProvider(p); o.setStatus(status);
        o.setDistanceM(100d); o.setExpiresAt(Instant.now().plus(Duration.ofMinutes(live ? 5 : -5)));
        if (status == OfferStatus.ACCEPTED) {
            o.setEstimatedMin(BigDecimal.valueOf(100000)); o.setEstimatedMax(BigDecimal.valueOf(150000));
            o.setEstimatedArrivalMinutes(10);
        }
        return offerRepository.save(o);
    }

    private SearchRoundResponse expand(Booking b, User customer) {
        return bookings.triggerSearchRound(b.getId(), null, customer);
    }

    private void waitAgain(UUID id) {
        Booking b = bookingRepository.findById(id).orElseThrow();
        b.setLastSearchAt(Instant.now().minus(Duration.ofMinutes(6))); bookingRepository.save(b);
    }

    private void sameDatabaseTime(Instant expected, Instant actual) {
        assertTrue(Duration.between(expected, actual).abs().compareTo(Duration.ofMillis(1)) < 0,
                "PostgreSQL timestamp precision must agree within 1 ms");
    }

    private List<BookingSyncApplicationEvent> events(UUID bookingId, SyncEventType type) {
        return bridge.getCapturedEvents().stream().filter(e -> bookingId.equals(e.payload().bookingId())
                && type == e.payload().eventType()).toList();
    }

    @Test
    void fullRadiusProgressionAndPersistentApiSnapshots() throws Exception {
        ProviderProfile near = provider(2), middle = provider(5), far = provider(9);
        provider(11);
        User customer = user("CUSTOMER");
        BookingResponse initial = bookings.createBooking(new CreateBookingRequest("Task 2", null, LAT, LNG,
                "Task 2", "Honda", "Wave", null), customer.getId());
        bookingIds.add(initial.id());
        assertEquals(3d, initial.searchRadiusKm()); assertEquals(1, initial.totalProviders());
        assertEquals(1, initial.currentRoundCandidatesCount());
        assertNotNull(initial.lastSearchAt());
        // < 5 providers in round 1 -> instant expansion allowed
        assertEquals(initial.lastSearchAt(), initial.nextSearchAvailableAt());
        assertTrue(initial.canSearchAgain());
        Booking b = bookingRepository.findById(initial.id()).orElseThrow();
        assertEquals(near.getId(), offerRepository.findByBookingId(b.getId()).get(0).getProvider().getId());

        SearchRoundResponse second = expand(b, customer);
        assertEquals(6d, second.searchRadiusKm()); assertEquals(2, second.totalProviders());
        assertEquals(2, second.currentRoundCandidatesCount());
        assertTrue(second.canSearchAgain());
        assertTrue(offerRepository.findByBookingId(b.getId()).stream().anyMatch(o -> middle.getId().equals(o.getProvider().getId())));

        SearchRoundResponse third = expand(b, customer);
        assertEquals(10d, third.searchRadiusKm()); assertEquals(3, third.totalProviders());
        assertTrue(offerRepository.findByBookingId(b.getId()).stream().anyMatch(o -> far.getId().equals(o.getProvider().getId())));
        assertNull(third.nextSearchAvailableAt()); assertFalse(third.canSearchAgain());
        assertThrows(BadRequestException.class, () -> expand(b, customer));
        assertEquals(3, offerRepository.findByBookingId(b.getId()).size());
        String token = jwt.generateToken(customer);
        for (String url : List.of("/api/bookings/" + b.getId(), "/api/bookings/active")) {
            mvc.perform(get(url).header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.searchRound").value(3))
                    .andExpect(jsonPath("$.searchRadiusKm").value(10.0))
                    .andExpect(jsonPath("$.lastSearchAt").exists())
                    .andExpect(jsonPath("$.totalProviders").value(3))
                    .andExpect(jsonPath("$.canSearchAgain").value(false));
        }
        SearchRoundResponse ws = (SearchRoundResponse) events(b.getId(), SyncEventType.SEARCH_ROUND_UPDATED)
                .get(events(b.getId(), SyncEventType.SEARCH_ROUND_UPDATED).size() - 1).payload().data();
        assertEquals(third, ws);
    }

    @Test
    void fiveOrMoreProvidersEnforcesFiveMinuteWait() {
        for (int i = 0; i < 5; i++) {
            provider(1.0 + i * 0.1);
        }
        User customer = user("CUSTOMER");
        BookingResponse initial = bookings.createBooking(new CreateBookingRequest("Task 2", null, LAT, LNG,
                "Task 2", "Honda", "Wave", null), customer.getId());
        bookingIds.add(initial.id());
        assertEquals(5, initial.currentRoundCandidatesCount());
        assertEquals(5, initial.totalProviders());
        assertEquals(initial.lastSearchAt().plus(Duration.ofMinutes(5)), initial.nextSearchAvailableAt());
        assertFalse(initial.canSearchAgain());

        Booking b = bookingRepository.findById(initial.id()).orElseThrow();
        assertThrows(ConflictException.class, () -> expand(b, customer));

        waitAgain(b.getId());
        SearchRoundResponse second = expand(b, customer);
        assertEquals(2, second.searchRound());
        assertEquals(6d, second.searchRadiusKm());
    }

    @Test
    void fewProvidersOrAllDeclinedAllowsImmediateExpandWithoutReinvitingDeclined() {
        User c = user("CUSTOMER"); Booking b = booking(c, false);
        assertThrows(ConflictException.class, () -> expand(b, c));

        // Simulate round 1 had < 5 candidates (e.g., 1 declined)
        b.setLastSearchCandidatesCount(1);
        Booking saved = bookingRepository.save(b);
        offer(saved, provider(1), OfferStatus.DECLINED, true);
        SearchRoundResponse second = expand(saved, c);
        assertEquals(0, second.candidatesCount());
        assertNotNull(second.lastSearchAt());
        assertTrue(second.canSearchAgain());
        sameDatabaseTime(second.lastSearchAt(), bookingRepository.findById(saved.getId()).orElseThrow().getLastSearchAt());

        SearchRoundResponse third = expand(saved, c);
        assertEquals(3, third.searchRound());
        assertFalse(third.canSearchAgain());
        assertThrows(BadRequestException.class, () -> expand(saved, c));
    }

    @Test
    void livePendingResetsSameIdEvenAtTenPendingAndEmitsUpdatedDeadline() {
        ProviderProfile p = provider(1); User c = user("CUSTOMER"); Booking b = booking(c, true);
        BookingOffer own = offer(b, p, OfferStatus.PENDING, true);
        for (int i = 0; i < 9; i++) offer(booking(user("CUSTOMER"), false), p, OfferStatus.PENDING, true);
        Instant before = Instant.now();
        SearchRoundResponse response = expand(b, c);
        BookingOffer reloaded = offerRepository.findById(own.getId()).orElseThrow();
        assertEquals(1, response.candidatesCount()); assertEquals(1, response.totalProviders());
        assertEquals(1, offerRepository.findByBookingId(b.getId()).size());
        assertFalse(reloaded.getExpiresAt().isBefore(before.plus(ttl)));
        assertTrue(reloaded.getExpiresAt().isBefore(Instant.now().plus(ttl).plusSeconds(1)));
        assertEquals(10, offerRepository.findPendingIncomingOffersForProvider(p.getId(), Instant.now(), BookingStatus.SEARCHING).size());
        assertTrue(events(b.getId(), SyncEventType.OFFER_NEW).isEmpty());
        var refreshed = events(b.getId(), SyncEventType.OFFER_REFRESHED);
        assertEquals(1, refreshed.size()); assertEquals(own.getId(), refreshed.get(0).payload().offerId());
        sameDatabaseTime(reloaded.getExpiresAt(), ((IncomingOfferResponse) refreshed.get(0).payload().data()).expiresAt());
    }

    @Test
    void expiredPendingAndExpiredHistoryCreateNewOffersButDeclinedHistoryNeverDoes() {
        ProviderProfile p1 = provider(1), p2 = provider(1.1), declined = provider(1.2);
        User c = user("CUSTOMER"); Booking b = booking(c, true);
        BookingOffer overdue = offer(b, p1, OfferStatus.PENDING, false);
        BookingOffer expired = offer(b, p2, OfferStatus.EXPIRED, false);
        offer(b, declined, OfferStatus.DECLINED, false);
        offer(b, declined, OfferStatus.EXPIRED, false); // Any DECLINED in history wins.
        SearchRoundResponse response = expand(b, c);
        assertEquals(2, response.candidatesCount()); assertEquals(3, response.totalProviders());
        assertEquals(OfferStatus.EXPIRED, offerRepository.findById(overdue.getId()).orElseThrow().getStatus());
        List<BookingOffer> pending = offerRepository.findByBookingId(b.getId()).stream()
                .filter(o -> o.getStatus() == OfferStatus.PENDING).toList();
        assertEquals(2, pending.size());
        assertTrue(pending.stream().noneMatch(o -> o.getId().equals(overdue.getId()) || o.getId().equals(expired.getId())
                || o.getProvider().getId().equals(declined.getId())));
    }

    @Test
    void expiredHistoryCannotCreateEleventhPending() {
        ProviderProfile p = provider(1); User c = user("CUSTOMER"); Booking b = booking(c, true);
        offer(b, p, OfferStatus.EXPIRED, false);
        for (int i = 0; i < 10; i++) offer(booking(user("CUSTOMER"), false), p, OfferStatus.PENDING, true);
        assertEquals(0, expand(b, c).candidatesCount());
        assertEquals(1, offerRepository.findByBookingId(b.getId()).size());
        assertEquals(10, offerRepository.findPendingIncomingOffersForProvider(p.getId(), Instant.now(), BookingStatus.SEARCHING).size());
    }

    @Test
    void acceptedBlocksDespiteExpiredTtlAndOfflineLastProviderUnlocksWithoutRestartingWait() {
        ProviderProfile p = provider(1); User c = user("CUSTOMER"); Booking b = booking(c, true);
        BookingOffer accepted = offer(b, p, OfferStatus.ACCEPTED, false);
        assertThrows(ConflictException.class, () -> expand(b, c));
        assertFalse(bookings.getBookingById(b.getId(), c).canSearchAgain());
        assertFalse(expiration.expireIfDue(accepted.getId(), p.getId()));
        bridge.clearCapturedEvents();
        providers.updateActiveStatus(p.getUser(), new ProviderActiveRequest(false));
        sameDatabaseTime(b.getLastSearchAt(), bookingRepository.findById(b.getId()).orElseThrow().getLastSearchAt());
        assertTrue(bookings.getBookingById(b.getId(), c).canSearchAgain());
        assertFalse(events(b.getId(), SyncEventType.OFFER_EXPIRED).isEmpty());
        var updated = events(b.getId(), SyncEventType.SEARCH_ROUND_UPDATED);
        assertTrue(((SearchAvailabilityResponse) updated.get(updated.size() - 1).payload().data()).canSearchAgain());
        assertEquals(2, expand(b, c).searchRound());
    }

    @Test
    void acceptedChangesBroadcastEligibilityAndOneRemainingAcceptedStillBlocks() {
        ProviderProfile p1 = provider(1), p2 = provider(1.1);
        User c = user("CUSTOMER"); Booking b = booking(c, true);
        BookingOffer pending = offer(b, p1, OfferStatus.PENDING, true);
        assertTrue(bookings.getBookingById(b.getId(), c).canSearchAgain());
        offers.accept(pending.getId(), new AcceptOfferRequest(BigDecimal.ONE, BigDecimal.TEN, 5, null), p1.getUser());
        var updates = events(b.getId(), SyncEventType.SEARCH_ROUND_UPDATED);
        assertFalse(((SearchAvailabilityResponse) updates.get(updates.size() - 1).payload().data()).canSearchAgain());
        offer(b, p2, OfferStatus.ACCEPTED, false);
        providers.updateActiveStatus(p1.getUser(), new ProviderActiveRequest(false));
        assertThrows(ConflictException.class, () -> expand(b, c));
        assertFalse(bookings.getBookingById(b.getId(), c).canSearchAgain());
    }

    @Test
    void previouslyAcceptedProviderCanBeInvitedAfterFinishingOtherBooking() {
        ProviderProfile p = provider(1); User first = user("CUSTOMER"), second = user("CUSTOMER");
        Booking waiting = booking(first, true), selected = booking(second, false);
        BookingOffer old = offer(waiting, p, OfferStatus.ACCEPTED, false);
        BookingOffer winner = offer(selected, p, OfferStatus.ACCEPTED, true);
        bookings.selectOffer(selected.getId(), winner.getId(), second.getId());
        assertEquals(OfferStatus.EXPIRED, offerRepository.findById(old.getId()).orElseThrow().getStatus());
        assertTrue(bookings.getBookingById(waiting.getId(), first).canSearchAgain());
        assertEquals(1, offerRepository.findByBookingId(waiting.getId()).size());
        Booking other = bookingRepository.findById(selected.getId()).orElseThrow();
        other.setStatus(BookingStatus.WAITING_PAYMENT); bookingRepository.save(other);
        bookings.confirmPayment(other.getId(), new ConfirmPaymentRequest(PaymentMethod.CASH), p.getUser());
        assertEquals(1, offerRepository.findByBookingId(waiting.getId()).size(), "Completion must not dispatch offers");
        assertEquals(1, expand(waiting, first).candidatesCount());
        assertEquals(2, offerRepository.findByBookingId(waiting.getId()).size());
        assertEquals(1, offerRepository.countDistinctProvidersByBookingId(waiting.getId()));
    }

    private boolean attempt(Callable<?> action) throws Exception {
        try { action.call(); return true; }
        catch (ConflictException | BadRequestException expected) { return false; }
    }

    private List<Boolean> race(Callable<Boolean> a, Callable<Boolean> b) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<Boolean> f1 = pool.submit(() -> { start.await(); return a.call(); });
            Future<Boolean> f2 = pool.submit(() -> { start.await(); return b.call(); });
            start.countDown();
            return List.of(f1.get(30, TimeUnit.SECONDS), f2.get(30, TimeUnit.SECONDS));
        } finally { pool.shutdownNow(); }
    }

    @Test
    void concurrentExpansionsAdvanceExactlyOneRoundAndCreateOneOffer() throws Exception {
        provider(1); User c = user("CUSTOMER"); Booking b = booking(c, true);
        assertEquals(1, race(() -> attempt(() -> expand(b, c)), () -> attempt(() -> expand(b, c)))
                .stream().filter(Boolean::booleanValue).count());
        assertEquals(2, bookingRepository.findById(b.getId()).orElseThrow().getSearchRound());
        assertEquals(1, offerRepository.findByBookingId(b.getId()).size());
    }

    @Test
    void acceptRacingExpansionCannotDuplicateOrResetAcceptedOffer() throws Exception {
        ProviderProfile p = provider(1); User c = user("CUSTOMER"); Booking b = booking(c, true);
        BookingOffer own = offer(b, p, OfferStatus.PENDING, true);
        race(() -> attempt(() -> expand(b, c)), () -> attempt(() -> offers.accept(own.getId(),
                new AcceptOfferRequest(BigDecimal.ONE, BigDecimal.TEN, 5, null), p.getUser())));
        assertEquals(1, offerRepository.findByBookingId(b.getId()).size());
        assertEquals(OfferStatus.ACCEPTED, offerRepository.findById(own.getId()).orElseThrow().getStatus());
        assertFalse(bookings.getBookingById(b.getId(), c).canSearchAgain());
    }

    @Test
    void expiryRacingExpansionLeavesOneNewPendingAndNeverExpiresAccepted() throws Exception {
        ProviderProfile p = provider(1); User c = user("CUSTOMER"); Booking b = booking(c, true);
        BookingOffer old = offer(b, p, OfferStatus.PENDING, false);
        race(() -> attempt(() -> expand(b, c)), () -> expiration.expireIfDue(old.getId(), p.getId()));
        List<BookingOffer> history = offerRepository.findByBookingId(b.getId());
        assertEquals(2, history.size());
        assertEquals(1, history.stream().filter(o -> o.getStatus() == OfferStatus.PENDING).count());
        assertEquals(OfferStatus.EXPIRED, offerRepository.findById(old.getId()).orElseThrow().getStatus());
    }

    @Test
    void expirationRechecksDeadlineAfterResetAndWebSocketRequiresCommit() {
        ProviderProfile p = provider(1); User c = user("CUSTOMER"); Booking b = booking(c, true);
        BookingOffer own = offer(b, p, OfferStatus.PENDING, true);
        expand(b, c); bridge.clearCapturedEvents();
        assertFalse(expiration.expireIfDue(own.getId(), p.getId()));
        assertTrue(events(b.getId(), SyncEventType.OFFER_EXPIRED).isEmpty());
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.executeWithoutResult(status -> {
            sync.notifyOfferRefreshed(p.getId(), IncomingOfferResponse.from(own));
            assertTrue(events(b.getId(), SyncEventType.OFFER_REFRESHED).isEmpty());
            status.setRollbackOnly();
        });
        assertTrue(events(b.getId(), SyncEventType.OFFER_REFRESHED).isEmpty());
        sync.notifyOfferRefreshed(p.getId(), IncomingOfferResponse.from(own));
        assertTrue(events(b.getId(), SyncEventType.OFFER_REFRESHED).isEmpty(), "No transaction means no committed event");
    }
}
