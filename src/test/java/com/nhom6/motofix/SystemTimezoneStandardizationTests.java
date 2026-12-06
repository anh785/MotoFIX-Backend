package com.nhom6.motofix;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nhom6.motofix.config.AppConfig;
import com.nhom6.motofix.config.UtcInstantAttributeConverter;
import com.nhom6.motofix.dto.request.CreateBookingRequest;
import com.nhom6.motofix.dto.respond.ProviderRevenueResponse;
import com.nhom6.motofix.entity.Booking;
import com.nhom6.motofix.entity.BookingOffer;
import com.nhom6.motofix.entity.ProviderLocation;
import com.nhom6.motofix.entity.ProviderProfile;
import com.nhom6.motofix.entity.RepairQuote;
import com.nhom6.motofix.entity.RepairQuoteItem;
import com.nhom6.motofix.entity.Role;
import com.nhom6.motofix.entity.User;
import com.nhom6.motofix.enums.ApprovalStatus;
import com.nhom6.motofix.enums.BookingStatus;
import com.nhom6.motofix.enums.OfferStatus;
import com.nhom6.motofix.enums.PaymentMethod;
import com.nhom6.motofix.enums.QuoteItemType;
import com.nhom6.motofix.enums.QuoteStatus;
import com.nhom6.motofix.repository.BookingOfferRepository;
import com.nhom6.motofix.repository.BookingRepository;
import com.nhom6.motofix.repository.ProviderLocationRepository;
import com.nhom6.motofix.repository.ProviderProfileRepository;
import com.nhom6.motofix.repository.RepairQuoteRepository;
import com.nhom6.motofix.repository.RoleRepository;
import com.nhom6.motofix.repository.UserRepository;
import com.nhom6.motofix.security.JwtService;
import com.nhom6.motofix.service.MapboxService;
import com.nhom6.motofix.service.OfferExpirationService;
import com.nhom6.motofix.service.ProviderService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageHeaders;
import org.springframework.messaging.converter.MessageConverter;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.when;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SystemTimezoneStandardizationTests {

    private static final double TEST_LAT = 15.8801;
    private static final double TEST_LNG = 108.3380;
    private static final Pattern ISO_UTC_PATTERN =
            Pattern.compile("^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(?:\\.\\d+)?Z$");

    @LocalServerPort
    private int port;

    @Autowired
    private UserRepository userRepository;
    @Autowired
    private RoleRepository roleRepository;
    @Autowired
    private ProviderProfileRepository providerProfileRepository;
    @Autowired
    private ProviderLocationRepository providerLocationRepository;
    @Autowired
    private BookingRepository bookingRepository;
    @Autowired
    private BookingOfferRepository bookingOfferRepository;
    @Autowired
    private RepairQuoteRepository repairQuoteRepository;
    @Autowired
    private ProviderService providerService;
    @Autowired
    private OfferExpirationService offerExpirationService;
    @Autowired
    private JwtService jwtService;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactionManager;

    @MockitoBean
    private MapboxService mapboxService;

    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    private final List<UUID> userIds = new ArrayList<>();
    private final List<UUID> providerIds = new ArrayList<>();
    private final List<UUID> bookingIds = new ArrayList<>();

    private WebSocketStompClient stompClient;

    @BeforeEach
    void setUp() {
        when(mapboxService.calculateMatrix(anyList(), anyDouble(), anyDouble())).thenAnswer(inv -> {
            List<MapboxService.CoordinateOrigin> origins = inv.getArgument(0);
            Map<UUID, MapboxService.RouteMetrics> result = new LinkedHashMap<>();
            for (MapboxService.CoordinateOrigin origin : origins) {
                result.put(origin.providerId(), new MapboxService.RouteMetrics(450.0, 120));
            }
            return result;
        });
    }

    @AfterEach
    void cleanUp() {
        offerExpirationService.setClock(Clock.systemDefaultZone());
        if (stompClient != null && stompClient.isRunning()) {
            stompClient.stop();
        }
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            deleteByIds("DELETE FROM repair_quote_items WHERE quote_id IN (SELECT id FROM repair_quotes WHERE booking_id = ?)", bookingIds);
            deleteByIds("DELETE FROM repair_quotes WHERE booking_id = ?", bookingIds);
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

    private Role ensureRole(String name) {
        return roleRepository.findByName(name).orElseGet(() -> {
            Role role = new Role();
            role.setName(name);
            return roleRepository.save(role);
        });
    }

    private User createUser(String roleName, String label) {
        UUID suffix = UUID.randomUUID();
        User user = new User();
        user.setFullName(label);
        user.setEmail("tz_" + label.toLowerCase().replace(' ', '_') + "_" + suffix + "@motofix.test");
        user.setPhone("09" + String.format("%08d", Math.abs(suffix.hashCode()) % 100_000_000));
        user.setPasswordHash("test-only");
        user.setStatus("active");
        user.setCurrentRole(roleName);
        user.getRoles().add(ensureRole(roleName));
        user = userRepository.save(user);
        userIds.add(user.getId());
        return user;
    }

    private ProviderProfile createOnlineProvider(User providerUser) {
        ProviderProfile profile = new ProviderProfile();
        profile.setUser(providerUser);
        profile.setBusinessName("TZ Garage " + UUID.randomUUID().toString().substring(0, 6));
        profile.setAddress("Hội An");
        profile.setBaseLat((float) TEST_LAT);
        profile.setBaseLng((float) TEST_LNG);
        profile.setServiceRadiusKm(10.0f);
        profile.setApprovalStatus(ApprovalStatus.APPROVED);
        profile.setActive(true);
        profile = providerProfileRepository.save(profile);
        providerIds.add(profile.getId());

        ProviderLocation location = new ProviderLocation();
        location.setProviderId(profile.getId());
        location.setLatitude(TEST_LAT);
        location.setLongitude(TEST_LNG);
        location.setAccuracyM(15.0);
        location.setRecordedAt(Instant.now().minusSeconds(5));
        location.setUpdatedAt(Instant.now());
        providerLocationRepository.saveAndFlush(location);

        return profile;
    }

    @Test
    void utcInstantAttributeConverterAlwaysMapsInUtcRegardlessOfJvmTimezone() {
        UtcInstantAttributeConverter converter = new UtcInstantAttributeConverter();
        Instant expected = Instant.parse("2026-12-06T16:59:59.123456Z");
        TimeZone original = TimeZone.getDefault();
        try {
            for (String tzId : List.of("UTC", "Asia/Ho_Chi_Minh")) {
                TimeZone.setDefault(TimeZone.getTimeZone(tzId));
                LocalDateTime dbColumn = converter.convertToDatabaseColumn(expected);
                assertEquals(LocalDateTime.of(2026, 12, 6, 16, 59, 59, 123_456_000), dbColumn);
                assertEquals(expected, converter.convertToEntityAttribute(dbColumn));
            }
        } finally {
            TimeZone.setDefault(original);
        }
    }

    @Test
    void restAndWebSocketEmitIsoUtcTimestampsAndFreshOffersNeverImmediatelyExpire() throws Exception {
        User customer = createUser("CUSTOMER", "Customer");
        User providerUser = createUser("PROVIDER", "Provider");
        ProviderProfile provider = createOnlineProvider(providerUser);

        String customerToken = jwtService.generateToken(customer);
        String providerToken = jwtService.generateToken(providerUser);

        stompClient = new WebSocketStompClient(new StandardWebSocketClient());
        stompClient.setMessageConverter(new MessageConverter() {
            @Override
            public Object fromMessage(Message<?> message, Class<?> targetClass) {
                Object payload = message.getPayload();
                if (payload instanceof byte[] bytes) {
                    return new String(bytes, StandardCharsets.UTF_8);
                }
                return payload != null ? payload.toString() : null;
            }

            @Override
            public Message<?> toMessage(Object payload, MessageHeaders headers) {
                return null;
            }
        });
        StompHeaders connectHeaders = new StompHeaders();
        connectHeaders.add("Authorization", "Bearer " + providerToken);
        AtomicReference<Throwable> stompError = new AtomicReference<>();
        StompSession session = stompClient.connectAsync(
                "ws://localhost:" + port + "/ws",
                new WebSocketHttpHeaders(),
                connectHeaders,
                new StompSessionHandlerAdapter() {
                    @Override
                    public void handleException(StompSession s, StompCommand command, StompHeaders headers, byte[] payload, Throwable exception) {
                        stompError.compareAndSet(null, exception);
                    }

                    @Override
                    public void handleTransportError(StompSession s, Throwable exception) {
                        stompError.compareAndSet(null, exception);
                    }
                }
        ).get(5, TimeUnit.SECONDS);

        BlockingQueue<String> rawFrames = new LinkedBlockingQueue<>();
        session.subscribe("/topic/providers/" + provider.getId() + "/offers", new StompFrameHandler() {
            @Override
            public Type getPayloadType(StompHeaders headers) {
                return String.class;
            }

            @Override
            public void handleFrame(StompHeaders headers, Object payload) {
                if (payload instanceof String s) {
                    rawFrames.offer(s);
                }
            }
        });
        Thread.sleep(200);

        Instant beforeCreate = Instant.now();
        CreateBookingRequest req = new CreateBookingRequest(
                "Test UTC offer creation",
                null,
                TEST_LAT,
                TEST_LNG,
                "Hội An",
                "Honda",
                "Wave",
                "92-A1 12345"
        );

        HttpClient http = HttpClient.newHttpClient();
        HttpRequest createHttpReq = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/bookings"))
                .header("Authorization", "Bearer " + customerToken)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(req)))
                .build();
        HttpResponse<String> createHttpResp = http.send(createHttpReq, HttpResponse.BodyHandlers.ofString());
        assertEquals(201, createHttpResp.statusCode(), createHttpResp.body());

        JsonNode createdJson = json.readTree(createHttpResp.body());
        UUID bookingId = UUID.fromString(createdJson.get("id").asText());
        bookingIds.add(bookingId);

        assertUtcString(createdJson.get("createdAt").asText(), "createdAt");
        assertUtcString(createdJson.get("lastSearchAt").asText(), "lastSearchAt");
        assertUtcString(createdJson.get("nextSearchAvailableAt").asText(), "nextSearchAvailableAt");

        Instant createdAt = Instant.parse(createdJson.get("createdAt").asText());
        Instant lastSearchAt = Instant.parse(createdJson.get("lastSearchAt").asText());
        Instant nextSearchAt = Instant.parse(createdJson.get("nextSearchAvailableAt").asText());
        assertEquals(Duration.ofMinutes(15), Duration.between(lastSearchAt, nextSearchAt));
        assertFalse(createdAt.isBefore(beforeCreate.minusSeconds(2)));

        HttpRequest offersHttpReq = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/providers/incoming-offers"))
                .header("Authorization", "Bearer " + providerToken)
                .GET()
                .build();
        HttpResponse<String> offersHttpResp = http.send(offersHttpReq, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, offersHttpResp.statusCode(), offersHttpResp.body());

        JsonNode offersArray = json.readTree(offersHttpResp.body());
        JsonNode matchedOffer = null;
        for (JsonNode item : offersArray) {
            if (bookingId.toString().equals(item.get("bookingId").asText())) {
                matchedOffer = item;
                break;
            }
        }
        assertNotNull(matchedOffer, "Provider must receive freshly created incoming offer immediately");
        String restExpiresAtStr = matchedOffer.get("expiresAt").asText();
        assertUtcString(restExpiresAtStr, "REST incoming offer expiresAt");
        Instant restExpiresAt = Instant.parse(restExpiresAtStr);
        long remainingSeconds = Duration.between(Instant.now(), restExpiresAt).getSeconds();
        assertTrue(remainingSeconds > 28 * 60 && remainingSeconds <= 30 * 60 + 5,
                "Fresh offer TTL must remain ~30 minutes, got remainingSeconds=" + remainingSeconds);

        String wsRaw = null;
        Instant deadline = Instant.now().plusSeconds(5);
        while (Instant.now().isBefore(deadline)) {
            String candidate = rawFrames.poll(500, TimeUnit.MILLISECONDS);
            if (candidate != null && candidate.contains(bookingId.toString())) {
                wsRaw = candidate;
                break;
            }
        }
        assertNull(stompError.get(), () -> "Unexpected STOMP client error: " + stompError.get());
        assertNotNull(wsRaw, "WebSocket /topic/providers/{id}/offers must emit OFFER_NEW event");
        JsonNode wsJson = json.readTree(wsRaw);
        assertEquals("OFFER_NEW", wsJson.get("eventType").asText());
        assertUtcString(wsJson.get("timestamp").asText(), "WS SyncEventPayload.timestamp");
        String wsExpiresAtStr = wsJson.get("data").get("expiresAt").asText();
        assertUtcString(wsExpiresAtStr, "WS IncomingOfferResponse.expiresAt");
        assertTrue(Duration.between(restExpiresAt, Instant.parse(wsExpiresAtStr)).abs().compareTo(Duration.ofMillis(1)) < 0,
                "REST and WS expiresAt must match within PostgreSQL microsecond precision");

        DateTimeFormatter utcFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss").withZone(ZoneOffset.UTC);
        String dbCreatedAt = jdbc.queryForObject(
                "SELECT to_char(created_at, 'YYYY-MM-DD\"T\"HH24:MI:SS.US') FROM bookings WHERE id = ?",
                String.class, bookingId);
        String dbOfferExpiresAt = jdbc.queryForObject(
                "SELECT to_char(expires_at, 'YYYY-MM-DD\"T\"HH24:MI:SS.US') FROM booking_offers WHERE booking_id = ? LIMIT 1",
                String.class, bookingId);
        String dbLocationRecordedAt = jdbc.queryForObject(
                "SELECT to_char(recorded_at AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS.US') FROM provider_locations WHERE provider_id = ?",
                String.class, provider.getId());
        Instant expectedLocationRecordedAt = providerLocationRepository.findById(provider.getId()).orElseThrow().getRecordedAt();

        assertNotNull(dbCreatedAt);
        assertNotNull(dbOfferExpiresAt);
        assertNotNull(dbLocationRecordedAt);
        assertEquals(utcFormatter.format(Instant.parse(dbCreatedAt + "Z")), utcFormatter.format(createdAt));
        assertTrue(Duration.between(createdAt, Instant.parse(dbCreatedAt + "Z")).abs().compareTo(Duration.ofMillis(1)) < 0);
        assertTrue(Duration.between(restExpiresAt, Instant.parse(dbOfferExpiresAt + "Z")).abs().compareTo(Duration.ofMillis(1)) < 0);
        assertTrue(Duration.between(expectedLocationRecordedAt, Instant.parse(dbLocationRecordedAt + "Z")).abs().compareTo(Duration.ofMillis(1)) < 0);
    }

    @Test
    void offerExpirationRespectsExactInstantBoundary() {
        User customer = createUser("CUSTOMER", "ExpCust");
        User providerUser = createUser("PROVIDER", "ExpProv");
        ProviderProfile provider = createOnlineProvider(providerUser);

        Booking booking = new Booking();
        booking.setCustomer(customer);
        booking.setStatus(BookingStatus.SEARCHING);
        booking.setSearchRound(1);
        booking.setLatitude(TEST_LAT);
        booking.setLongitude(TEST_LNG);
        booking.setAddress("Hội An");
        booking.setVehicleBrand("Honda");
        booking.setVehicleModel("Vision");
        booking.setProblemDescription("Expiration test");
        booking = bookingRepository.saveAndFlush(booking);
        bookingIds.add(booking.getId());

        Instant created = Instant.parse("2026-12-06T06:00:00Z");
        Instant expiresAt = created.plus(Duration.ofMinutes(30));

        BookingOffer offer = new BookingOffer();
        offer.setBooking(booking);
        offer.setProvider(provider);
        offer.setStatus(OfferStatus.PENDING);
        offer.setDistanceM(300.0);
        offer.setCreatedAt(created);
        offer.setExpiresAt(expiresAt);
        offer = bookingOfferRepository.saveAndFlush(offer);

        offerExpirationService.setClock(Clock.fixed(expiresAt.minusSeconds(1), ZoneOffset.UTC));
        assertFalse(offerExpirationService.expireIfDue(offer.getId(), provider.getId()));
        assertEquals(OfferStatus.PENDING, bookingOfferRepository.findById(offer.getId()).orElseThrow().getStatus());

        offerExpirationService.setClock(Clock.fixed(expiresAt.plusSeconds(1), ZoneOffset.UTC));
        assertTrue(offerExpirationService.expireIfDue(offer.getId(), provider.getId()));
        assertEquals(OfferStatus.EXPIRED, bookingOfferRepository.findById(offer.getId()).orElseThrow().getStatus());
    }

    @Test
    void providerDailyRevenueBucketsUseVietnamBusinessMidnight() {
        User customer = createUser("CUSTOMER", "RevCust");
        User providerUser = createUser("PROVIDER", "RevProv");
        ProviderProfile provider = createOnlineProvider(providerUser);

        Instant dec6LateVn = Instant.parse("2026-12-06T16:59:59Z"); // 23:59:59 +07:00 on 2026-12-06
        Instant dec7EarlyVn = Instant.parse("2026-12-06T17:00:00Z"); // 00:00:00 +07:00 on 2026-12-07

        Booking b1 = createCompletedBookingWithQuote(customer, provider, dec6LateVn, new BigDecimal("120000.00"));
        Booking b2 = createCompletedBookingWithQuote(customer, provider, dec7EarlyVn, new BigDecimal("250000.00"));

        ProviderRevenueResponse dec6Revenue = providerService.getProviderRevenue(providerUser, LocalDate.of(2026, 12, 6));
        assertEquals(1L, dec6Revenue.totalBookings());
        assertEquals(0, new BigDecimal("120000.00").compareTo(dec6Revenue.totalRevenue()));
        assertEquals(List.of(b1.getId()), dec6Revenue.bookings().stream().map(r -> r.id()).toList());

        ProviderRevenueResponse dec7Revenue = providerService.getProviderRevenue(providerUser, LocalDate.of(2026, 12, 7));
        assertEquals(1L, dec7Revenue.totalBookings());
        assertEquals(0, new BigDecimal("250000.00").compareTo(dec7Revenue.totalRevenue()));
        assertEquals(List.of(b2.getId()), dec7Revenue.bookings().stream().map(r -> r.id()).toList());
        assertEquals(ZoneOffset.ofHours(7), AppConfig.BUSINESS_ZONE.getRules().getOffset(dec7EarlyVn));
    }

    private Booking createCompletedBookingWithQuote(User customer, ProviderProfile provider, Instant completedAt, BigDecimal amount) {
        Booking booking = new Booking();
        booking.setCustomer(customer);
        booking.setProvider(provider);
        booking.setStatus(BookingStatus.COMPLETED);
        booking.setPaymentMethod(PaymentMethod.CASH);
        booking.setLatitude(TEST_LAT);
        booking.setLongitude(TEST_LNG);
        booking.setAddress("Hội An");
        booking.setVehicleBrand("Yamaha");
        booking.setVehicleModel("Exciter");
        booking.setProblemDescription("Revenue boundary");
        booking.setCreatedAt(completedAt.minusSeconds(1800));
        booking.setCompletedAt(completedAt);
        booking = bookingRepository.saveAndFlush(booking);
        bookingIds.add(booking.getId());

        RepairQuote quote = new RepairQuote();
        quote.setBooking(booking);
        quote.setVersion(1);
        quote.setStatus(QuoteStatus.ACCEPTED);
        quote.setDiagnosisNote("Boundary test");
        quote.setTotalAmount(amount);
        quote.setCreatedAt(completedAt.minusSeconds(900));
        quote.setRespondedAt(completedAt.minusSeconds(600));

        RepairQuoteItem item = new RepairQuoteItem();
        item.setName("Service");
        item.setItemType(QuoteItemType.LABOR);
        item.setQuantity(1);
        item.setUnitPrice(amount);
        item.setAmount(amount);
        item.setCreatedAt(completedAt.minusSeconds(900));
        quote.addItem(item);
        repairQuoteRepository.saveAndFlush(quote);

        return booking;
    }

    private static void assertUtcString(String value, String fieldName) {
        assertNotNull(value, fieldName + " must not be null");
        assertTrue(ISO_UTC_PATTERN.matcher(value).matches(),
                fieldName + " must be ISO-8601 UTC ending with 'Z', got: " + value);
    }
}
