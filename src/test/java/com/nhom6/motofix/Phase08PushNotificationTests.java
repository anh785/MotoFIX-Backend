package com.nhom6.motofix;

import com.nhom6.motofix.dto.respond.SyncEventPayload;
import com.nhom6.motofix.entity.Booking;
import com.nhom6.motofix.entity.ProviderProfile;
import com.nhom6.motofix.entity.Role;
import com.nhom6.motofix.entity.User;
import com.nhom6.motofix.entity.UserPushToken;
import com.nhom6.motofix.enums.ApprovalStatus;
import com.nhom6.motofix.enums.BookingStatus;
import com.nhom6.motofix.enums.SyncEventType;
import com.nhom6.motofix.repository.BookingRepository;
import com.nhom6.motofix.repository.ProviderProfileRepository;
import com.nhom6.motofix.repository.RoleRepository;
import com.nhom6.motofix.repository.UserPushTokenRepository;
import com.nhom6.motofix.repository.UserRepository;
import com.nhom6.motofix.security.JwtService;
import com.nhom6.motofix.service.AuthSessionService;
import com.nhom6.motofix.service.ExpoPushClient;
import com.nhom6.motofix.service.ExpoPushClient.ExpoPushTicket;
import com.nhom6.motofix.service.PushNotificationService;
import com.nhom6.motofix.websocket.BookingSyncApplicationEvent;
import com.nhom6.motofix.websocket.PushNotificationEventListener;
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
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "push.expo.enabled=true")
class Phase08PushNotificationTests {

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private RoleRepository roleRepository;
    @Autowired
    private ProviderProfileRepository providerProfileRepository;
    @Autowired
    private BookingRepository bookingRepository;
    @Autowired
    private UserPushTokenRepository pushTokenRepository;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private JwtService jwtService;
    @Autowired
    private AuthSessionService authSessionService;
    @Autowired
    private PushNotificationService pushNotificationService;
    @Autowired
    private PushNotificationEventListener pushEventListener;

    @MockitoBean
    private ExpoPushClient expoPushClient;

    private MockMvc mvc;
    private final List<UUID> createdBookingIds = new ArrayList<>();
    private final List<UUID> createdProviderIds = new ArrayList<>();
    private final List<UUID> createdUserIds = new ArrayList<>();
    private final List<String> createdTokens = new ArrayList<>();

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @AfterEach
    void tearDown() {
        for (String token : createdTokens) {
            pushTokenRepository.findByExpoPushToken(token).ifPresent(pushTokenRepository::delete);
        }
        createdTokens.clear();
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

    private User createTestUser(String prefix, String roleName) {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        Role role = roleRepository.findByName(roleName).orElseThrow();
        User user = new User();
        user.setFullName(prefix + " " + suffix);
        user.setEmail(prefix + "-" + suffix + "@example.test");
        user.setPhone("09" + String.format("%08d", Math.abs(UUID.randomUUID().hashCode()) % 100_000_000));
        user.setPasswordHash(passwordEncoder.encode("Password123@"));
        user.setCurrentRole(roleName);
        user.getRoles().add(role);
        user = userRepository.save(user);
        createdUserIds.add(user.getId());
        return user;
    }

    @Test
    @DisplayName("Push token registration validates Expo token, updates activeRole on switch, and deactivates on delete/logout")
    void pushTokenLifecycle() throws Exception {
        User user = createTestUser("pushuser", "CUSTOMER");
        Role providerRole = roleRepository.findByName("PROVIDER").orElseThrow();
        user.getRoles().add(providerRole);
        user = userRepository.save(user);

        ProviderProfile profile = new ProviderProfile();
        profile.setUser(user);
        profile.setBusinessName("Test Garage");
        profile.setAddress("123 Test");
        profile.setBaseLat(10.77f);
        profile.setBaseLng(106.70f);
        profile.setApprovalStatus(ApprovalStatus.APPROVED);
        profile = providerProfileRepository.save(profile);
        createdProviderIds.add(profile.getId());

        var session = authSessionService.start(user);
        String access = jwtService.generateToken(user, session.sessionId());
        String expoToken = "ExponentPushToken[" + UUID.randomUUID() + "]";
        createdTokens.add(expoToken);

        // 1. Invalid token format -> 400
        mvc.perform(post("/api/push-tokens")
                .header("Authorization", "Bearer " + access)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"expoPushToken\":\"bad-token\",\"platform\":\"ANDROID\"}"))
                .andExpect(status().isBadRequest());

        // 2. Valid registration -> 200 and activeRole = CUSTOMER
        mvc.perform(post("/api/push-tokens")
                .header("Authorization", "Bearer " + access)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"expoPushToken\":\"" + expoToken + "\",\"platform\":\"ANDROID\",\"deviceId\":\"emu-1\"}"))
                .andExpect(status().isOk());

        UserPushToken stored = pushTokenRepository.findByExpoPushToken(expoToken).orElseThrow();
        assertTrue(stored.isActive());
        assertEquals("CUSTOMER", stored.getActiveRole());

        // 3. Switching role updates token activeRole to PROVIDER and rotates access
        // token
        String switchBody = mvc.perform(patch("/api/users/me/current-role")
                .header("Authorization", "Bearer " + access)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"targetRole\":\"PROVIDER\"}"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String providerAccess = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(switchBody)
                .path("token")
                .asText();

        stored = pushTokenRepository.findByExpoPushToken(expoToken).orElseThrow();
        assertEquals("PROVIDER", stored.getActiveRole());

        // 4. DELETE /api/push-tokens deactivates token
        mvc.perform(delete("/api/push-tokens")
                .header("Authorization", "Bearer " + providerAccess)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"expoPushToken\":\"" + expoToken + "\"}"))
                .andExpect(status().isOk());

        stored = pushTokenRepository.findByExpoPushToken(expoToken).orElseThrow();
        assertFalse(stored.isActive());
    }

    @Test
    @DisplayName("PushNotificationService deactivates DeviceNotRegistered tokens and listener dispatches role-scoped notifications")
    void dispatchAndDeviceNotRegisteredCleanup() {
        User customer = createTestUser("cust", "CUSTOMER");
        User providerUser = createTestUser("prov", "PROVIDER");

        ProviderProfile profile = new ProviderProfile();
        profile.setUser(providerUser);
        profile.setBusinessName("Rescue Garage");
        profile.setAddress("456 Test");
        profile.setBaseLat(10.77f);
        profile.setBaseLng(106.70f);
        profile.setApprovalStatus(ApprovalStatus.APPROVED);
        profile = providerProfileRepository.save(profile);
        createdProviderIds.add(profile.getId());

        Booking booking = new Booking();
        booking.setCustomer(customer);
        booking.setProvider(profile);
        booking.setProblemDescription("Flat tire");
        booking.setLatitude(10.77);
        booking.setLongitude(106.70);
        booking.setStatus(BookingStatus.PROVIDER_EN_ROUTE);
        booking = bookingRepository.save(booking);
        createdBookingIds.add(booking.getId());

        String custToken = "ExponentPushToken[" + UUID.randomUUID() + "]";
        String provToken = "ExponentPushToken[" + UUID.randomUUID() + "]";
        createdTokens.add(custToken);
        createdTokens.add(provToken);

        UserPushToken t1 = new UserPushToken();
        t1.setUser(customer);
        t1.setExpoPushToken(custToken);
        t1.setPlatform("ANDROID");
        t1.setActiveRole("CUSTOMER");
        t1.setActive(true);
        pushTokenRepository.save(t1);

        UserPushToken t2 = new UserPushToken();
        t2.setUser(providerUser);
        t2.setExpoPushToken(provToken);
        t2.setPlatform("IOS");
        t2.setActiveRole("PROVIDER");
        t2.setActive(true);
        pushTokenRepository.save(t2);

        when(expoPushClient.sendBatch(anyList())).thenAnswer(inv -> {
            List<ExpoPushClient.ExpoPushMessage> msgs = inv.getArgument(0);
            return msgs.stream()
                    .map(m -> new ExpoPushTicket("ticket-" + UUID.randomUUID(), m.to(), "ok", null, null))
                    .toList();
        });

        // Customer gets CHAT_MESSAGE push when provider sends a message
        SyncEventPayload chatPayload = SyncEventPayload.of(
                SyncEventType.CHAT_MESSAGE,
                booking.getId(),
                booking.getStatus(),
                null,
                providerUser.getId(),
                "Đang tới",
                Map.of("id", UUID.randomUUID()),
                "/api/bookings/" + booking.getId() + "/messages");
        pushEventListener.onBookingSyncEvent(
                new BookingSyncApplicationEvent("/topic/bookings/" + booking.getId() + "/chat", chatPayload));
        verify(expoPushClient, timeout(2000).atLeastOnce()).sendBatch(anyList());

        // DeviceNotRegistered deactivates the token
        when(expoPushClient.sendBatch(anyList()))
                .thenReturn(List.of(new ExpoPushTicket(null, custToken, "error", "DeviceNotRegistered", "Not registered")));
        pushNotificationService.sendToUserRole(
                customer.getId(),
                "CUSTOMER",
                "Test",
                "Body",
                "booking_updates_v2",
                Map.of("bookingId", booking.getId().toString()));

        assertFalse(pushTokenRepository.findByExpoPushToken(custToken).orElseThrow().isActive());
        assertTrue(pushTokenRepository.findByExpoPushToken(provToken).orElseThrow().isActive());
    }
}
