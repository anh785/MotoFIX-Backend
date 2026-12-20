package com.nhom6.motofix;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nhom6.motofix.entity.Booking;
import com.nhom6.motofix.entity.ProviderProfile;
import com.nhom6.motofix.entity.Role;
import com.nhom6.motofix.entity.User;
import com.nhom6.motofix.entity.VoiceCall;
import com.nhom6.motofix.enums.ApprovalStatus;
import com.nhom6.motofix.enums.BookingStatus;
import com.nhom6.motofix.enums.VoiceCallStatus;
import com.nhom6.motofix.repository.BookingRepository;
import com.nhom6.motofix.repository.ChatMessageRepository;
import com.nhom6.motofix.repository.ProviderProfileRepository;
import com.nhom6.motofix.repository.RoleRepository;
import com.nhom6.motofix.repository.UserRepository;
import com.nhom6.motofix.repository.VoiceCallRepository;
import com.nhom6.motofix.security.JwtService;
import com.nhom6.motofix.service.AuthSessionService;
import com.nhom6.motofix.service.StreamVideoGateway;
import com.nhom6.motofix.service.StreamVideoGateway.StreamUserToken;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class Phase093VoiceCallTests {

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private RoleRepository roleRepository;
    @Autowired private ProviderProfileRepository providerProfileRepository;
    @Autowired private BookingRepository bookingRepository;
    @Autowired private VoiceCallRepository voiceCallRepository;
    @Autowired private ChatMessageRepository chatMessageRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private JwtService jwtService;
    @Autowired private AuthSessionService authSessionService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @MockitoBean private StreamVideoGateway streamVideoGateway;

    private MockMvc mvc;
    private final List<UUID> createdCallIds = new ArrayList<>();
    private final List<UUID> createdBookingIds = new ArrayList<>();
    private final List<UUID> createdProviderIds = new ArrayList<>();
    private final List<UUID> createdUserIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        when(streamVideoGateway.isConfigured()).thenReturn(true);
        when(streamVideoGateway.getApiKey()).thenReturn("stream-test-key");
        when(streamVideoGateway.getCallType()).thenReturn("audio_call");
        when(streamVideoGateway.getRingTimeoutSeconds()).thenReturn(45);
        when(streamVideoGateway.generateUserToken(any(User.class)))
                .thenReturn(new StreamUserToken("mock-stream-jwt", Instant.now().plusSeconds(3600)));
        doNothing().when(streamVideoGateway).upsertUsers(anyList());
        doNothing().when(streamVideoGateway).createAudioCall(anyString(), anyString(), any(), any(), any());
        doNothing().when(streamVideoGateway).endCall(anyString(), anyString());
    }

    @AfterEach
    void tearDown() {
        for (UUID bId : createdBookingIds) {
            chatMessageRepository.deleteAll(
                    chatMessageRepository.findAll().stream()
                            .filter(m -> m.getBooking() != null && bId.equals(m.getBooking().getId()))
                            .toList()
            );
        }
        for (UUID cId : createdCallIds) {
            voiceCallRepository.findById(cId).ifPresent(voiceCallRepository::delete);
        }
        createdCallIds.clear();
        for (UUID bId : createdBookingIds) {
            bookingRepository.findById(bId).ifPresent(bookingRepository::delete);
        }
        createdBookingIds.clear();
        for (UUID pId : createdProviderIds) {
            providerProfileRepository.findById(pId).ifPresent(providerProfileRepository::delete);
        }
        createdProviderIds.clear();
        for (UUID uId : createdUserIds) {
            userRepository.findById(uId).ifPresent(userRepository::delete);
        }
        createdUserIds.clear();
    }

    private User createUser(String prefix, String roleName) {
        Role role = roleRepository.findByName(roleName).orElseThrow();
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        User user = new User();
        user.setFullName(prefix + " " + suffix);
        user.setEmail(prefix.toLowerCase() + "." + suffix + "@motofix.test");
        user.setPhone("09" + String.format("%08d", Math.abs(suffix.hashCode()) % 100_000_000));
        user.setPasswordHash(passwordEncoder.encode("Pass@1234"));
        user.setStatus("active");
        user.setCurrentRole(roleName);
        user.setRoles(new java.util.HashSet<>(List.of(role)));
        user = userRepository.save(user);
        createdUserIds.add(user.getId());
        return user;
    }

    private ProviderProfile createApprovedProvider(User user) {
        ProviderProfile pp = new ProviderProfile();
        pp.setUser(user);
        pp.setBusinessName("Tiệm Test " + user.getFullName());
        pp.setAddress("123 Đường Test");
        pp.setBaseLat(10.77f);
        pp.setBaseLng(106.70f);
        pp.setServiceRadiusKm(10f);
        pp.setApprovalStatus(ApprovalStatus.APPROVED);
        pp.setActive(true);
        pp = providerProfileRepository.save(pp);
        createdProviderIds.add(pp.getId());
        return pp;
    }

    private Booking createBooking(User customer, ProviderProfile provider, BookingStatus status) {
        Booking b = new Booking();
        b.setCustomer(customer);
        b.setProvider(provider);
        b.setLatitude(10.77);
        b.setLongitude(106.70);
        b.setProblemDescription("Test voice call");
        b.setStatus(status);
        b = bookingRepository.save(b);
        createdBookingIds.add(b.getId());
        return b;
    }

    private String bearer(User user) {
        var session = authSessionService.start(user);
        return "Bearer " + jwtService.generateToken(user, session.sessionId());
    }

    @Test
    @DisplayName("GET /api/voice/config returns public config without secret")
    void configDoesNotExposeSecret() throws Exception {
        User customer = createUser("CustCfg", "CUSTOMER");
        MvcResult res = mvc.perform(get("/api/voice/config").header("Authorization", bearer(customer)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled", is(true)))
                .andExpect(jsonPath("$.apiKey", is("stream-test-key")))
                .andExpect(jsonPath("$.callType", is("audio_call")))
                .andReturn();
        assertFalse(res.getResponse().getContentAsString().contains("apiSecret"));
    }

    @Test
    @DisplayName("Admin and outsider cannot request voice token or start a call")
    void aclRejectsAdminAndOutsider() throws Exception {
        User customer = createUser("CustAcl", "CUSTOMER");
        User providerUser = createUser("ProvAcl", "PROVIDER");
        User outsider = createUser("OutAcl", "CUSTOMER");
        User admin = createUser("AdmAcl", "ADMIN");
        ProviderProfile pp = createApprovedProvider(providerUser);
        Booking booking = createBooking(customer, pp, BookingStatus.PROVIDER_EN_ROUTE);

        mvc.perform(post("/api/voice/token").header("Authorization", bearer(admin)))
                .andExpect(status().isForbidden());

        mvc.perform(post("/api/bookings/" + booking.getId() + "/voice-calls")
                        .header("Authorization", bearer(outsider)))
                .andExpect(status().isForbidden());

        mvc.perform(post("/api/bookings/" + booking.getId() + "/voice-calls")
                        .header("Authorization", bearer(admin)))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Start → duplicate 409 → accept → end creates CALL chat log")
    void fullVoiceCallLifecycle() throws Exception {
        User customer = createUser("CustFlow", "CUSTOMER");
        User providerUser = createUser("ProvFlow", "PROVIDER");
        ProviderProfile pp = createApprovedProvider(providerUser);
        Booking booking = createBooking(customer, pp, BookingStatus.IN_PROGRESS);
        String custTok = bearer(customer);
        String provTok = bearer(providerUser);

        MvcResult created = mvc.perform(post("/api/bookings/" + booking.getId() + "/voice-calls")
                        .header("Authorization", custTok))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id", notNullValue()))
                .andExpect(jsonPath("$.status", is("RINGING")))
                .andReturn();

        String callIdStr = objectMapper.readTree(created.getResponse().getContentAsString()).get("id").asText();
        UUID callId = UUID.fromString(callIdStr);
        createdCallIds.add(callId);

        // Concurrent duplicate call must return 409
        mvc.perform(post("/api/bookings/" + booking.getId() + "/voice-calls")
                        .header("Authorization", provTok))
                .andExpect(status().isConflict());

        // Callee accepts
        mvc.perform(post("/api/bookings/" + booking.getId() + "/voice-calls/" + callId + "/accept")
                        .header("Authorization", provTok))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status", is("ACTIVE")));

        // Either participant ends call
        mvc.perform(post("/api/bookings/" + booking.getId() + "/voice-calls/" + callId + "/end")
                        .header("Authorization", custTok)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"HANGUP\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status", is("ENDED")));

        VoiceCall saved = voiceCallRepository.findById(callId).orElseThrow();
        assertEquals(VoiceCallStatus.ENDED, saved.getStatus());
        assertNotNull(saved.getEndedAt());
        assertTrue(chatMessageRepository.findAll().stream()
                .anyMatch(m -> m.getVoiceCall() != null && callId.equals(m.getVoiceCall().getId())));
    }

    @Test
    @DisplayName("POST /api/voice/token returns 503 when Stream is not configured")
    void tokenReturns503WhenStreamNotConfigured() throws Exception {
        User customer = createUser("Cust503", "CUSTOMER");
        when(streamVideoGateway.isConfigured()).thenReturn(false);

        mvc.perform(post("/api/voice/token").header("Authorization", bearer(customer)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status", is(503)))
                .andExpect(jsonPath("$.message", is("Dịch vụ gọi thoại chưa được cấu hình")));
    }
}
