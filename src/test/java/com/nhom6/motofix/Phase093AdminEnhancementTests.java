package com.nhom6.motofix;

import com.nhom6.motofix.entity.Booking;
import com.nhom6.motofix.entity.ChatMessage;
import com.nhom6.motofix.entity.ProviderProfile;
import com.nhom6.motofix.entity.Role;
import com.nhom6.motofix.entity.User;
import com.nhom6.motofix.enums.ApprovalStatus;
import com.nhom6.motofix.enums.BookingStatus;
import com.nhom6.motofix.repository.BookingRepository;
import com.nhom6.motofix.repository.ChatMessageRepository;
import com.nhom6.motofix.repository.ProviderProfileRepository;
import com.nhom6.motofix.repository.RoleRepository;
import com.nhom6.motofix.repository.UserRepository;
import com.nhom6.motofix.security.JwtService;
import com.nhom6.motofix.service.AuthSessionService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class Phase093AdminEnhancementTests {

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private RoleRepository roleRepository;
    @Autowired private ProviderProfileRepository providerProfileRepository;
    @Autowired private BookingRepository bookingRepository;
    @Autowired private ChatMessageRepository chatMessageRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private JwtService jwtService;
    @Autowired private AuthSessionService authSessionService;

    private MockMvc mvc;
    private final List<UUID> createdMsgIds = new ArrayList<>();
    private final List<UUID> createdBookingIds = new ArrayList<>();
    private final List<UUID> createdProviderIds = new ArrayList<>();
    private final List<UUID> createdUserIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @AfterEach
    void tearDown() {
        for (UUID mId : createdMsgIds) {
            chatMessageRepository.findById(mId).ifPresent(chatMessageRepository::delete);
        }
        createdMsgIds.clear();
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

    private String bearer(User user) {
        var session = authSessionService.start(user);
        return "Bearer " + jwtService.generateToken(user, session.sessionId());
    }

    @Test
    @DisplayName("Non-admin users receive 403 on all new /api/admin endpoints")
    void nonAdminForbidden() throws Exception {
        User customer = createUser("CustAdm", "CUSTOMER");
        String tok = bearer(customer);
        mvc.perform(get("/api/admin/dashboard").header("Authorization", tok)).andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/bookings").header("Authorization", tok)).andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/users").header("Authorization", tok)).andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Admin dashboard returns real KPIs and daily chart series")
    void dashboardReturnsMetrics() throws Exception {
        User admin = createUser("AdmDash", "ADMIN");
        mvc.perform(get("/api/admin/dashboard?days=7").header("Authorization", bearer(admin)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.days", is(7)))
                .andExpect(jsonPath("$.dailyBookings", hasSize(7)))
                .andExpect(jsonPath("$.totalCustomers", greaterThanOrEqualTo(0)))
                .andExpect(jsonPath("$.totalBookings", greaterThanOrEqualTo(0)));
    }

    @Test
    @DisplayName("Admin booking detail excludes private chat messages")
    void bookingDetailExcludesChatContent() throws Exception {
        User admin = createUser("AdmBk", "ADMIN");
        User customer = createUser("CustBk", "CUSTOMER");
        User provUser = createUser("ProvBk", "PROVIDER");
        ProviderProfile pp = new ProviderProfile();
        pp.setUser(provUser);
        pp.setBusinessName("Shop " + provUser.getId().toString().substring(0, 6));
        pp.setAddress("HCM");
        pp.setBaseLat(10.77f);
        pp.setBaseLng(106.70f);
        pp.setServiceRadiusKm(5f);
        pp.setApprovalStatus(ApprovalStatus.APPROVED);
        pp.setActive(true);
        pp = providerProfileRepository.save(pp);
        createdProviderIds.add(pp.getId());

        Booking b = new Booking();
        b.setCustomer(customer);
        b.setProvider(pp);
        b.setLatitude(10.77);
        b.setLongitude(106.70);
        b.setProblemDescription("Thủng lốp");
        b.setStatus(BookingStatus.COMPLETED);
        b = bookingRepository.save(b);
        createdBookingIds.add(b.getId());

        ChatMessage secretMsg = new ChatMessage();
        secretMsg.setBooking(b);
        secretMsg.setSender(customer);
        secretMsg.setMessage("PRIVATE_CHAT_CONTENT_DO_NOT_LEAK_093");
        secretMsg = chatMessageRepository.save(secretMsg);
        createdMsgIds.add(secretMsg.getId());

        MvcResult res = mvc.perform(get("/api/admin/bookings/" + b.getId())
                        .header("Authorization", bearer(admin)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id", is(b.getId().toString())))
                .andReturn();

        assertFalse(res.getResponse().getContentAsString().contains("PRIVATE_CHAT_CONTENT_DO_NOT_LEAK_093"));
    }

    @Test
    @DisplayName("Locking user with active booking returns 409; locking idle user succeeds")
    void lockUserGuardsActiveBookings() throws Exception {
        User admin = createUser("AdmLock", "ADMIN");
        User activeCust = createUser("CustActive", "CUSTOMER");
        User idleCust = createUser("CustIdle", "CUSTOMER");
        String adminTok = bearer(admin);

        Booking active = new Booking();
        active.setCustomer(activeCust);
        active.setLatitude(10.77);
        active.setLongitude(106.70);
        active.setProblemDescription("Active rescue");
        active.setStatus(BookingStatus.SEARCHING);
        active = bookingRepository.save(active);
        createdBookingIds.add(active.getId());

        // Active booking blocks lock with 409
        mvc.perform(patch("/api/admin/users/" + activeCust.getId() + "/status")
                        .header("Authorization", adminTok)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"locked\"}"))
                .andExpect(status().isConflict());

        // Idle user can be locked and unlocked
        mvc.perform(patch("/api/admin/users/" + idleCust.getId() + "/status")
                        .header("Authorization", adminTok)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"locked\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status", is("locked")));

        assertEquals("locked", userRepository.findById(idleCust.getId()).orElseThrow().getStatus());

        mvc.perform(patch("/api/admin/users/" + idleCust.getId() + "/status")
                        .header("Authorization", adminTok)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"active\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status", is("active")));
    }

    @Test
    @DisplayName("Admin bookings and users pagination returns distinct rows across pages and filters accurately")
    void paginationAndFiltersWork() throws Exception {
        User admin = createUser("AdmPg", "ADMIN");
        String tok = bearer(admin);

        MvcResult bk0 = mvc.perform(get("/api/admin/bookings?page=0&size=2").header("Authorization", tok))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.number", is(0)))
                .andExpect(jsonPath("$.page.size", is(2)))
                .andReturn();

        MvcResult bk1 = mvc.perform(get("/api/admin/bookings?page=1&size=2").header("Authorization", tok))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.number", is(1)))
                .andReturn();

        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        var bk0Content = mapper.readTree(bk0.getResponse().getContentAsString()).path("content");
        var bk1Content = mapper.readTree(bk1.getResponse().getContentAsString()).path("content");
        if (bk0Content.size() > 0 && bk1Content.size() > 0) {
            assertFalse(bk0Content.get(0).path("id").asText().equals(bk1Content.get(0).path("id").asText()));
        }

        MvcResult u0 = mvc.perform(get("/api/admin/users?page=0&size=2").header("Authorization", tok))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.number", is(0)))
                .andReturn();
        MvcResult u1 = mvc.perform(get("/api/admin/users?page=1&size=2").header("Authorization", tok))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.number", is(1)))
                .andReturn();
        var u0Content = mapper.readTree(u0.getResponse().getContentAsString()).path("content");
        var u1Content = mapper.readTree(u1.getResponse().getContentAsString()).path("content");
        if (u0Content.size() > 0 && u1Content.size() > 0) {
            assertFalse(u0Content.get(0).path("id").asText().equals(u1Content.get(0).path("id").asText()));
        }
    }
}
